package com.tarek.guardian.monitor

import com.tarek.guardian.R
import com.tarek.guardian.L10n
import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.telecom.TelecomManager
import com.tarek.guardian.Prefs
import com.tarek.guardian.data.Alert
import com.tarek.guardian.data.FirebaseRepo
import com.tarek.guardian.data.LockCalls
import com.tarek.guardian.ui.LockScreenActivity
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.tarek.guardian.admin.PolicyManager
import com.tarek.guardian.data.ActivityEvent

/**
 * Enforces app blocking + time limits. When a blocked app comes to the
 * foreground, we bounce the user back Home. "*" means the whole device is locked.
 *
 * ## The Recent Apps bypass
 * Event-driven detection alone (TYPE_WINDOW_STATE_CHANGED) has a known gap: a
 * child opens a blocked app, gets bounced Home, then opens the Recent Apps /
 * Overview screen and switches back to that app's card directly — on some
 * OEM launchers (the "lock this app" pin some skins offer on a recents card)
 * this can resume the task without a fresh window-state-changed event ever
 * reaching this service, so the block never re-fires and the app keeps
 * running.
 *
 * The fix is a second, independent detection path: poll the actually-focused
 * window directly every [POLL_MS] via [getRootInActiveWindow], regardless of
 * whether or which accessibility event fired. Whatever got the blocked app to
 * the front — a normal launch, a task switch, a recents "lock" — it is caught
 * again within one poll interval. This does not touch MonitorService or the
 * Firebase listeners; it does now also call into [PolicyManager] (see below).
 *
 * ## Whole-device lock ("*") also forces a real screen lock
 * Bouncing to Home is a request, not a guarantee — some device/launcher
 * combinations can silently ignore [performGlobalAction]. When the whole
 * device is meant to be locked, that is not good enough, so this also calls
 * [PolicyManager.lockNow] every time it fires, on the same ~700ms cadence.
 */
