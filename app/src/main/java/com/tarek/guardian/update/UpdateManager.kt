package com.tarek.guardian.update

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.tarek.guardian.App
import com.tarek.guardian.BuildConfig
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.data.ActivityEvent
import com.tarek.guardian.monitor.EventReporter
import com.tarek.guardian.ui.GuardianState
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Checks GitHub Releases (`tareknahas85-star/family-guardian` tag `latest`),
 * downloads the signed `family-guardian.apk` with progress + SHA-256 verification,
 * and installs cleanly on parent (standard installer) or child (silent PackageInstaller
 * when Device Owner, notification fallback otherwise).
 */
object UpdateManager {

    private const val TAG = "UpdateManager"
    private const val PREFS = "update_prefs"
    private const val KEY_LAST_QUIET_CHECK = "last_quiet_check_ms"
    private const val QUIET_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    private const val VERSION_JSON_URL =
        "https://github.com/tareknahas85-star/family-guardian/releases/download/latest/version.json"
    private const val GITHUB_API_LATEST_URL =
        "https://api.github.com/repos/tareknahas85-star/family-guardian/releases/tags/latest"
    private const val DEFAULT_APK_URL =
        "https://github.com/tareknahas85-star/family-guardian/releases/download/latest/family-guardian.apk"

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile
    private var pendingApkFile: File? = null

