package com.tarek.guardian.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.monitor.AppBlockService
import com.tarek.guardian.monitor.LockScreenViewController

/**
 * Fallback Activity hosting Concept 3 ("Friendly Break Card") via the shared
 * [LockScreenViewController]. Primary display uses
 * [com.tarek.guardian.monitor.LockScreenOverlay] so background-launch limits
 * never hide the lock screen on real devices; this Activity also handles the
 * runtime CALL_PHONE permission prompt when needed.
 */
class LockScreenActivity : AppCompatActivity() {

    private var controller: LockScreenViewController? = null
    private var pendingNumber: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        com.tarek.guardian.ThemeManager.applyActivityOverlay(this)
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.statusBarColor = Color.parseColor("#0D2038")
        window.navigationBarColor = Color.parseColor("#081220")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContentView(R.layout.activity_lock)

        val root = findViewById<android.view.View>(android.R.id.content)
        val ctrl = LockScreenViewController(
            ctx = this,
            root = root,
            onRequestCall = { number -> call(number) },
            onRequestDialer = { openDialer() },
            onUnlocked = { finish() },
            onShouldDismiss = { finish() }
        )
        controller = ctrl
        activeController = ctrl

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Close PIN sheet if open; otherwise keep the lock screen in front.
                ctrl.closePinSheetIfOpen()
            }
        })

        intent?.getStringExtra(EXTRA_CALL_NUMBER)?.takeIf { it.isNotBlank() }?.let { call(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_CALL_NUMBER)?.takeIf { it.isNotBlank() }?.let { call(it) }
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        controller?.start()
    }

    override fun onPause() {
        isVisible = false
        controller?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        isVisible = false
        controller?.stop()
        if (activeController === controller) activeController = null
        controller = null
        super.onDestroy()
    }

    private fun openDialer() {
        AppBlockService.grace(8000L)
        try {
            startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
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
        } catch (_: Exception) {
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
        const val EXTRA_CALL_NUMBER = "extra_call_number"
        private const val REQ_CALL = 7

        @Volatile
        var isVisible: Boolean = false
            private set

        @Volatile
        private var activeController: LockScreenViewController? = null

        val isPinSheetOpen: Boolean
            get() = activeController?.isPinSheetOpen == true
    }
}