class AppBlockService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastSeenPkg: String? = null
    private var lastContentScanMs: Long = 0L
    private var lastPowerReportMs: Long = 0L
    private val policyMgr by lazy { PolicyManager(this) }

    private val poll = object : Runnable {
        override fun run() {
            try {
                pollForeground()
            } catch (_: Exception) {
                // getRootInActiveWindow() can throw/return stale data mid window
                // transition — never let that kill the polling loop itself.
            }
            val delay = if (deviceLocked()) POLL_LOCKED_MS else POLL_MS
            handler.postDelayed(this, delay)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        if (blockedPackages.isEmpty()) restoreFromPrefs(this)
        syncLockOverlay()
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return
        val pkg = event.packageName?.toString() ?: return

        try {
            if (shouldBlockPowerMenu() && PowerMenuDetector.isSystemPowerPackage(pkg)) {
                val now = System.currentTimeMillis()
                val classHit = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                    PowerMenuDetector.isPowerDialogClassName(event.className?.toString())
                val shouldScanText = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    now - lastContentScanMs >= 180L
                if (classHit || (shouldScanText && scanForPowerMenu(event))) {
                    lastContentScanMs = now
                    interceptPowerMenu()
                    return
                }
                if (shouldScanText) lastContentScanMs = now
            }

            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                handleForegroundPackage(pkg)
            }
        } catch (_: Exception) {
        }
    }

    /** Backup path — see class doc. */
    private fun pollForeground() {
        val u = Prefs.getOfflineUnlock(this)
        val now = System.currentTimeMillis()
        if (OfflineUnlockLogic.isTempUnlockExpired(u, now)) {
            Prefs.clearOfflineUnlock(this)
            val next = HashSet(blockedPackages).apply { add("*") }
            blockedPackages = next
            Prefs.setPersistedBlockedPackages(this, next)
            syncLockOverlay()
            policyMgr.lockNow()
            return
        }
        syncLockOverlay()
        if (shouldBlockPowerMenu() && !PowerGuardOverlay.isShowing && scanWindowsForPowerMenu()) {
            interceptPowerMenu()
            return
        }
        val pkg = rootInActiveWindow?.packageName?.toString() ?: return
        handleForegroundPackage(pkg)
    }

    private fun syncLockOverlay() {
        if (!deviceLocked()) {
            LockScreenOverlay.dismiss()
            return
        }
        if (PowerGuardOverlay.isShowing || inCall() || System.currentTimeMillis() < graceUntil) {
            LockScreenOverlay.dismiss()
            return
        }
        if (!LockScreenOverlay.isShowing && !LockScreenActivity.isVisible) {
            LockScreenOverlay.show(this)
        }
    }

    private fun shouldBlockPowerMenu(): Boolean {
        if (System.currentTimeMillis() < powerGraceUntil) return false
        return (deviceLocked() && blockPowerWhenLocked) || blockPowerAlways
    }

    private fun scanForPowerMenu(event: AccessibilityEvent): Boolean {
        val labels = ArrayList<String>(32)
        val src = try { event.source } catch (_: Exception) { null }
        if (src != null) {
            try {
                collectLabels(src, labels, maxNodes = 80)
            } finally {
                @Suppress("DEPRECATION")
                runCatching { src.recycle() }
            }
        }
        if (PowerMenuDetector.containsPowerMenuLabels(labels)) return true
        return scanWindowsForPowerMenu()
    }

    private fun scanWindowsForPowerMenu(): Boolean {
        val winList = try { windows } catch (_: Exception) { null } ?: return false
        for (win in winList) {
            val root = try { win.root } catch (_: Exception) { null } ?: continue
            try {
                val winPkg = root.packageName?.toString() ?: ""
                if (!PowerMenuDetector.isSystemPowerPackage(winPkg)) continue
                val labels = ArrayList<String>(32)
                collectLabels(root, labels, maxNodes = 80)
                if (PowerMenuDetector.containsPowerMenuLabels(labels)) return true
            } finally {
                @Suppress("DEPRECATION")
                runCatching { root.recycle() }
            }
        }
        return false
    }

    private fun collectLabels(
        node: AccessibilityNodeInfo,
        out: MutableList<String>,
        maxNodes: Int,
        visited: IntArray = intArrayOf(0)
    ) {
        if (visited[0] >= maxNodes) return
        visited[0]++
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        val count = node.childCount
        for (i in 0 until count) {
            if (visited[0] >= maxNodes) break
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            try {
                collectLabels(child, out, maxNodes, visited)
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun dismissSystemPowerMenu() {
        performGlobalAction(GLOBAL_ACTION_BACK)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            runCatching { sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)) }
        }
        handler.postDelayed({ runCatching { performGlobalAction(GLOBAL_ACTION_BACK) } }, 150L)
    }

    private fun interceptPowerMenu() {
        dismissSystemPowerMenu()
        val now = System.currentTimeMillis()
        if (now - lastPowerReportMs >= 30_000L) {
            lastPowerReportMs = now
            EventReporter.record(
                this,
                ActivityEvent.POWER,
                L10n.s(R.string.ev_power_blocked),
                L10n.s(R.string.alert_power_blocked_body)
            )
            val pairCode = Prefs.getPairCode(this)
            if (!pairCode.isNullOrBlank()) {
                FirebaseRepo.pushAlert(
                    pairCode,
                    Alert(
                        type = Alert.TAMPER,
                        title = L10n.s(R.string.alert_power_blocked_title),
                        body = L10n.s(R.string.alert_power_blocked_body),
                        ts = now
                    )
                )
            }
        }

        LockScreenOverlay.dismiss()
        PowerGuardOverlay.show(
            service = this,
            onPinVerified = { grantPowerMenuGrace(60_000L) },
            onWrongPin = {
                EventReporter.record(
                    this,
                    ActivityEvent.POWER,
                    L10n.s(R.string.alert_power_wrong_pin),
                    L10n.s(R.string.alert_power_blocked_body)
                )
            },
            onDismissed = {
                if (deviceLocked()) syncLockOverlay()
            }
        )
    }

    /**
     * Shared by both detection paths. Only reports/toasts once per actual
     * switch (tracked via [lastSeenPkg]), but re-issues the Home bounce on
     * every call for as long as a blocked package stays in front — so a
     * recents card that keeps resuming the same task gets evicted every time,
     * not just once.
     */
    private fun handleForegroundPackage(pkg: String) {
        if (pkg == packageName) return
        val changed = pkg != lastSeenPkg

        val blocked = blockedPackages
        val whole = blocked.contains("*")

        // Whole-device lock: a call in progress (or the phone app, when the
        // parent allows all calls) stays usable.
        if (whole && callUiAllowed(pkg)) {
            LockScreenOverlay.dismiss()
            lastSeenPkg = pkg
            lastForegroundPkg = pkg
            return
        }
        // Always keep our Concept 3 lock overlay in front while locked (even
        // when LockCalls.OFF) so the Parent Offline PIN entry stays reachable.
        if (whole && isLauncher(pkg)) {
            if (!PowerGuardOverlay.isShowing) syncLockOverlay()
            lastSeenPkg = pkg
            lastForegroundPkg = pkg
            return
        }

        val isBlocked = whole || blocked.contains(pkg)

        if (isBlocked && !isSystemUi(pkg)) {
            if (!PowerGuardOverlay.isShowing) {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            if (whole && !PowerGuardOverlay.isShowing) {
                syncLockOverlay()
            }
            if (changed) {
                Toast.makeText(this, L10n.s(R.string.blocked_by_parent), Toast.LENGTH_SHORT).show()
                EventReporter.recordApp(
                    this, ActivityEvent.APP_BLOCKED, pkg, L10n.s(R.string.ev_tried_blocked)
                )
            }
            lastSeenPkg = pkg
            lastForegroundPkg = pkg
            return
        }

        // The launcher and system UI are not interesting to a parent, and the
        // launcher reappears between every app switch, so it would dominate the feed.
        if (changed && !isSystemUi(pkg)) {
            EventReporter.recordApp(this, ActivityEvent.APP_OPENED, pkg)
        }
        lastSeenPkg = pkg
        lastForegroundPkg = pkg
    }

    private fun isSystemUi(pkg: String): Boolean =
        pkg.contains("launcher") || pkg == "com.android.systemui" || pkg.contains("systemui")

    private val homePkg: String? by lazy {
        try {
            packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            )?.activityInfo?.packageName
        } catch (_: Exception) { null }
    }

    private fun isLauncher(pkg: String): Boolean = pkg.contains("launcher") || pkg == homePkg

    private val defaultDialer: String? by lazy {
        try { getSystemService(TelecomManager::class.java)?.defaultDialerPackage } catch (_: Exception) { null }
    }

    /** The dialer / in-call screen, whatever this phone calls it. */
    private fun isPhonePkg(pkg: String): Boolean =
        pkg == defaultDialer || pkg.contains("incallui") || pkg.contains("dialer") ||
            (lockCalls == LockCalls.ALL && pkg.contains("contacts"))

    @android.annotation.SuppressLint("MissingPermission")
    private fun inCall(): Boolean {
        try {
            if (getSystemService(TelecomManager::class.java)?.isInCall == true) return true
        } catch (_: Exception) {
        }
        return try {
            val m = (getSystemService(AUDIO_SERVICE) as AudioManager).mode
            m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL
        } catch (_: Exception) { false }
    }

    /** May this package stay in front while the whole device is locked? */
    private fun callUiAllowed(pkg: String): Boolean {
        // The system side of telephony, including the emergency dialer.
        if (pkg == "com.android.phone" || pkg == "com.android.server.telecom") return true
        val inGrace = System.currentTimeMillis() < graceUntil
        if (inGrace && (pkg.contains("permissioncontroller") || pkg.contains("packageinstaller"))) return true
        if (!isPhonePkg(pkg)) return false
        return lockCalls == LockCalls.ALL || inGrace || inCall()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        LockScreenOverlay.dismiss()
        PowerGuardOverlay.dismiss(notifyCallback = false)
        handler.removeCallbacks(poll)
        super.onDestroy()
    }

    companion object {
        /** Updated live by MonitorService from the current Policy. */
        @Volatile
        var blockedPackages: HashSet<String> = HashSet()

        /**
         * Whatever was foreground last, event-driven or polled. Read by
         * MonitorService.checkScreenPinning() so a pin-attempt alert can name
         * the app, instead of just saying "something" got pinned.
         */
        @Volatile
        var lastForegroundPkg: String? = null

        /** [LockCalls] mode from the current Policy. */
        @Volatile var lockCalls: String = LockCalls.TRUSTED
        /** Show the SOS button on the lock screen. */
        @Volatile var sosOnLock: Boolean = true
        /** Block Power Off / Restart menu while device is locked (default ON). */
        @Volatile var blockPowerWhenLocked: Boolean = true
        /** Block Power Off / Restart menu at all times unless PIN entered. */
        @Volatile var blockPowerAlways: Boolean = false
        @Volatile private var powerGraceUntil: Long = 0L
        @Volatile private var graceUntil: Long = 0L
        @Volatile private var instance: AppBlockService? = null

        /** Briefly lets the power menu stay open after Parent PIN is verified. */
        fun grantPowerMenuGrace(ms: Long) { powerGraceUntil = System.currentTimeMillis() + ms }

        /** Applies a local offline unlock (permanent or temporary) using Parent PIN. */
        fun applyOfflineUnlock(ctx: Context, mode: UnlockMode) {
            val state = OfflineUnlockLogic.createForMode(mode, System.currentTimeMillis())
            Prefs.setOfflineUnlock(ctx, state)
            val next = HashSet(blockedPackages).apply { remove("*") }
            blockedPackages = next
            Prefs.setPersistedBlockedPackages(ctx, next)
            LockScreenOverlay.dismiss()
        }

        /** Restores lock & power-guard state immediately across offline reboots. */
        fun restoreFromPrefs(ctx: Context) {
            val saved = Prefs.getPersistedBlockedPackages(ctx)
            if (saved.isNotEmpty() && blockedPackages.isEmpty()) {
                blockedPackages = HashSet(saved)
            }
            val u = Prefs.getOfflineUnlock(ctx)
            val now = System.currentTimeMillis()
            if (OfflineUnlockLogic.isUnlockActive(u, now)) {
                val next = HashSet(blockedPackages).apply { remove("*") }
                blockedPackages = next
                Prefs.setPersistedBlockedPackages(ctx, next)
            } else if (OfflineUnlockLogic.isTempUnlockExpired(u, now)) {
                Prefs.clearOfflineUnlock(ctx)
                val next = HashSet(blockedPackages).apply { add("*") }
                blockedPackages = next
                Prefs.setPersistedBlockedPackages(ctx, next)
            }
            blockPowerWhenLocked = Prefs.isBlockPowerWhenLocked(ctx)
            blockPowerAlways = Prefs.isBlockPowerAlways(ctx)
        }

        /** Briefly lets the call screen / permission dialog through, right after a tap on the lock screen. */
        fun grace(ms: Long) { graceUntil = System.currentTimeMillis() + ms }

        fun deviceLocked(): Boolean = blockedPackages.contains("*")

        /** Brings the lock screen (calls + offline Parent PIN unlock) to the front. */
        fun showLockScreen(ctx: Context) {
            val svc = instance
            if (svc != null) {
                LockScreenOverlay.show(svc)
                return
            }
            try {
                ctx.startActivity(
                    Intent(ctx, LockScreenActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            } catch (_: Exception) {
            }
        }

        /** Frequent enough to close the recents-switch gap without being wasteful. */
        private const val POLL_MS = 700L
        private const val POLL_LOCKED_MS = 450L

        /**
         * Whether the user has actually turned this specific accessibility
         * service on in system Settings — the one thing app blocking, the
         * whole-device lock ("*"), daily/per-app time limits and schedule
         * blocking all depend on, independently of Device Admin or the VPN.
         *
         * Checked directly against Settings.Secure rather than trusting an
         * in-memory "connected" flag, so it stays correct even if it was
         * switched off from outside this app entirely — some OEM security
         * centres (Huawei's included) are known to silently re-disable
         * third-party accessibility services on their own, with nothing in
         * this process ever getting a callback to notice.
         */
        fun isEnabled(ctx: Context): Boolean {
            val expected = ComponentName(ctx, AppBlockService::class.java).flattenToString()
            val enabled = try {
                Settings.Secure.getString(
                    ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            } catch (_: Exception) {
                null
            } ?: return false
            return enabled.splitToSequence(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
