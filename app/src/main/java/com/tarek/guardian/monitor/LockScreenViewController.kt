package com.tarek.guardian.monitor

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared UI controller for Concept 3 ("Friendly Break Card") and its embedded
 * Offline Parent PIN sheet. Uses only standard Android views so it runs
 * identically inside [LockScreenOverlay] (TYPE_ACCESSIBILITY_OVERLAY) and
 * [com.tarek.guardian.ui.LockScreenActivity].
 */
class LockScreenViewController(
    private val ctx: Context,
    private val root: View,
    private val onRequestCall: (number: String) -> Unit,
    private val onRequestDialer: () -> Unit,
    private val onUnlocked: () -> Unit,
    private val onShouldDismiss: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var cooldownTick: Runnable? = null

    private val pinScrim: View = root.findViewById(R.id.pinSheetScrim)
    private val pinContainer: View = root.findViewById(R.id.pinSheetContainer)

    val isPinSheetOpen: Boolean
        get() = pinScrim.visibility == View.VISIBLE

    private val watch = object : Runnable {
        override fun run() {
            if (!AppBlockService.deviceLocked()) {
                onShouldDismiss()
                return
            }
            updateLiveStatus()
            handler.postDelayed(this, 1000L)
        }
    }

    init {
        root.findViewById<View>(R.id.btnLockParentPin).setOnClickListener { openPinSheet() }
        pinScrim.setOnClickListener { closePinSheet() }
        pinContainer.setOnClickListener { /* swallow taps inside the sheet */ }
        root.findViewById<View>(R.id.btnPinClose).setOnClickListener { closePinSheet() }
    }

    fun start() {
        refresh()
        updateLiveStatus()
        handler.removeCallbacks(watch)
        handler.post(watch)
    }

    fun stop() {
        handler.removeCallbacks(watch)
        cooldownTick?.let { handler.removeCallbacks(it) }
        cooldownTick = null
    }

    fun closePinSheetIfOpen(): Boolean {
        if (!isPinSheetOpen) return false
        closePinSheet()
        return true
    }

    fun refresh() {
        val code = Prefs.getPairCode(ctx)
        val childName = if (!code.isNullOrBlank()) Prefs.getChildLabel(ctx, code)?.trim().orEmpty() else ""
        root.findViewById<TextView>(R.id.tvLockTitle).text =
            if (childName.isNotBlank()) L10n.s(R.string.lock_break_title_named, childName)
            else L10n.s(R.string.lock_break_title_generic)

        val callsAllowed = AppBlockService.lockCalls != LockCalls.OFF
        root.findViewById<TextView>(R.id.tvLockSub).text = L10n.s(
            if (callsAllowed) R.string.lock_break_sub_calls else R.string.lock_break_sub_off
        )

        val callsSection = root.findViewById<View>(R.id.llLockCallsSection)
        callsSection.visibility = if (callsAllowed) View.VISIBLE else View.GONE

        if (callsAllowed) {
            renderQuickCallCircles()
        }

        val sos = root.findViewById<View>(R.id.btnLockSos)
        root.findViewById<TextView>(R.id.tvLockSosLabel).text = L10n.s(R.string.sos_button)
        sos.visibility = if (AppBlockService.sosOnLock) View.VISIBLE else View.GONE
        sos.setOnClickListener {
            val pairCode = Prefs.getPairCode(ctx)
            if (pairCode.isNullOrEmpty()) {
                Toast.makeText(ctx, L10n.s(R.string.sos_unpaired), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(ctx, L10n.s(R.string.sos_sent_parent), Toast.LENGTH_LONG).show()
                SosReporter.trigger(ctx, pairCode)
            }
        }
    }

    private data class QuickActionItem(
        val label: String,
        val isDialer: Boolean,
        val number: String = ""
    )

    private fun renderQuickCallCircles() {
        val host = root.findViewById<LinearLayout>(R.id.lockNumbersHost)
        host.removeAllViews()

        val snap = CallPolicyStore.load(ctx)
        val seen = HashSet<String>()
        val numbers = (snap.priority.toList() + snap.allowed.filter { !NumberUtils.matchesAny(it, snap.blocked) })
            .filter { it.isNotBlank() && seen.add(NumberUtils.key(it)) }

        val items = ArrayList<QuickActionItem>(numbers.size + 1)
        for (n in numbers) {
            val name = try { ContactsLookup.displayName(ctx, n) } catch (_: Exception) { null }
            items.add(QuickActionItem(label = name ?: NumberUtils.display(n), isDialer = false, number = n))
        }
        if (AppBlockService.lockCalls == LockCalls.ALL) {
            items.add(QuickActionItem(label = L10n.s(R.string.lock_dialer_short), isDialer = true))
        }

        val empty = root.findViewById<TextView>(R.id.tvLockEmpty)
        empty.text = L10n.s(R.string.lock_no_numbers)
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        if (items.isEmpty()) return

        val fontSemibold = ResourcesCompat.getFont(ctx, R.font.ibm_plex_sans_arabic_semibold)
        val rows = items.chunked(3)
        for ((rowIdx, chunk) in rows.withIndex()) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (rowIdx > 0) topMargin = dp(18) }
            }
            for (item in chunk) {
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

                    val circle = FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
                        isClickable = true
                        isFocusable = true
                        background = ContextCompat.getDrawable(
                            ctx,
                            if (item.isDialer) R.drawable.bg_break_circle_dial else R.drawable.bg_break_circle_btn
                        )
                        addView(ImageView(ctx).apply {
                            val sz = if (item.isDialer) dp(24) else dp(26)
                            layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER)
                            setImageResource(
                                if (item.isDialer) R.drawable.ic_lock_dialer else R.drawable.ic_lock_phone
                            )
                        })
                        setOnClickListener {
                            if (item.isDialer) onRequestDialer() else onRequestCall(item.number)
                        }
                    }
                    addView(circle)

                    addView(TextView(ctx).apply {
                        text = item.label
                        textSize = 13f
                        typeface = fontSemibold
                        setTextColor(Color.parseColor("#E2ECF7"))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                }
                row.addView(cell)
            }
            host.addView(row)
        }
    }

    private fun updateLiveStatus() {
        val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
        root.findViewById<TextView>(R.id.tvLockTime).text = timeFmt.format(Date())

        val batt = batteryPercent()
        val battChip = root.findViewById<View>(R.id.llChipBattery)
        if (batt in 0..100) {
            battChip.visibility = View.VISIBLE
            root.findViewById<TextView>(R.id.tvLockBattery).text = "$batt%"
        } else {
            battChip.visibility = View.GONE
        }

        val online = isOnline()
        root.findViewById<TextView>(R.id.tvLockNetStatus).text =
            L10n.s(if (online) R.string.lock_online_badge else R.string.lock_offline_badge)
        root.findViewById<View>(R.id.viewNetDot).background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (online) "#2DD4BF" else "#F4A261"))
        }
    }

    private fun isOnline(): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) {
        false
    }

    private fun batteryPercent(): Int = try {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    } catch (_: Exception) {
        -1
    }

    // ── Embedded Offline Parent PIN Sheet ────────────────────────────────────

    private fun openPinSheet() {
        if (isPinSheetOpen) return
        setupPinSheet()
        pinScrim.alpha = 0f
        pinScrim.visibility = View.VISIBLE
        pinScrim.animate().alpha(1f).setDuration(180L).start()
        pinContainer.translationY = dp(220).toFloat()
        pinContainer.animate()
            .translationY(0f)
            .setDuration(240L)
            .setInterpolator(FastOutSlowInInterpolator())
            .start()
    }

    private fun closePinSheet() {
        if (!isPinSheetOpen) return
        cooldownTick?.let { handler.removeCallbacks(it) }
        cooldownTick = null
        pinContainer.animate().translationY(dp(200).toFloat()).setDuration(160L).start()
        pinScrim.animate().alpha(0f).setDuration(160L).withEndAction {
            pinScrim.visibility = View.GONE
            pinContainer.translationY = 0f
        }.start()
    }

    private fun setupPinSheet() {
        val expectedPin = Prefs.getChildPin(ctx).trim()
        val hasPin = expectedPin.length >= 4
        val tvNoPin = root.findViewById<TextView>(R.id.tvPinNoPinNotice)
        val llContent = root.findViewById<View>(R.id.llPinContent)
        val llDots = root.findViewById<LinearLayout>(R.id.llPinDots)
        val tvError = root.findViewById<TextView>(R.id.tvPinError)
        val llKeypad = root.findViewById<View>(R.id.llKeypad)
        val btnModePerm = root.findViewById<TextView>(R.id.btnModePerm)
        val btnMode30m = root.findViewById<TextView>(R.id.btnMode30m)
        val btnMode60m = root.findViewById<TextView>(R.id.btnMode60m)

        if (!hasPin) {
            tvNoPin.visibility = View.VISIBLE
            llContent.visibility = View.GONE
            return
        }

        tvNoPin.visibility = View.GONE
        llContent.visibility = View.VISIBLE
        tvError.text = ""

        val pinLen = expectedPin.length.coerceIn(4, 12)
        val dots = ArrayList<View>(pinLen)
        llDots.removeAllViews()
        for (i in 0 until pinLen) {
            val dot = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    if (i > 0) marginStart = dp(12)
                }
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_pin_dot_empty)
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
                    ctx, if (active) R.drawable.bg_pin_mode_active else R.drawable.bg_pin_mode_idle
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
                    ctx, if (i < entered.length) R.drawable.bg_pin_dot_filled else R.drawable.bg_pin_dot_empty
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

        fun setKeypadEnabled(enabled: Boolean) {
            llKeypad.alpha = if (enabled) 1f else 0.45f
            listOf(
                R.id.btnKey0, R.id.btnKey1, R.id.btnKey2, R.id.btnKey3, R.id.btnKey4,
                R.id.btnKey5, R.id.btnKey6, R.id.btnKey7, R.id.btnKey8, R.id.btnKey9,
                R.id.btnKeyClear, R.id.btnKeyBack
            ).forEach { root.findViewById<View>(it).isEnabled = enabled }
        }

        fun updateCooldownUi() {
            val until = Prefs.getPinCooldownUntil(ctx)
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
                val cooldownPrefix = L10n.s(R.string.lock_pin_cooldown, 1).take(10)
                if (tvError.text?.startsWith(cooldownPrefix) == true) {
                    tvError.text = ""
                }
            }
        }

        fun onDigit(d: String) {
            if (Prefs.getPinCooldownUntil(ctx) > System.currentTimeMillis()) {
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
                currentFails = Prefs.getPinFailCount(ctx),
                cooldownUntilMs = Prefs.getPinCooldownUntil(ctx),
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
                    Prefs.setPinGuardState(ctx, 0, 0L)
                    AppBlockService.applyOfflineUnlock(ctx, selectedMode)
                    val evMsg = if (selectedMode == UnlockMode.PERMANENT) {
                        L10n.s(R.string.ev_unlocked_offline_perm)
                    } else {
                        L10n.s(R.string.ev_unlocked_offline_temp, (selectedMode.durationMs / 60_000L).toInt())
                    }
                    EventReporter.record(ctx, ActivityEvent.UNLOCK, evMsg)
                    val toastMsg = if (selectedMode == UnlockMode.PERMANENT) {
                        L10n.s(R.string.lock_unlocked_perm_toast)
                    } else {
                        L10n.s(R.string.lock_unlocked_temp_toast, (selectedMode.durationMs / 60_000L).toInt())
                    }
                    Toast.makeText(ctx, toastMsg, Toast.LENGTH_LONG).show()
                    stop()
                    onUnlocked()
                }
                is PinCheckResult.Wrong -> {
                    Prefs.setPinGuardState(ctx, res.newFailCount, res.cooldownUntilMs)
                    entered.clear()
                    refreshDots()
                    shakeDots()
                    if (res.cooldownUntilMs > 0L) {
                        EventReporter.record(
                            ctx,
                            ActivityEvent.TAMPER,
                            L10n.s(R.string.alert_lock_wrong_pin_title),
                            L10n.s(R.string.alert_lock_wrong_pin_body)
                        )
                        val pairCode = Prefs.getPairCode(ctx)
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
            root.findViewById<View>(id).setOnClickListener { onDigit(digit) }
        }
        root.findViewById<View>(R.id.btnKeyClear).setOnClickListener {
            entered.clear()
            refreshDots()
            if (Prefs.getPinCooldownUntil(ctx) <= System.currentTimeMillis()) tvError.text = ""
        }
        root.findViewById<View>(R.id.btnKeyBack).setOnClickListener {
            if (entered.isNotEmpty()) {
                entered.deleteCharAt(entered.length - 1)
                refreshDots()
            }
        }

        updateCooldownUi()
    }

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
}
