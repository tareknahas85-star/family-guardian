package com.tarek.guardian.ui

import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.tarek.guardian.BuildConfig
import com.tarek.guardian.Prefs
import com.tarek.guardian.R
import com.tarek.guardian.admin.GuardianDeviceAdminReceiver
import com.tarek.guardian.admin.PolicyManager
import com.tarek.guardian.calls.CallScreeningRole
import com.tarek.guardian.data.FirebaseRepo
import com.tarek.guardian.databinding.ActivityChildSetupBinding
import com.tarek.guardian.monitor.AppBlockService
import com.tarek.guardian.monitor.MonitorService
import com.tarek.guardian.vpn.FilterVpnService

class ChildSetupActivity : AppCompatActivity() {
    private lateinit var b: ActivityChildSetupBinding
    private lateinit var policyMgr: PolicyManager
    private lateinit var requestsPanel: ChildRequestsPanel

    private var setupUnlocked = false

    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (!Prefs.getPairCode(this).isNullOrBlank()) MonitorService.start(this)
        renderGrantStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.tarek.guardian.ThemeManager.applyActivityOverlay(this)
        super.onCreate(savedInstanceState)
        b = ActivityChildSetupBinding.inflate(layoutInflater)
        setContentView(b.root)
        policyMgr = PolicyManager(this)

        b.tvVersion.text = getString(R.string.child_version, BuildConfig.VERSION_NAME)

        val existingCode = Prefs.getPairCode(this)
        existingCode?.let { b.etPairCode.setText(it) }
        setupUnlocked = existingCode.isNullOrBlank() || !allCoreGranted()

        requestsPanel = ChildRequestsPanel(this, b)
        requestsPanel.start()
        if (intent?.getBooleanExtra(ChildRequestsPanel.EXTRA_ASK_TIME, false) == true) {
            requestsPanel.askForTime()
        }

        b.btnToggleSetup.setOnClickListener { toggleSetup() }
        b.btnOpenMissingSetup.setOnClickListener { unlockSetupWithPin() }

        b.btnScanQr.setOnClickListener {
            QrPairing.scanQr(this) { scanned ->
                b.etPairCode.setText(scanned)
                b.btnPair.performClick()
            }
        }

        b.btnPair.setOnClickListener {
            val code = b.etPairCode.text.toString().trim().uppercase()
            if (code.length < 4) {
                b.tvStatus.text = getString(R.string.pair_invalid_code)
                return@setOnClickListener
            }
            b.tvStatus.text = getString(R.string.pair_in_progress)
            b.btnPair.isEnabled = false
            FirebaseRepo.claimDeviceDetailed(code) { ok, err ->
                runOnUiThread {
                    b.btnPair.isEnabled = true
                    if (!ok) {
                        b.tvStatus.text = getString(
                            R.string.pair_failed_child, pairingErrorText(this, err)
                        )
                        return@runOnUiThread
                    }
                    Prefs.setPairCode(this, code)
                    FirebaseRepo.setChildInfo(code, "${Build.MANUFACTURER} ${Build.MODEL}")
                    MonitorService.start(this)
                    b.tvStatus.text = getString(R.string.pair_done, code)
                    requestsPanel.attach()
                    renderGrantStatus()
                }
            }
        }

        b.btnPermUsage.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        b.btnPermAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        b.btnPermOverlay.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        b.btnPermLocation.setOnClickListener { requestRuntimePerms() }
        b.btnPermAdmin.setOnClickListener { requestAdmin() }
        b.btnStartVpn.setOnClickListener { prepareVpn() }
        b.btnAutostart.setOnClickListener { openAutostartSettings() }

