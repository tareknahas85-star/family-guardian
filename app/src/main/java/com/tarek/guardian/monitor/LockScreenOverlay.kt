package com.tarek.guardian.monitor

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.ui.LockScreenActivity

/**
 * Renders Concept 3 ("Friendly Break Card") directly via
 * [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY] so it displays
 * reliably on every Android version and OEM skin — even over the keyguard or
 * when Background Activity Launches are blocked.
 */
object LockScreenOverlay {

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var rootView: View? = null
    private var controller: LockScreenViewController? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    val isPinSheetOpen: Boolean
        get() = controller?.isPinSheetOpen == true

    fun show(service: AccessibilityService) {
        handler.post {
            if (isShowing && rootView != null) {
                controller?.refresh()
                return@post
            }
            val windowMgr = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                ?: return@post
            dismissInternal()

            val themedCtx = ContextThemeWrapper(service, R.style.Theme_FamilyGuardian)
            val view = try {
                LayoutInflater.from(themedCtx).inflate(R.layout.activity_lock, null)
            } catch (_: Exception) {
                return@post
            }

            val ctrl = LockScreenViewController(
                ctx = themedCtx,
                root = view,
                onRequestCall = { number -> handleCall(service, number) },
                onRequestDialer = { handleDialer(service) },
                onUnlocked = { dismissInternal() },
                onShouldDismiss = { dismissInternal() }
            )

            view.isFocusableInTouchMode = true
            view.requestFocus()
            view.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    ctrl.closePinSheetIfOpen()
                    true
                } else {
                    false
                }
            }

            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED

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
                windowMgr.addView(view, lp)
                wm = windowMgr
                rootView = view
                controller = ctrl
                isShowing = true
                ctrl.start()
            } catch (_: Exception) {
                ctrl.stop()
                wm = null
                rootView = null
                controller = null
                isShowing = false
            }
        }
    }

    fun dismiss() {
        handler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        val ctrl = controller
        val view = rootView
        val windowMgr = wm
        controller = null
        rootView = null
        wm = null
        isShowing = false
        ctrl?.stop()
        if (view != null && windowMgr != null) {
            runCatching { windowMgr.removeViewImmediate(view) }
        }
    }

    private fun handleCall(service: AccessibilityService, number: String) {
        val granted = ContextCompat.checkSelfPermission(service, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            AppBlockService.grace(30_000L)
            dismissInternal()
            try {
                service.startActivity(
                    Intent(service, LockScreenActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(LockScreenActivity.EXTRA_CALL_NUMBER, number)
                )
            } catch (_: Exception) {
                Toast.makeText(service, L10n.s(R.string.lock_call_perm), Toast.LENGTH_LONG).show()
            }
            return
        }
        AppBlockService.grace(10_000L)
        dismissInternal()
        try {
            service.startActivity(
                Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            Toast.makeText(service, L10n.s(R.string.lock_call_perm), Toast.LENGTH_LONG).show()
        }
    }

    private fun handleDialer(service: AccessibilityService) {
        AppBlockService.grace(10_000L)
        dismissInternal()
        try {
            service.startActivity(
                Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}