    data class ReleaseInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val sha256: String = "",
        val notes: String = ""
    )

    private fun jsonStringField(raw: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(raw)
            ?: return null
        return m.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\/", "/")
            .replace("\\\\", "\\")
    }

    private fun jsonIntField(raw: String, key: String): Int =
        Regex("\"${Regex.escape(key)}\"\\s*:\\s*(\\d+)").find(raw)
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

    internal fun parseVersionJson(raw: String): ReleaseInfo? {
        val t = raw.trim()
        if (!t.startsWith("{")) return null
        val code = jsonIntField(t, "versionCode")
        val name = jsonStringField(t, "versionName")?.trim().orEmpty()
        val url = jsonStringField(t, "apkUrl")?.trim().orEmpty().ifBlank { DEFAULT_APK_URL }
        val sha = jsonStringField(t, "sha256")?.trim().orEmpty().lowercase()
        val notes = jsonStringField(t, "notes")?.trim().orEmpty()
        return if (code <= 0 && name.isBlank()) null
        else ReleaseInfo(code, name.ifBlank { code.toString() }, url, sha, notes)
    }

    internal fun parseGithubApiRelease(raw: String): ReleaseInfo? {
        val t = raw.trim()
        if (!t.startsWith("{")) return null
        val title = jsonStringField(t, "name").orEmpty()
        val body = jsonStringField(t, "body").orEmpty()
        val codeMatch = Regex("""versionCode\s*[:=]?\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find("$title\n$body")
        val nameMatch = Regex("""v(\d+(?:\.\d+)*)""", RegexOption.IGNORE_CASE)
            .find("$title\n$body")
        val code = codeMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val name = nameMatch?.groupValues?.getOrNull(1).orEmpty()
        val apkUrlMatch = Regex("\"browser_download_url\"\\s*:\\s*\"([^\"]*\\.apk)\"", RegexOption.IGNORE_CASE)
            .find(t)
        val apkUrl = apkUrlMatch?.groupValues?.getOrNull(1)?.ifBlank { DEFAULT_APK_URL } ?: DEFAULT_APK_URL
        return if (code <= 0 && name.isBlank()) null
        else ReleaseInfo(code, name.ifBlank { code.toString() }, apkUrl, notes = body.take(500))
    }

    fun isNewer(
        info: ReleaseInfo,
        currentCode: Int = BuildConfig.VERSION_CODE,
        currentName: String = BuildConfig.VERSION_NAME
    ): Boolean {
        if (info.versionCode > 0) return info.versionCode > currentCode
        return info.versionName.isNotBlank() && info.versionName != currentName
    }

    fun fetchLatestRelease(): ReleaseInfo? {
        val sep = if ('?' in VERSION_JSON_URL) "&" else "?"
        httpGetText("${VERSION_JSON_URL}${sep}t=${System.currentTimeMillis()}")?.let { body ->
            parseVersionJson(body)?.let { return it }
        }
        httpGetText(GITHUB_API_LATEST_URL, acceptJson = true)?.let { body ->
            parseGithubApiRelease(body)?.let { return it }
        }
        return null
    }

    fun checkQuietlyForBanner(ctx: Context) {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = sp.getLong(KEY_LAST_QUIET_CHECK, 0L)
        if (now - last < QUIET_CHECK_INTERVAL_MS && GuardianState.snapshot.availableUpdate == null) {
            // Still throttle repeated network hits if recently checked.
            if (last > 0L) return
        }
        thread(name = "fg-update-quiet") {
            sp.edit().putLong(KEY_LAST_QUIET_CHECK, System.currentTimeMillis()).apply()
            val info = fetchLatestRelease()
            mainHandler.post {
                val newer = if (info != null && isNewer(info)) info else null
                GuardianState.update { it.copy(availableUpdate = newer) }
            }
        }
    }

    fun checkAndPrompt(activity: AppCompatActivity, manual: Boolean = true) {
        val checkingDlg = if (manual) {
            AlertDialog.Builder(activity)
                .setMessage(L10n.s(R.string.update_checking))
                .setCancelable(false)
                .show()
        } else null

        thread(name = "fg-update-check") {
            val info = fetchLatestRelease()
            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                checkingDlg?.dismiss()

                if (info == null) {
                    if (manual) {
                        Toast.makeText(activity, L10n.s(R.string.update_check_failed), Toast.LENGTH_LONG).show()
                    }
                    return@post
                }

                if (!isNewer(info)) {
                    GuardianState.update { it.copy(availableUpdate = null) }
                    if (manual) {
                        AlertDialog.Builder(activity)
                            .setTitle(R.string.update_up_to_date_title)
                            .setMessage(L10n.s(R.string.update_up_to_date_body, BuildConfig.VERSION_NAME))
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                    return@post
                }

                GuardianState.update { it.copy(availableUpdate = info) }
                showAvailableDialog(activity, info)
            }
        }
    }

    fun showAvailableDialog(activity: AppCompatActivity, info: ReleaseInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        val msg = buildString {
            append(L10n.s(R.string.update_available_body, info.versionName, BuildConfig.VERSION_NAME))
            if (info.notes.isNotBlank()) {
                append("\n\n")
                append(info.notes)
            }
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_available_title)
            .setMessage(msg)
            .setPositiveButton(R.string.update_now_btn) { _, _ ->
                downloadAndInstallInteractive(activity, info)
            }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    fun resumePendingInstall(activity: AppCompatActivity) {
        val file = pendingApkFile ?: return
        if (!file.exists()) {
            pendingApkFile = null
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
            pendingApkFile = null
            launchApkInstaller(activity, file)
        }
    }

    private fun downloadAndInstallInteractive(activity: AppCompatActivity, info: ReleaseInfo) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val tvProg = TextView(activity).apply {
            text = L10n.s(R.string.update_downloading, 0)
            textSize = 14f
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        box.addView(tvProg)
        box.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = pad / 2 })

        val progDlg = AlertDialog.Builder(activity)
            .setTitle(R.string.update_downloading_title)
            .setView(box)
            .setCancelable(false)
            .show()

        thread(name = "fg-update-dl") {
            val outFile = File(File(activity.cacheDir, "updates").apply { mkdirs() }, "family-guardian.apk")
            val ok = downloadFile(info.apkUrl, outFile) { pct ->
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        bar.isIndeterminate = pct < 0
                        if (pct >= 0) {
                            bar.progress = pct
                            tvProg.text = L10n.s(R.string.update_downloading, pct)
                        }
                    }
                }
            }
            val shaOk = ok && (info.sha256.isBlank() || sha256Hex(outFile).equals(info.sha256, ignoreCase = true))
            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                progDlg.dismiss()
                if (!shaOk) {
                    outFile.delete()
                    Toast.makeText(activity, L10n.s(R.string.update_download_failed), Toast.LENGTH_LONG).show()
                    return@post
                }
                promptOrInstall(activity, outFile)
            }
        }
    }

    private fun promptOrInstall(activity: AppCompatActivity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            pendingApkFile = apkFile
            AlertDialog.Builder(activity)
                .setTitle(R.string.update_perm_title)
                .setMessage(R.string.update_perm_body)
                .setPositiveButton(R.string.update_perm_btn) { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${activity.packageName}")
                            )
                        )
                    } catch (_: Exception) {
                        Toast.makeText(activity, L10n.s(R.string.update_download_failed), Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton(R.string.cancel) { _, _ -> pendingApkFile = null }
                .show()
            return
        }
        launchApkInstaller(activity, apkFile)
    }

    private fun launchApkInstaller(ctx: Context, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "launchApkInstaller failed: ${e.message}")
            Toast.makeText(ctx, L10n.s(R.string.update_download_failed), Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Child-side remote update triggered by parent's UPDATE_APP command.
     * Installs silently via PackageInstaller when Device Owner; otherwise posts a
     * notification that opens Android's package installer on tap.
     */
    fun performChildRemoteUpdate(ctx: Context, isDeviceOwner: Boolean) {
        val app = ctx.applicationContext
        thread(name = "fg-child-update") {
            val info = fetchLatestRelease()
            if (info == null) {
                EventReporter.record(app, ActivityEvent.BOOT, L10n.s(R.string.update_check_failed))
                return@thread
            }
            if (!isNewer(info)) {
                EventReporter.record(
                    app, ActivityEvent.BOOT,
                    L10n.s(R.string.update_up_to_date_body, BuildConfig.VERSION_NAME)
                )
                return@thread
            }

            val apkFile = File(File(app.cacheDir, "updates").apply { mkdirs() }, "family-guardian.apk")
            val ok = downloadFile(info.apkUrl, apkFile) {}
            val shaOk = ok && (info.sha256.isBlank() || sha256Hex(apkFile).equals(info.sha256, ignoreCase = true))
            if (!shaOk) {
                apkFile.delete()
                EventReporter.record(app, ActivityEvent.BOOT, L10n.s(R.string.update_download_failed))
                return@thread
            }

            if (isDeviceOwner && installSilently(app, apkFile)) {
                return@thread
            }

            // Standard child fallback: notify so user/parent can tap to install.
            postInstallNotification(app, apkFile, info.versionName)
        }
    }

    private fun installSilently(ctx: Context, apkFile: File): Boolean = try {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            FileInputStream(apkFile).use { input ->
                session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val pi = UpdateInstallReceiver.createStatusPendingIntent(ctx)
            session.commit(pi.intentSender)
        }
        true
    } catch (e: Exception) {
        Log.e(TAG, "Silent PackageInstaller failed: ${e.message}")
        false
    }

    private fun postInstallNotification(ctx: Context, apkFile: File, versionName: String) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pi = PendingIntent.getActivity(
                ctx,
                9105,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(ctx, App.CH_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(L10n.s(R.string.update_available_title))
                .setContentText(L10n.s(R.string.update_tap_install_child, versionName))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            ctx.getSystemService(NotificationManager::class.java)?.notify(9106, n)
        } catch (e: Exception) {
            Log.e(TAG, "postInstallNotification failed: ${e.message}")
        }
    }

    private fun openFollowRedirects(urlStr: String, acceptJson: Boolean = false): HttpURLConnection? {
        var current = urlStr
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "FamilyGuardian/${BuildConfig.VERSION_NAME}")
                if (acceptJson) setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return null
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        return null
    }

    private fun httpGetText(urlStr: String, acceptJson: Boolean = false): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openFollowRedirects(urlStr, acceptJson) ?: return null
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.w(TAG, "httpGetText($urlStr) failed: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadFile(urlStr: String, dest: File, onProgress: (Int) -> Unit): Boolean {
        var conn: HttpURLConnection? = null
        val tmp = File(dest.parentFile, dest.name + ".part")
        return try {
            conn = openFollowRedirects(urlStr) ?: return false
            if (conn.responseCode !in 200..299) return false
            val total = conn.contentLengthLong
            var readTotal = 0L
            val buf = ByteArray(16 * 1024)
            var lastPct = -1
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        val pct = if (total > 0) ((readTotal * 100) / total).toInt().coerceIn(0, 100) else -1
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
        } catch (e: Exception) {
            Log.e(TAG, "downloadFile failed: ${e.message}")
            tmp.delete()
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