        b.btnPermCallScreening.setOnClickListener {
            if (!CallScreeningRole.request(this)) {
                Toast.makeText(
                    this,
                    CallScreeningRole.statusText(this),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        b.btnChildCheckUpdates.setOnClickListener {
            com.tarek.guardian.update.UpdateManager.checkAndPrompt(this, manual = true)
        }

        b.btnSos.setOnClickListener { confirmSos() }
    }

    override fun onDestroy() {
        requestsPanel.stop()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        com.tarek.guardian.update.UpdateManager.resumePendingInstall(this)
        requestsPanel.attach()
        b.tvCallScreeningStatus.text = getString(R.string.call_filtering_status, CallScreeningRole.statusText(this))
        b.tvProtectionStatus.text = protectionSummary()
        renderGrantStatus()
        policyMgr.applyBaselineOwnerPolicies()

        val code = Prefs.getPairCode(this)
        if (!code.isNullOrBlank()) b.tvStatus.text = getString(R.string.pair_current, code)
    }

    private fun toggleSetup() {
        if (setupUnlocked) {
            setupUnlocked = false
            applySetupVisibility()
        } else {
            unlockSetupWithPin()
        }
    }

    private fun unlockSetupWithPin() {
        val pin = Prefs.getChildPin(this)
        if (pin.length < 4) {
            setupUnlocked = true
            applySetupVisibility()
            return
        }
        val input = EditText(this).apply {
            hint = getString(R.string.enter_parent_pin)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.parent_pin_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (input.text.toString().trim() == pin) {
                    setupUnlocked = true
                    applySetupVisibility()
                } else {
                    Toast.makeText(this, getString(R.string.wrong_pin), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun applySetupVisibility() {
        val paired = !Prefs.getPairCode(this).isNullOrBlank()
        val showSetup = !paired || setupUnlocked
        b.groupChildSetup.visibility = if (showSetup) View.VISIBLE else View.GONE
        b.btnToggleSetup.visibility = if (paired) View.VISIBLE else View.GONE
        b.btnToggleSetup.text = getString(
            if (showSetup) R.string.child_done_setup else R.string.child_parent_setup
        )
    }

    private fun hasUsageAccess(): Boolean = try {
        val appOps = getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    private fun vpnGranted(): Boolean {
        val extVpn = FilterVpnService.allowExternalVpn && com.tarek.guardian.vpn.VpnState.otherVpnActive(this)
        return extVpn || VpnService.prepare(this) == null
    }

    private fun allCoreGranted(): Boolean =
        hasUsageAccess() && AppBlockService.isEnabled(this) && policyMgr.isAdminActive && vpnGranted()

    private fun renderGrantStatus() {
        val okColor = com.tarek.guardian.ThemeManager.secondaryColor(this)
        val errColor = getColor(R.color.error)

        val adminOk = policyMgr.isAdminActive
        b.tvAdminStatus.text = getString(if (adminOk) R.string.child_admin_ok else R.string.child_admin_bad)
        b.tvAdminStatus.setTextColor(if (adminOk) okColor else errColor)

        val extVpn = FilterVpnService.allowExternalVpn && com.tarek.guardian.vpn.VpnState.otherVpnActive(this)
        val vpnOk = extVpn || VpnService.prepare(this) == null
        b.tvVpnStatus.text = getString(if (extVpn) R.string.dash_vpn_external else if (vpnOk) R.string.child_vpn_ok else R.string.child_vpn_bad)
        b.tvVpnStatus.setTextColor(if (vpnOk) okColor else errColor)

        val accOk = AppBlockService.isEnabled(this)
        b.tvAccessibilityStatus.text = getString(if (accOk) R.string.child_acc_ok else R.string.child_acc_bad)
        b.tvAccessibilityStatus.setTextColor(if (accOk) okColor else errColor)

        val usageOk = hasUsageAccess()
        val overlayOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val runtimeOk = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val callsOk = CallScreeningRole.isHeld(this)

        b.btnPermUsage.text = mark(usageOk, getString(R.string.step_usage))
        b.btnPermAccessibility.text = mark(accOk, getString(R.string.step_accessibility))
        b.btnPermOverlay.text = mark(overlayOk, getString(R.string.step_overlay))
        b.btnPermLocation.text = mark(runtimeOk, getString(R.string.step_runtime))
        b.btnPermAdmin.text = mark(adminOk, getString(R.string.step_admin))
        b.btnStartVpn.text = mark(vpnOk, getString(R.string.step_vpn))
        b.btnPermCallScreening.text = mark(callsOk, getString(R.string.step_calls))

        applySetupVisibility()

        val paired = !Prefs.getPairCode(this).isNullOrBlank()
        renderWizard(paired, usageOk, accOk, overlayOk, adminOk, vpnOk, runtimeOk)

        val missing = buildList {
            if (!usageOk) add(getString(R.string.perm_short_usage))
            if (!accOk) add(getString(R.string.perm_short_acc))
            if (!adminOk) add(getString(R.string.perm_short_admin))
            if (!vpnOk) add(getString(R.string.perm_short_vpn))
        }
        if (paired && !setupUnlocked && missing.isNotEmpty()) {
            b.cardChildMissingPerm.visibility = View.VISIBLE
            b.tvMissingPermText.text = missing.joinToString(" · ")
        } else {
            b.cardChildMissingPerm.visibility = View.GONE
        }
    }

    private fun renderWizard(
        paired: Boolean,
        usageOk: Boolean,
        accOk: Boolean,
        overlayOk: Boolean,
        adminOk: Boolean,
        vpnOk: Boolean,
        runtimeOk: Boolean
    ) {
        val steps = listOf(
            Triple(usageOk, getString(R.string.wiz_step_usage), { b.btnPermUsage.performClick(); Unit }),
            Triple(accOk && overlayOk, getString(R.string.wiz_step_guard), {
                if (!accOk) b.btnPermAccessibility.performClick() else b.btnPermOverlay.performClick()
                Unit
            }),
            Triple(adminOk && vpnOk, getString(R.string.wiz_step_net_admin), {
                if (!adminOk) b.btnPermAdmin.performClick() else b.btnStartVpn.performClick()
                Unit
            }),
            Triple(runtimeOk, getString(R.string.wiz_step_location), { b.btnPermLocation.performClick(); Unit }),
            Triple(paired, getString(R.string.wiz_step_pair), { b.btnScanQr.performClick(); Unit })
        )
        val doneCount = steps.count { it.first }
        b.tvWizardTitle.text = getString(R.string.wizard_progress_title, doneCount, steps.size)
        b.tvWizardSteps.text = steps.mapIndexed { idx, (ok, label, _) ->
            val icon = if (ok) "✓" else "${idx + 1}."
            "$icon $label"
        }.joinToString("\n")
        val next = steps.firstOrNull { !it.first }
        if (next == null) {
            b.btnWizardNext.visibility = View.GONE
        } else {
            b.btnWizardNext.visibility = View.VISIBLE
            b.btnWizardNext.text = getString(R.string.wizard_next_step, next.second)
            b.btnWizardNext.setOnClickListener { next.third() }
        }
    }

    private fun mark(ok: Boolean, label: String): String =
        if (ok) "✓ $label" else "○ $label"

    private fun protectionSummary(): String = when {
        policyMgr.isDeviceOwner -> getString(R.string.protect_owner)
        policyMgr.isAdminActive -> getString(R.string.protect_admin)
        else -> getString(R.string.protect_none)
    }

    private fun confirmSos() {
        val code = Prefs.getPairCode(this)
        if (code.isNullOrBlank()) {
            Toast.makeText(this, getString(R.string.pair_first), Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.sos_confirm_title)
            .setMessage(R.string.sos_confirm_body)
            .setPositiveButton(R.string.send) { _, _ ->
                MonitorService.sendSos(this)
                Toast.makeText(this, getString(R.string.sos_sent), Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun requestRuntimePerms() {
        val perms = mutableListOf(
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.READ_CALL_LOG,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 101)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                102
            )
        }
    }

    private fun requestAdmin() {
        val admin = ComponentName(this, GuardianDeviceAdminReceiver::class.java)
        val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                getString(R.string.admin_explanation)
            )
        startActivity(i)
    }

    private fun prepareVpn() {
        val prep = VpnService.prepare(this)
        if (prep != null) vpnLauncher.launch(prep)
        else {
            if (!Prefs.getPairCode(this).isNullOrBlank()) MonitorService.start(this)
            renderGrantStatus()
        }
    }

    private fun openAutostartSettings() {
        val candidates = listOf(
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")
        )

        for (c in candidates) {
            try {
                startActivity(Intent().apply {
                    component = c
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                return
            } catch (_: Exception) {
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        } catch (_: Exception) {
            Toast.makeText(
                this,
                getString(R.string.autostart_fallback),
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
