package com.tarek.guardian.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.ValueEventListener
import com.tarek.guardian.BuildConfig
import com.tarek.guardian.Prefs
import com.tarek.guardian.R
import com.tarek.guardian.alerts.AlertNotifier
import com.tarek.guardian.alerts.ParentAlertService
import com.tarek.guardian.alerts.RequestNotifier
import com.tarek.guardian.data.ActivityEvent
import com.tarek.guardian.data.Alert
import com.tarek.guardian.data.Command
import com.tarek.guardian.data.FirebaseRepo
import com.tarek.guardian.data.Policy
import com.tarek.guardian.databinding.ActivityMainBinding
import com.tarek.guardian.ui.tabs.ActivityTabFragment
import com.tarek.guardian.ui.tabs.DashboardFragment
import com.tarek.guardian.ui.tabs.SettingsTabFragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The parent app's single host activity, managing a 3-tab navigation shell
 * (Dashboard, Apps & Logs, Rules & Settings) and supporting multiple paired
 * children via a top chip switcher.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var code: String

    private var attachedAt = 0L
    private var listeningDate = ""
    private var policyLoaded = false
    private val alerts = ArrayList<Alert>()
    private val events = ArrayList<ActivityEvent>()

    private var childInfoL: ValueEventListener? = null
    private var appsL: ValueEventListener? = null
    private var policyL: ValueEventListener? = null
    private var usageL: ValueEventListener? = null
    private var locL: ValueEventListener? = null
    private var reqL: ValueEventListener? = null
    private var trackL: ValueEventListener? = null
    private var callsL: ValueEventListener? = null
    private var eventsL: ChildEventListener? = null
    private var alertsL: ChildEventListener? = null

    private val notifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshHeader() }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.tarek.guardian.ThemeManager.applyActivityOverlay(this)
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        com.tarek.guardian.update.UpdateManager.checkQuietlyForBanner(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }

        b.bottomNav.setOnItemSelectedListener { item ->
            show(
                when (item.itemId) {
                    R.id.tab_activity -> ActivityTabFragment()
                    R.id.tab_settings -> SettingsTabFragment()
                    else -> DashboardFragment()
                }
            )
            true
        }
        if (savedInstanceState == null) {
            b.bottomNav.selectedItemId = R.id.tab_dashboard
        }

        b.tvBell.setOnClickListener { openNotificationSettings() }
        b.tvQr.setOnClickListener { openPairingWindow() }

        val saved = Prefs.getPairCode(this)
        if (saved != null) startWithCode(saved) else chooseFamilySetup()
    }

    // ── Family / Multi-child setup ───────────────────────────────────────────

    private fun chooseFamilySetup() {
        b.tvHeaderSub.text = getString(R.string.code_creating)
        AlertDialog.Builder(this)
            .setTitle(R.string.family_setup_title)
            .setItems(arrayOf(getString(R.string.family_new), getString(R.string.family_join))) { _, which ->
                if (which == 0) createOwnedCode(initialSetup = true) else joinExistingFamily()
            }
            .setCancelable(false)
            .show()
    }

    /** Adds another child under this parent phone (new code or join another). */
    fun addChildFlow() {
        AlertDialog.Builder(this)
            .setTitle(R.string.add_child_title)
            .setItems(arrayOf(getString(R.string.add_child_new), getString(R.string.family_join))) { _, which ->
                if (which == 0) createOwnedCode(initialSetup = false) else joinExistingFamily(cancellable = true)
            }
            .show()
    }

    fun removeCurrentChild() {
        if (!::code.isInitialized) return
        val codes = Prefs.getPairCodes(this)
        if (codes.size <= 1) return
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_child_title)
            .setMessage(getString(R.string.remove_child_confirm, Prefs.getChildLabel(this, code) ?: code))
            .setPositiveButton(R.string.delete) { _, _ ->
                val next = Prefs.removePairCode(this, code)
                if (next != null) switchToChild(next)
                ParentAlertService.start(this)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun joinExistingFamily(cancellable: Boolean = false) {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.pair_code)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val btnScan = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.scan_qr_code)
        }
        box.addView(btnScan)
        box.addView(input)

        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.family_join)
            .setMessage(R.string.family_join_hint)
            .setView(box)
            .setCancelable(cancellable)
            .setPositiveButton(R.string.pair_device) { _, _ ->
                val c = QrPairing.parsePairCode(input.text.toString())
                if (c == null) {
                    if (!cancellable) chooseFamilySetup()
                    else Toast.makeText(this, getString(R.string.pair_invalid_code), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                performJoin(c, cancellable)
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                if (!cancellable) chooseFamilySetup()
            }
            .create()

        btnScan.setOnClickListener {
            QrPairing.scanQr(this) { scanned ->
                dlg.dismiss()
                performJoin(scanned, cancellable)
            }
        }
        dlg.show()
    }

    private fun performJoin(c: String, cancellable: Boolean) {
        FirebaseRepo.claimParentDetailed(c) { ok, err ->
            if (isFinishing) return@claimParentDetailed
            if (!ok) {
                AlertDialog.Builder(this)
                    .setTitle("✗")
                    .setMessage(getString(R.string.pair_failed_child, pairingErrorText(this, err)))
                    .setCancelable(cancellable)
                    .setPositiveButton(R.string.retry) { _, _ ->
                        if (!cancellable) chooseFamilySetup()
                    }
                    .show()
                return@claimParentDetailed
            }
            Prefs.addPairCode(this, c)
            switchToChild(c)
            Toast.makeText(this, getString(R.string.family_joined), Toast.LENGTH_LONG).show()
        }
    }

    private fun createOwnedCode(initialSetup: Boolean) {
        b.tvHeaderSub.text = getString(R.string.code_creating)
        FirebaseRepo.createCode { newCode, err ->
            if (isFinishing) return@createCode
            if (newCode == null) {
                AlertDialog.Builder(this)
                    .setTitle("✗")
                    .setMessage(getString(R.string.code_create_failed, pairingErrorText(this, err)))
                    .setCancelable(!initialSetup)
                    .setPositiveButton(R.string.retry) { _, _ -> createOwnedCode(initialSetup) }
                    .show()
                return@createCode
            }
            Prefs.addPairCode(this, newCode)
            if (::code.isInitialized) switchToChild(newCode) else startWithCode(newCode)
            QrPairing.showQrDialog(
                this,
                newCode,
                getString(R.string.qr_pair_title),
                getString(R.string.pair_window_open, newCode),
                prefix = "FG"
            ) {
                if (!isFinishing && !isDestroyed) {
                    AgePresets.showPickerDialog(this, this, isOnboarding = true)
                }
            }
        }
    }

    private fun startWithCode(c: String) {
        code = c
        Prefs.addPairCode(this, c)
        GuardianState.update { GuardianState.Snapshot(code = c) }
        refreshHeader()
        renderChildChips()
        ParentAlertService.start(this)
        attachListeners()
    }

    fun switchToChild(newCode: String) {
        val norm = newCode.trim().uppercase()
        if (norm.isBlank() || (::code.isInitialized && norm == code)) return
        detachListeners()
        alerts.clear()
        events.clear()
        policyLoaded = false
        listeningDate = ""
        code = norm
        Prefs.setPairCode(this, norm)
        GuardianState.update { GuardianState.Snapshot(code = norm) }
        refreshHeader()
        renderChildChips()
        ParentAlertService.start(this)
        attachListeners()
    }

    private fun renderChildChips() {
        val codes = Prefs.getPairCodes(this)
        val group = b.cgChildren
        group.removeAllViews()
        for (c in codes) {
            val chip = Chip(this).apply {
                text = Prefs.getChildLabel(this@MainActivity, c)?.takeIf { it.isNotBlank() } ?: c
                isCheckable = true
                isChecked = ::code.isInitialized && c == code
                setOnClickListener { switchToChild(c) }
            }
            group.addView(chip)
        }
        val addChip = Chip(this).apply {
            text = getString(R.string.chip_add_child)
            isCheckable = false
            setOnClickListener { addChildFlow() }
        }
        group.addView(addChip)
    }

    override fun onResume() {
        super.onResume()
        com.tarek.guardian.update.UpdateManager.resumePendingInstall(this)
        if (::code.isInitialized) {
            refreshHeader()
            renderChildChips()
            rollDayIfNeeded()
        }
    }

    override fun onDestroy() {
        detachListeners()
        super.onDestroy()
    }

    private fun rollDayIfNeeded() {
        if (listeningDate.isEmpty()) return
        val nowDay = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        if (nowDay == listeningDate) return
        usageL?.let { FirebaseRepo.detachUsageToday(code, listeningDate, it) }
        trackL?.let { FirebaseRepo.detachTrack(code, listeningDate, it) }
        listeningDate = nowDay
        GuardianState.update { it.copy(usage = emptyMap(), track = emptyList()) }
        usageL = FirebaseRepo.listenUsageToday(code, nowDay) { usage ->
            GuardianState.update { it.copy(usage = usage.filterKeys { k -> k != packageName }) }
        }
        trackL = FirebaseRepo.listenTrack(code, nowDay) { points ->
            GuardianState.update { it.copy(track = points) }
        }
    }

    private fun show(f: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.tabContent, f)
            .commit()
    }

    private fun refreshHeader() {
        if (!::code.isInitialized) return
        val notifOk = AlertNotifier.canPost(this)
        b.tvHeaderSub.text = buildString {
            append("v${BuildConfig.VERSION_NAME}")
            append("  ·  ")
            append(code)
            if (!notifOk) append("  ·  " + getString(R.string.header_alerts_off))
        }
    }

    // ── Data listeners ───────────────────────────────────────────────────────

    private fun detachListeners() {
        if (!::code.isInitialized || code.isBlank()) return
        childInfoL?.let { FirebaseRepo.detachChildInfo(code, it) }
        appsL?.let { FirebaseRepo.detachInstalledApps(code, it) }
        policyL?.let { FirebaseRepo.detachPolicy(code, it) }
        if (listeningDate.isNotEmpty()) {
            usageL?.let { FirebaseRepo.detachUsageToday(code, listeningDate, it) }
            trackL?.let { FirebaseRepo.detachTrack(code, listeningDate, it) }
        }
        locL?.let { FirebaseRepo.detachLocation(code, it) }
        reqL?.let { FirebaseRepo.detachRequests(code, it) }
        callsL?.let { FirebaseRepo.detachCalls(code, l = it) }
        eventsL?.let { FirebaseRepo.detachEvents(code, l = it) }
        alertsL?.let { FirebaseRepo.detachAlerts(code, it) }
        childInfoL = null; appsL = null; policyL = null; usageL = null
        locL = null; reqL = null; trackL = null; callsL = null
        eventsL = null; alertsL = null
    }

    private fun attachListeners() {
        detachListeners()
        attachedAt = System.currentTimeMillis()
        alerts.clear()
        events.clear()

        FirebaseRepo.claimDevice(code) { ok ->
            if (isDestroyed || isFinishing) return@claimDevice
            if (ok) FirebaseRepo.ensureOwner(code)
            if (!ok) {
                GuardianState.update { it.copy(error = getString(R.string.db_unreachable)) }
            }

            childInfoL = FirebaseRepo.listenChildInfo(code) { model, lastSeen, _, battery, charging, adminActive, vpnReady, accessibilityActive, externalVpn, appVersion ->
                if (model.isNotBlank() && Prefs.getChildLabel(this, code).isNullOrBlank()) {
                    Prefs.setChildLabel(this, code, model)
                    renderChildChips()
                }
                GuardianState.update {
                    it.copy(
                        model = model, lastSeen = lastSeen,
                        battery = battery, charging = charging,
                        adminActive = adminActive, vpnReady = vpnReady, externalVpn = externalVpn,
                        accessibilityActive = accessibilityActive, childAppVersion = appVersion, error = null
                    )
                }
            }

            appsL = FirebaseRepo.listenInstalledApps(code) { apps ->
                GuardianState.update { it.copy(installedApps = apps) }
            }

            policyL = FirebaseRepo.listenPolicy(code) { p ->
                policyLoaded = true
                if (p.childName.isNotBlank()) {
                    Prefs.setChildLabel(this, code, p.childName)
                    renderChildChips()
                }
                GuardianState.update { it.copy(policy = p) }
            }

            val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            listeningDate = today
            usageL = FirebaseRepo.listenUsageToday(code, today) { usage ->
                GuardianState.update { it.copy(usage = usage.filterKeys { k -> k != packageName }) }
            }

            locL = FirebaseRepo.listenLocation(code) { lat, lng, ts ->
                GuardianState.update { it.copy(lat = lat, lng = lng, locationTs = ts) }
            }

            reqL = FirebaseRepo.listenRequests(code) { list ->
                GuardianState.update { it.copy(requests = list) }
            }

            trackL = FirebaseRepo.listenTrack(code, today) { points ->
                GuardianState.update { it.copy(track = points) }
            }

            callsL = FirebaseRepo.listenCalls(code) { calls ->
                GuardianState.update { it.copy(calls = calls) }
            }

            eventsL = FirebaseRepo.listenEvents(code) { e ->
                events.removeAll { it.id == e.id }
                events.add(e)
                val recent = events.sortedByDescending { it.ts }.take(120)
                GuardianState.update { it.copy(events = recent) }
            }

            alertsL = FirebaseRepo.listenAlerts(code) { alert ->
                if (alert.ts >= attachedAt && !alert.seen) {
                    if (AlertNotifier.show(this, alert)) {
                        FirebaseRepo.markAlertSeen(code, alert.id)
                    }
                }
                alerts.removeAll { it.id == alert.id }
                alerts.add(alert)
                val sorted = alerts.sortedByDescending { it.ts }.take(20)
                GuardianState.update { it.copy(alerts = sorted) }
            }
        }
    }

    // ── Actions the tabs call into ───────────────────────────────────────────

    fun sendCommand(type: String, confirmation: String) {
        if (!::code.isInitialized) return
        FirebaseRepo.pushCommand(code, Command(type = type))
        Toast.makeText(this, confirmation, Toast.LENGTH_SHORT).show()
    }

    fun setDeviceLocked(locked: Boolean) {
        if (!::code.isInitialized) return
        savePolicy { it.locked = locked }
        val pinUnset = locked && GuardianState.snapshot.policy.parentPin.length < 4
        val msg = if (pinUnset) getString(R.string.lock_sent_set_pin_tip)
                  else getString(if (locked) R.string.lock_sent else R.string.unlock_sent)
        sendCommand(if (locked) "LOCK_NOW" else "UNLOCK", msg)
    }

    fun setInternetPaused(paused: Boolean) {
        if (!::code.isInitialized) return
        savePolicy {
            it.internetBlocked = paused
            it.internetTimerUntil = 0L
        }
        sendCommand(
            if (paused) "BLOCK_INTERNET" else "ALLOW_INTERNET",
            getString(if (paused) R.string.internet_paused else R.string.internet_resumed)
        )
    }

    fun setPausedToday(paused: Boolean) {
        if (!::code.isInitialized) return
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        savePolicy { it.pausedUntilDate = if (paused) today else "" }
        Toast.makeText(
            this,
            getString(if (paused) R.string.pause_today_on_toast else R.string.pause_today_off_toast),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun decideRequest(id: String, approve: Boolean) {
        if (!::code.isInitialized) return
        RequestNotifier.cancel(this, code, id)
        FirebaseRepo.decideRequest(code, id, approve) { ok ->
            runOnUiThread {
                Toast.makeText(
                    this,
                    getString(if (!ok) R.string.request_decide_failed else if (approve) R.string.request_approved_toast else R.string.request_denied_toast),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun grantInstantBonus(minutes: Int) {
        if (!::code.isInitialized) return
        FirebaseRepo.addBonusMinutes(code, minutes) { ok ->
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) getString(R.string.bonus_granted_toast, GuardianState.formatDuration(minutes))
                    else getString(R.string.request_decide_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun savePolicy(mutate: (Policy) -> Unit) {
        if (!::code.isInitialized) return
        if (policyLoaded) {
            val copy = GuardianState.snapshot.policy.copy()
            mutate(copy)
            GuardianState.update { it.copy(policy = copy) }
            FirebaseRepo.setPolicy(code, copy)
            if (copy.childName.isNotBlank()) {
                Prefs.setChildLabel(this, code, copy.childName)
                renderChildChips()
            }
        } else {
            FirebaseRepo.readPolicy(code) { remote ->
                val base = (remote ?: GuardianState.snapshot.policy).copy()
                mutate(base)
                policyLoaded = true
                GuardianState.update { it.copy(policy = base) }
                FirebaseRepo.setPolicy(code, base)
            }
        }
    }

    fun openInternetTimer(minutes: Int) {
        savePolicy {
            it.internetBlocked = true
            it.internetTimerUntil = System.currentTimeMillis() + minutes * 60_000L
        }
        Toast.makeText(
            this,
            getString(R.string.internet_open_for, GuardianState.formatDuration(minutes)),
            Toast.LENGTH_LONG
        ).show()
    }

    fun openPairingWindow() {
        if (!::code.isInitialized) return
        Toast.makeText(this, getString(R.string.pair_opening), Toast.LENGTH_SHORT).show()
        FirebaseRepo.openPairing(code) { ok, err ->
            if (isFinishing) return@openPairing
            if (ok) {
                QrPairing.showQrDialog(
                    this,
                    code,
                    getString(R.string.qr_pair_title),
                    getString(R.string.pair_window_open, code),
                    prefix = "FG"
                )
            } else {
                AlertDialog.Builder(this)
                    .setTitle("✗")
                    .setMessage(getString(R.string.pair_window_failed, pairingErrorText(this, err)))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    fun inviteSecondParent() {
        if (!::code.isInitialized) return
        Toast.makeText(this, getString(R.string.pair_opening), Toast.LENGTH_SHORT).show()
        FirebaseRepo.openParentPairing(code) { ok, err ->
            if (isFinishing) return@openParentPairing
            if (ok) {
                QrPairing.showQrDialog(
                    this,
                    code,
                    getString(R.string.second_parent_title),
                    getString(R.string.second_parent_hint, code),
                    prefix = "FG-PARENT"
                )
            } else {
                AlertDialog.Builder(this)
                    .setTitle("✗")
                    .setMessage(getString(R.string.pair_window_failed, pairingErrorText(this, err)))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    fun openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !AlertNotifier.canPost(this)
        ) {
            notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        try {
            startActivity(
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.open_notif_settings_hint),
                Toast.LENGTH_LONG).show()
        }
    }

    fun openAbout() = startActivity(Intent(this, AboutActivity::class.java))

    fun requestNoDoze() {
        try {
            val pm = getSystemService(android.os.PowerManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                pm?.isIgnoringBatteryOptimizations(packageName) == false
            ) {
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$packageName")
                    )
                )
            } else {
                Toast.makeText(this, getString(R.string.battery_already_ok), Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.open_battery_hint), Toast.LENGTH_LONG).show()
            }
        }
    }

    fun isBatteryUnrestricted(): Boolean = try {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            getSystemService(android.os.PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(packageName) == true
    } catch (_: Exception) { true }
}
