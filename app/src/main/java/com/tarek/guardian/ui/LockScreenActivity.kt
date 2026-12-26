package com.tarek.guardian.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.tarek.guardian.L10n
import com.tarek.guardian.Prefs
import com.tarek.guardian.R
import com.tarek.guardian.calls.CallPolicyStore
import com.tarek.guardian.calls.ContactsLookup
import com.tarek.guardian.calls.NumberUtils
import com.tarek.guardian.data.ActivityEvent
import com.tarek.guardian.data.Alert
import com.tarek.guardian.data.FirebaseRepo
import com.tarek.guardian.data.LockCalls
import com.tarek.guardian.monitor.AppBlockService
import com.tarek.guardian.monitor.EventReporter
import com.tarek.guardian.monitor.PinAttemptGuard
import com.tarek.guardian.monitor.PinCheckResult
import com.tarek.guardian.monitor.SosReporter
import com.tarek.guardian.monitor.UnlockMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Concept 1 — "Calm Guardian Clock" lock screen.
 *
 * Shown while the device is locked by the parent (even when calls are disabled
 * or the phone is offline) so the parent can always unlock locally via the
 * built-in Offline Parent PIN sheet, permanently or temporarily (30m / 1h).
 */
class LockScreenActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var pendingNumber: String? = null
    private var activePinDialog: BottomSheetDialog? = null

    private val watch = object : Runnable {
        override fun run() {
            if (!AppBlockService.deviceLocked()) {
                activePinDialog?.dismiss()
                finish()
                return
            }
            updateLiveStatus()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.tarek.guardian.ThemeManager.applyActivityOverlay(this)
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        window.statusBarColor = Color.parseColor("#0D2038")
        window.navigationBarColor = Color.parseColor("#081220")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContentView(R.layout.activity_lock)
        // Back must not reveal whatever is underneath.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        findViewById<View>(R.id.btnLockParentTop).setOnClickListener { openParentPinSheet() }
        findViewById<View>(R.id.btnLockParentPin).setOnClickListener { openParentPinSheet() }
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        render()
        updateLiveStatus()
        handler.removeCallbacks(watch)
        handler.post(watch)
    }

    override fun onPause() {
        isVisible = false
        handler.removeCallbacks(watch)
        super.onPause()
    }

    override fun onDestroy() {
        isVisible = false
        isPinSheetOpen = false
        activePinDialog?.dismiss()
        activePinDialog = null
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun updateLiveStatus() {
        val now = Date()
        val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
        val dateFmt = SimpleDateFormat("EEEE، d MMMM", Locale.getDefault())
        findViewById<TextView>(R.id.tvLockTime).text = timeFmt.format(now)
        findViewById<TextView>(R.id.tvLockDate).text = dateFmt.format(now)

        val online = isOnline()
        val batt = batteryPercent()
        val statusText = buildString {
            append(L10n.s(if (online) R.string.lock_online_badge else R.string.lock_offline_badge))
            if (batt in 0..100) append("  ·  $batt%")
        }
        findViewById<TextView>(R.id.tvLockNetStatus).text = statusText
        findViewById<View>(R.id.viewNetDot).background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (online) "#2DD4BF" else "#F4A261"))
        }
    }

    private fun isOnline(): Boolean = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) {
        false
    }

    private fun batteryPercent(): Int = try {
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    } catch (_: Exception) {
        -1
    }

    private fun render() {
        val callsAllowed = AppBlockService.lockCalls != LockCalls.OFF
        findViewById<TextView>(R.id.tvLockTitle).text = L10n.s(R.string.lock_title_v2)
        findViewById<TextView>(R.id.tvLockSub).text = L10n.s(
            if (callsAllowed) R.string.lock_sub_calls_allowed else R.string.lock_sub_calls_off
        )

        val callsSection = findViewById<View>(R.id.llLockCallsSection)
        callsSection.visibility = if (callsAllowed) View.VISIBLE else View.GONE

        if (callsAllowed) {
            val host = findViewById<LinearLayout>(R.id.lockNumbersHost)
            host.removeAllViews()
            val snap = CallPolicyStore.load(this)
            val seen = HashSet<String>()
            val numbers = (snap.priority.toList() + snap.allowed.filter { !NumberUtils.matchesAny(it, snap.blocked) })
                .filter { it.isNotBlank() && seen.add(NumberUtils.key(it)) }

            val fontSemibold = ResourcesCompat.getFont(this, R.font.ibm_plex_sans_arabic_semibold)
            // Render crisp 2-column Bento pill rows matching the approved mockup.
            val rows = numbers.chunked(2)
            for ((rowIdx, pair) in rows.withIndex()) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (rowIdx > 0) topMargin = dp(10) }
                }
                for ((colIdx, n) in pair.withIndex()) {
                    val name = try { ContactsLookup.displayName(this, n) } catch (_: Exception) { null }
                    val label = name ?: NumberUtils.display(n)
                    val pill = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        isClickable = true
                        isFocusable = true
                        background = ContextCompat.getDrawable(this@LockScreenActivity, R.drawable.bg_lock_contact_pill)
                        setPadding(dp(12), dp(11), dp(12), dp(11))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx == 1) marginStart = dp(10)
                        }
                        setOnClickListener { call(n) }

                        addView(FrameLayout(this@LockScreenActivity).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                            background = ContextCompat.getDrawable(this@LockScreenActivity, R.drawable.bg_lock_contact_icon)
                            addView(ImageView(this@LockScreenActivity).apply {
                                layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                                setImageResource(R.drawable.ic_lock_phone)
                            })
                        })
                        addView(TextView(this@LockScreenActivity).apply {
                            text = label
                            textSize = 13.5f
                            typeface = fontSemibold
                            setTextColor(Color.WHITE)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginStart = dp(8) }
                        })
                    }
                    row.addView(pill)
                }
                if (pair.size == 1) {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) }
                    })
                }
                host.addView(row)
            }

            val empty = findViewById<TextView>(R.id.tvLockEmpty)
            empty.text = L10n.s(R.string.lock_no_numbers)
            empty.visibility = if (numbers.isEmpty()) View.VISIBLE else View.GONE

            val open = findViewById<MaterialButton>(R.id.btnLockOpenPhone)
            open.text = L10n.s(R.string.lock_open_phone)
            open.visibility = if (AppBlockService.lockCalls == LockCalls.ALL) View.VISIBLE else View.GONE
            open.setOnClickListener {
                AppBlockService.grace(8000L)
                try {
                    startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                }
            }
        }

        val sos = findViewById<View>(R.id.btnLockSos)
        findViewById<TextView>(R.id.tvLockSosLabel).text = L10n.s(R.string.sos_button)
        sos.visibility = if (AppBlockService.sosOnLock) View.VISIBLE else View.GONE
        sos.setOnClickListener {
            val code = Prefs.getPairCode(this)
            if (code.isNullOrEmpty()) {
                Toast.makeText(this, L10n.s(R.string.sos_unpaired), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, L10n.s(R.string.sos_sent_parent), Toast.LENGTH_LONG).show()
                SosReporter.trigger(this, code)
            }
        }
    }

    // ── Offline Parent PIN Bottom Sheet ──────────────────────────────────────

    private fun openParentPinSheet() {
        if (activePinDialog?.isShowing == true) return
        val dlg = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.dialog_lock_pin, null)
        dlg.setContentView(sheetView)
        dlg.setOnShowListener {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            sheet?.let {
                BottomSheetBehavior.from(it).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }

        val expectedPin = Prefs.getChildPin(this).trim()
        val hasPin = expectedPin.length >= 4
        val tvNoPin = sheetView.findViewById<TextView>(R.id.tvPinNoPinNotice)
        val llContent = sheetView.findViewById<View>(R.id.llPinContent)
        val llDots = sheetView.findViewById<LinearLayout>(R.id.llPinDots)
        val tvError = sheetView.findViewById<TextView>(R.id.tvPinError)
        val llKeypad = sheetView.findViewById<View>(R.id.llKeypad)
        val btnClose = sheetView.findViewById<View>(R.id.btnPinClose)
        val btnModePerm = sheetView.findViewById<TextView>(R.id.btnModePerm)
        val btnMode30m = sheetView.findViewById<TextView>(R.id.btnMode30m)
        val btnMode60m = sheetView.findViewById<TextView>(R.id.btnMode60m)

        btnClose.setOnClickListener { dlg.dismiss() }

        if (!hasPin) {
            tvNoPin.visibility = View.VISIBLE
            llContent.visibility = View.GONE
            isPinSheetOpen = true
            activePinDialog = dlg
            dlg.setOnDismissListener {
                isPinSheetOpen = false
                activePinDialog = null
            }
            dlg.show()
            return
        }

        tvNoPin.visibility = View.GONE
        llContent.visibility = View.VISIBLE

        val pinLen = expectedPin.length.coerceIn(4, 12)
        val dots = ArrayList<View>(pinLen)
        llDots.removeAllViews()
        for (i in 0 until pinLen) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    if (i > 0) marginStart = dp(12)
                }
                background = ContextCompat.getDrawable(this@LockScreenActivity, R.drawable.bg_pin_dot_empty)
            }
            dots.add(dot)
            llDots.addView(dot)
        }

        var selectedMode = UnlockMode.PERMANENT
        val entered = StringBuilder()

        fun refreshModeChips() {
            val pairs = listOf(
                btnModePerm to UnlockMode.PERMANENT,
                btnMode30m to UnlockMode.TEMP_30M,
                btnMode60m to UnlockMode.TEMP_60M
            )
            for ((tv, mode) in pairs) {
                val active = mode == selectedMode
                tv.background = ContextCompat.getDrawable(
                    this, if (active) R.drawable.bg_pin_mode_active else R.drawable.bg_pin_mode_idle
                )
                tv.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#94A8C4"))
            }
        }
        btnModePerm.setOnClickListener { selectedMode = UnlockMode.PERMANENT; refreshModeChips() }
        btnMode30m.setOnClickListener { selectedMode = UnlockMode.TEMP_30M; refreshModeChips() }
        btnMode60m.setOnClickListener { selectedMode = UnlockMode.TEMP_60M; refreshModeChips() }
        refreshModeChips()

        fun refreshDots() {
            for (i in dots.indices) {
                dots[i].background = ContextCompat.getDrawable(
                    this, if (i < entered.length) R.drawable.bg_pin_dot_filled else R.drawable.bg_pin_dot_empty
                )
            }
        }

        fun shakeDots() {
            llDots.animate().cancel()
            llDots.translationX = 0f
            llDots.animate().translationX(-16f).setDuration(45).withEndAction {
                llDots.animate().translationX(16f).setDuration(55).withEndAction {
                    llDots.animate().translationX(-10f).setDuration(45).withEndAction {
                        llDots.animate().translationX(0f).setDuration(45).start()
                    }.start()
                }.start()
            }.start()
        }

        var cooldownTick: Runnable? = null
        fun setKeypadEnabled(enabled: Boolean) {
            llKeypad.alpha = if (enabled) 1f else 0.45f
            val ids = listOf(
                R.id.btnKey0, R.id.btnKey1, R.id.btnKey2, R.id.btnKey3, R.id.btnKey4,
                R.id.btnKey5, R.id.btnKey6, R.id.btnKey7, R.id.btnKey8, R.id.btnKey9,
                R.id.btnKeyClear, R.id.btnKeyBack
            )
            ids.forEach { sheetView.findViewById<View>(it).isEnabled = enabled }
        }

        fun updateCooldownUi() {
            val until = Prefs.getPinCooldownUntil(this)
            val now = System.currentTimeMillis()
            if (until > now) {
                val remSec = ((until - now + 999L) / 1000L).toInt().coerceAtLeast(1)
                setKeypadEnabled(false)
                tvError.text = L10n.s(R.string.lock_pin_cooldown, remSec)
                cooldownTick?.let { handler.removeCallbacks(it) }
                val r = Runnable { updateCooldownUi() }
                cooldownTick = r
                handler.postDelayed(r, 1000L)
            } else {
                cooldownTick = null
                setKeypadEnabled(true)
                if (tvError.text?.contains("60") == true || tvError.text?.startsWith(L10n.s(R.string.lock_pin_cooldown, 1).take(10)) == true) {
                    tvError.text = ""
                }
            }
        }

        fun onDigit(d: String) {
            if (Prefs.getPinCooldownUntil(this) > System.currentTimeMillis()) {
                updateCooldownUi()
                return
            }
            if (entered.length >= pinLen) return
            entered.append(d)
            refreshDots()
            if (entered.length < pinLen) {
                tvError.text = ""
                return
            }

            val now = System.currentTimeMillis()
            val res = PinAttemptGuard.check(
                entered = entered.toString(),
                expected = expectedPin,
                currentFails = Prefs.getPinFailCount(this),
                cooldownUntilMs = Prefs.getPinCooldownUntil(this),
                nowMs = now
            )
            when (res) {
                is PinCheckResult.NoPinSet -> {
                    tvNoPin.visibility = View.VISIBLE
                    llContent.visibility = View.GONE
                }
                is PinCheckResult.Cooldown -> {
                    entered.clear()
                    refreshDots()
                    updateCooldownUi()
                }
                is PinCheckResult.Success -> {
                    Prefs.setPinGuardState(this, 0, 0L)
                    AppBlockService.applyOfflineUnlock(this, selectedMode)
                    val evMsg = if (selectedMode == UnlockMode.PERMANENT) {
                        L10n.s(R.string.ev_unlocked_offline_perm)
                    } else {
                        L10n.s(R.string.ev_unlocked_offline_temp, (selectedMode.durationMs / 60_000L).toInt())
                    }
                    EventReporter.record(this, ActivityEvent.UNLOCK, evMsg)
                    val toastMsg = if (selectedMode == UnlockMode.PERMANENT) {
                        L10n.s(R.string.lock_unlocked_perm_toast)
                    } else {
                        L10n.s(R.string.lock_unlocked_temp_toast, (selectedMode.durationMs / 60_000L).toInt())
                    }
                    Toast.makeText(this, toastMsg, Toast.LENGTH_LONG).show()
                    dlg.dismiss()
                    finish()
                }
                is PinCheckResult.Wrong -> {
                    Prefs.setPinGuardState(this, res.newFailCount, res.cooldownUntilMs)
                    entered.clear()
                    refreshDots()
                    shakeDots()
                    if (res.cooldownUntilMs > 0L) {
                        EventReporter.record(
                            this,
                            ActivityEvent.TAMPER,
                            L10n.s(R.string.alert_lock_wrong_pin_title),
                            L10n.s(R.string.alert_lock_wrong_pin_body)
                        )
                        val pairCode = Prefs.getPairCode(this)
                        if (!pairCode.isNullOrBlank()) {
                            FirebaseRepo.pushAlert(
                                pairCode,
                                Alert(
                                    type = Alert.TAMPER,
                                    title = L10n.s(R.string.alert_lock_wrong_pin_title),
                                    body = L10n.s(R.string.alert_lock_wrong_pin_body),
                                    ts = now
                                )
                            )
                        }
                        updateCooldownUi()
                    } else {
                        tvError.text = L10n.s(R.string.lock_pin_wrong_attempts, res.attemptsLeft)
                    }
                }
            }
        }

        listOf(
            R.id.btnKey0 to "0", R.id.btnKey1 to "1", R.id.btnKey2 to "2",
            R.id.btnKey3 to "3", R.id.btnKey4 to "4", R.id.btnKey5 to "5",
            R.id.btnKey6 to "6", R.id.btnKey7 to "7", R.id.btnKey8 to "8",
            R.id.btnKey9 to "9"
        ).forEach { (id, digit) ->
            sheetView.findViewById<View>(id).setOnClickListener { onDigit(digit) }
        }
        sheetView.findViewById<View>(R.id.btnKeyClear).setOnClickListener {
            entered.clear()
            refreshDots()
            if (Prefs.getPinCooldownUntil(this) <= System.currentTimeMillis()) tvError.text = ""
        }
        sheetView.findViewById<View>(R.id.btnKeyBack).setOnClickListener {
            if (entered.isNotEmpty()) {
                entered.deleteCharAt(entered.length - 1)
                refreshDots()
            }
        }

        updateCooldownUi()

        isPinSheetOpen = true
        activePinDialog = dlg
        dlg.setOnDismissListener {
            cooldownTick?.let { handler.removeCallbacks(it) }
            isPinSheetOpen = false
            activePinDialog = null
        }
        dlg.show()
    }

    private fun call(number: String) {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            pendingNumber = number
            AppBlockService.grace(30_000L)
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CALL_PHONE), REQ_CALL)
            return
        }
        AppBlockService.grace(8000L)
        try {
            startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)))
        } catch (e: Exception) {
            Toast.makeText(this, L10n.s(R.string.lock_call_perm), Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CALL) return
        val n = pendingNumber
        pendingNumber = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && n != null) call(n)
        else Toast.makeText(this, L10n.s(R.string.lock_call_perm), Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val REQ_CALL = 7

        @Volatile
        var isVisible: Boolean = false
            private set

        @Volatile
        var isPinSheetOpen: Boolean = false
            private set
    }
}
