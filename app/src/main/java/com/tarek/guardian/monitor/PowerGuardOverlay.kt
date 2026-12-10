package com.tarek.guardian.monitor

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.tarek.guardian.L10n
import com.tarek.guardian.Prefs
import com.tarek.guardian.R
import com.tarek.guardian.ThemeManager

/**
 * Accessibility overlay shown directly over any screen (including keyguard) when the
 * child tries to open the Power Off / Restart menu while protected.
 *
 * Uses a built-in numeric keypad instead of a soft keyboard, because Android blocks
 * or hides IME keyboards on locked keyguards.
 */
object PowerGuardOverlay {

    private const val AUTO_DISMISS_MS = 25_000L

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var rootView: View? = null
    private var onDismissCallback: (() -> Unit)? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    private val timeoutTask = Runnable { dismiss(notifyCallback = true) }

    fun show(
        service: AccessibilityService,
        onPinVerified: () -> Unit,
        onWrongPin: () -> Unit,
        onDismissed: () -> Unit
    ) {
        handler.post {
            if (isShowing && rootView != null) {
                resetTimer()
                return@post
            }

            val windowMgr = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            dismissInternal(notifyCallback = false)

            wm = windowMgr
            onDismissCallback = onDismissed

            val expectedPin = Prefs.getChildPin(service).trim()
            val hasPin = expectedPin.length >= 4
            val primary = ThemeManager.primaryColor(service)
            val cardBg = ContextCompat.getColor(service, R.color.surface_card)
            val textPrimary = ContextCompat.getColor(service, R.color.on_surface)
            val textSecondary = ContextCompat.getColor(service, R.color.on_surface_variant)
            val errColor = ContextCompat.getColor(service, R.color.error)
            val dotBgColor = ContextCompat.getColor(service, R.color.surface_container)

            fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).toInt()

            val backdrop = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundColor(Color.argb(205, 8, 12, 24))
                setPadding(dp(20), dp(24), dp(20), dp(24))
            }

            val card = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20), dp(22), dp(20), dp(18))
                background = GradientDrawable().apply {
                    setColor(cardBg)
                    cornerRadius = dp(20).toFloat()
                }
            }

            card.addView(TextView(service).apply {
                text = "🛡️"
                textSize = 36f
                gravity = Gravity.CENTER
            })

            card.addView(TextView(service).apply {
                text = L10n.s(R.string.power_guard_title)
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textPrimary)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(4))
            })

            card.addView(TextView(service).apply {
                text = L10n.s(if (hasPin) R.string.power_guard_pin_sub else R.string.power_guard_no_pin_sub)
                textSize = 13f
                setTextColor(textSecondary)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(12))
            })

            if (hasPin) {
                var entered = ""

                val tvDots = TextView(service).apply {
                    text = "○  ○  ○  ○"
                    textSize = 22f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(primary)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        setColor(dotBgColor)
                        cornerRadius = dp(12).toFloat()
                    }
                }
                val tvError = TextView(service).apply {
                    text = ""
                    textSize = 13f
                    setTextColor(errColor)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(4))
                }

                fun updateDots() {
                    val minDots = maxOf(expectedPin.length, entered.length)
                    tvDots.text = (0 until minDots).joinToString("  ") { i ->
                        if (i < entered.length) "●" else "○"
                    }
                }

                fun submitPin() {
                    resetTimer()
                    if (entered == expectedPin) {
                        dismissInternal(notifyCallback = false)
                        onPinVerified()
                        Toast.makeText(service, L10n.s(R.string.power_guard_unlocked_toast), Toast.LENGTH_SHORT).show()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            handler.postDelayed({
                                runCatching {
                                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                                }
                            }, 250L)
                        }
                    } else {
                        entered = ""
                        updateDots()
                        tvError.text = L10n.s(R.string.wrong_pin)
                        onWrongPin()
                    }
                }

                card.addView(tvDots, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                card.addView(tvError, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ))

                val keypadRows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("⌫", "0", "✓")
                )
                for (keys in keypadRows) {
                    val row = LinearLayout(service).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                    }
                    for (key in keys) {
                        val isSubmit = key == "✓"
                        val isBack = key == "⌫"
                        val btn = TextView(service).apply {
                            text = key
                            textSize = 20f
                            setTypeface(null, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            setTextColor(if (isSubmit) Color.WHITE else textPrimary)
                            background = GradientDrawable().apply {
                                setColor(if (isSubmit) primary else dotBgColor)
                                cornerRadius = dp(12).toFloat()
                            }
                            setOnClickListener {
                                resetTimer()
                                tvError.text = ""
                                when {
                                    isSubmit -> submitPin()
                                    isBack -> {
                                        if (entered.isNotEmpty()) {
                                            entered = entered.dropLast(1)
                                            updateDots()
                                        }
                                    }
                                    entered.length < 12 -> {
                                        entered += key
                                        updateDots()
                                        if (entered.length == expectedPin.length) {
                                            submitPin()
                                        }
                                    }
                                }
                            }
                        }
                        val lp = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            setMargins(dp(4), dp(4), dp(4), dp(4))
                        }
                        row.addView(btn, lp)
                    }
                    card.addView(row, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ))
                }
            }

            val btnCancel = TextView(service).apply {
                text = L10n.s(R.string.cancel)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(primary)
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(1), primary)
                    cornerRadius = dp(22).toFloat()
                }
                setOnClickListener { dismiss(notifyCallback = true) }
            }
            card.addView(btnCancel, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
            ).apply { topMargin = dp(12) })

            val cardLp = LinearLayout.LayoutParams(dp(320), LinearLayout.LayoutParams.WRAP_CONTENT)
            backdrop.addView(card, cardLp)

            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }

            try {
                windowMgr.addView(backdrop, lp)
                rootView = backdrop
                isShowing = true
                resetTimer()
            } catch (_: Exception) {
                rootView = null
                isShowing = false
                onDismissCallback = null
            }
        }
    }

    fun dismiss(notifyCallback: Boolean = false) {
        handler.post { dismissInternal(notifyCallback) }
    }

    private fun dismissInternal(notifyCallback: Boolean) {
        handler.removeCallbacks(timeoutTask)
        val view = rootView
        val windowMgr = wm
        val cb = onDismissCallback
        rootView = null
        wm = null
        onDismissCallback = null
        isShowing = false
        if (view != null && windowMgr != null) {
            runCatching { windowMgr.removeViewImmediate(view) }
        }
        if (notifyCallback) cb?.invoke()
    }

    private fun resetTimer() {
        handler.removeCallbacks(timeoutTask)
        handler.postDelayed(timeoutTask, AUTO_DISMISS_MS)
    }
}
