package com.tarek.guardian.ui.tabs

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.ContactsContract
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.tarek.guardian.BuildConfig
import com.tarek.guardian.L10n
import com.tarek.guardian.LocaleManager
import com.tarek.guardian.Prefs
import com.tarek.guardian.R
import com.tarek.guardian.ThemeManager
import com.tarek.guardian.alerts.AlertNotifier
import com.tarek.guardian.calls.NumberUtils
import com.tarek.guardian.data.CallMode
import com.tarek.guardian.data.GeoZone
import com.tarek.guardian.data.LockCalls
import com.tarek.guardian.data.Policy
import com.tarek.guardian.data.RewardTask
import com.tarek.guardian.data.ScheduleRule
import com.tarek.guardian.databinding.FragmentSettingsTabBinding
import com.tarek.guardian.monitor.ScheduleEvaluator
import com.tarek.guardian.ui.AgePresets
import com.tarek.guardian.ui.GuardianState
import com.tarek.guardian.update.UpdateManager
import java.util.Calendar

/**
 * Tab 3 — Clean 6-card Settings Hub. Each card summarizes current rules and
 * opens a focused BottomSheetDialog editor (Schedules & Limits, Call Filtering
 * with Contact Picker & Chips, Safe Zones from child or parent location,
 * Safe Browsing & Blocked Domains, Rewards, and Family/PIN/Language).
 */
class SettingsTabFragment : TabBase() {

    private var _b: FragmentSettingsTabBinding? = null
    private val b get() = _b!!

    private var activeSheetRefresh: (() -> Unit)? = null
    private var pendingContactTarget = 0
    private var pendingZoneName = ""
    private var pendingZoneRadius = 200

    private val contactPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = res.data?.data ?: return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        val number = try {
            ctx.contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) { null }?.trim()
        if (!number.isNullOrBlank()) {
            addNumberToList(pendingContactTarget, number)
        }
    }

    private val locPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) locateAndAddZone(pendingZoneName, pendingZoneRadius)
    }

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentSettingsTabBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.cardSetSchedule.setOnClickListener { openScheduleSheet() }
        b.cardSetCalls.setOnClickListener { openCallsSheet() }
        b.cardSetZones.setOnClickListener { openZonesSheet() }
        b.cardSetWeb.setOnClickListener { openWebAndControlsSheet() }
        b.cardSetRewards.setOnClickListener { openRewardsSheet() }
        b.cardSetFamily.setOnClickListener { openFamilySheet() }
        b.cardSetAppearance.setOnClickListener { openAppearanceAndUpdatesSheet() }
    }

    override fun render(s: GuardianState.Snapshot) {
        val p = s.policy
        b.tvSumSchedule.text = buildString {
            append(if (p.dailyLimitMinutes > 0) L10n.s(R.string.limit_x, fmt(p.dailyLimitMinutes))
                   else L10n.s(R.string.no_daily_limit))
            append("  ·  ")
            append(if (p.schedules.isEmpty()) L10n.s(R.string.no_time_rules)
                   else L10n.s(R.string.rules_count, p.schedules.size))
        }

        b.tvSumCalls.text = CallMode.label(CallMode.of(p)) +
            if (p.priorityNumbers.isNotEmpty()) "  ·  " + L10n.p(R.plurals.priority_count, p.priorityNumbers.size) else ""

        b.tvSumZones.text = if (p.zones.isEmpty()) L10n.s(R.string.no_zones_yet)
            else p.zones.joinToString(", ") { it.name }

        b.tvSumWeb.text = buildString {
            append(L10n.s(if (p.filterWeb) R.string.safe_browsing_on else R.string.safe_browsing_off))
            if (p.blockedDomains.isNotEmpty()) {
                append("  ·  " + L10n.s(R.string.domains_count, p.blockedDomains.size))
            }
        }

        b.tvSumRewards.text = if (p.tasks.isEmpty()) L10n.s(R.string.no_tasks_parent)
            else L10n.s(R.string.tasks_count, p.tasks.size)

        val childLabel = p.childName.ifBlank { s.model.ifBlank { s.code } }
        val langLabel = when (LocaleManager.current(context)) {
            LocaleManager.AR -> L10n.s(R.string.lang_ar)
            LocaleManager.EN -> L10n.s(R.string.lang_en)
            else -> L10n.s(R.string.lang_system)
        }
        b.tvSumFamily.text = "$childLabel  ·  $langLabel"

        val palLabel = when (ThemeManager.getPalette(requireContext())) {
            ThemeManager.PALETTE_NAVY -> L10n.s(R.string.pal_navy)
            ThemeManager.PALETTE_VIOLET -> L10n.s(R.string.pal_violet)
            ThemeManager.PALETTE_FOREST -> L10n.s(R.string.pal_forest)
            else -> L10n.s(R.string.pal_royal)
        }
        val updSuffix = if (s.availableUpdate != null) "  ·  ⬆ v${s.availableUpdate.versionName}" else ""
        b.tvSumAppearance.text = "$palLabel  ·  v${BuildConfig.VERSION_NAME}$updSuffix"

        activeSheetRefresh?.invoke()
    }

    // ── Sheet 1: Daily Limit & Custom Schedules ──────────────────────────────

    private fun openScheduleSheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.set_card_schedule))

        val tvLimit = labelView(ctx, "")
        val slider = Slider(ctx).apply {
            valueFrom = 0f; valueTo = 480f; stepSize = 15f
            addOnChangeListener { _, v, _ ->
                tvLimit.text = L10n.s(R.string.daily_limit) + ": " +
                    if (v.toInt() <= 0) L10n.s(R.string.off) else fmt(v.toInt())
            }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(s: Slider) {}
                override fun onStopTrackingTouch(s: Slider) {
                    host?.savePolicy { it.dailyLimitMinutes = s.value.toInt() }
                }
            })
        }
        val swLockLimit = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.lock_at_limit)
            setOnCheckedChangeListener { _, checked ->
                if (tag != "bind") host?.savePolicy { it.lockWhenLimitReached = checked }
            }
        }

        val rulesHeader = sectionLabel(ctx, L10n.s(R.string.time_rules))
        val rulesHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val btnBed = styledBtn(ctx, L10n.s(R.string.add_bedtime), outline = true) {
            addOrReplaceRule(ScheduleEvaluator.bedtime())
        }
        val btnStudy = styledBtn(ctx, L10n.s(R.string.add_study), outline = true) {
            addOrReplaceRule(ScheduleEvaluator.studyTime())
        }
        btnRow.addView(btnBed, weightLp(endMargin = 8))
        btnRow.addView(btnStudy, weightLp())

        val btnCustom = styledBtn(ctx, L10n.s(R.string.add_custom_rule), outline = false) {
            showCustomRuleDialog()
        }

        val btnPresets = styledBtn(ctx, L10n.s(R.string.preset_age_open_btn), outline = true) {
            AgePresets.showPickerDialog(ctx, host, isOnboarding = false)
        }
        body.addView(btnPresets)
        body.addView(tvLimit, topMarginLp(10))
        body.addView(slider)
        body.addView(swLockLimit)
        body.addView(rulesHeader)
        body.addView(rulesHost)
        body.addView(btnRow, topMarginLp(10))
        body.addView(btnCustom, topMarginLp(8))

        val refresh = {
            val p = GuardianState.snapshot.policy
            val lim = p.dailyLimitMinutes.coerceIn(0, 480)
            slider.value = lim.toFloat()
            tvLimit.text = L10n.s(R.string.daily_limit) + ": " +
                if (lim <= 0) L10n.s(R.string.off) else fmt(lim)
            swLockLimit.tag = "bind"
            swLockLimit.isChecked = p.lockWhenLimitReached
            swLockLimit.tag = null

            rulesHost.removeAllViews()
            if (p.schedules.isEmpty()) {
                rulesHost.addView(captionView(ctx, L10n.s(R.string.no_rules_yet)))
            } else {
                val inflater = LayoutInflater.from(ctx)
                for (r in p.schedules) {
                    val row = inflater.inflate(R.layout.item_action_row, rulesHost, false)
                    val window = "${ScheduleEvaluator.formatMinute(r.startMinute)}–${ScheduleEvaluator.formatMinute(r.endMinute)}"
                    val effects = listOfNotNull(
                        if (r.lockDevice) L10n.s(R.string.rule_locks_phone) else null,
                        if (r.blockInternet) L10n.s(R.string.rule_no_internet) else null
                    ).joinToString(" · ").ifBlank { L10n.s(R.string.rule_apps_only) }
                    row.findViewById<TextView>(R.id.tvRowTitle).text = ScheduleEvaluator.ruleName(r)
                    row.findViewById<TextView>(R.id.tvRowDetail).text = "$window  ·  $effects"
                    row.findViewById<TextView>(R.id.btnRowA).apply {
                        visibility = View.VISIBLE
                        text = L10n.s(if (r.enabled) R.string.rule_enabled else R.string.rule_paused)
                        setOnClickListener {
                            host?.savePolicy { pol ->
                                pol.schedules = pol.schedules.map {
                                    if (it.id == r.id) it.copy(enabled = !it.enabled) else it
                                }
                            }
                        }
                    }
                    row.findViewById<TextView>(R.id.btnRowB).apply {
                        visibility = View.VISIBLE
                        text = L10n.s(R.string.delete)
                        setOnClickListener {
                            host?.savePolicy { pol -> pol.schedules = pol.schedules.filter { it.id != r.id } }
                        }
                    }
                    rulesHost.addView(row)
                }
            }
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    private fun addOrReplaceRule(rule: ScheduleRule) {
        host?.savePolicy { p -> p.schedules = p.schedules.filter { it.id != rule.id } + rule }
    }

    private fun showCustomRuleDialog() {
        val ctx = context ?: return
        val pad = dp(ctx, 16)
        var startMin = 21 * 60
        var endMin = 7 * 60

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val etName = EditText(ctx).apply { hint = L10n.s(R.string.rule_name_hint) }
        val btnStart = Button(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        val btnEnd = Button(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        fun updateTimeBtns() {
            btnStart.text = L10n.s(R.string.rule_from_time, ScheduleEvaluator.formatMinute(startMin))
            btnEnd.text = L10n.s(R.string.rule_to_time, ScheduleEvaluator.formatMinute(endMin))
        }
        updateTimeBtns()
        btnStart.setOnClickListener {
            TimePickerDialog(ctx, { _, h, m -> startMin = h * 60 + m; updateTimeBtns() }, startMin / 60, startMin % 60, true).show()
        }
        btnEnd.setOnClickListener {
            TimePickerDialog(ctx, { _, h, m -> endMin = h * 60 + m; updateTimeBtns() }, endMin / 60, endMin % 60, true).show()
        }

        val dayPairs = listOf(
            Calendar.SUNDAY to R.string.day_sun,
            Calendar.MONDAY to R.string.day_mon,
            Calendar.TUESDAY to R.string.day_tue,
            Calendar.WEDNESDAY to R.string.day_wed,
            Calendar.THURSDAY to R.string.day_thu,
            Calendar.FRIDAY to R.string.day_fri,
            Calendar.SATURDAY to R.string.day_sat
        )
        val dayGroup = ChipGroup(ctx)
        val dayChips = dayPairs.map { (calDay, strRes) ->
            Chip(ctx).apply {
                text = L10n.s(strRes)
                isCheckable = true
                isChecked = true
                tag = calDay
            }.also { dayGroup.addView(it) }
        }

        val swLock = MaterialSwitch(ctx).apply { text = L10n.s(R.string.rule_locks_phone); isChecked = true }
        val swNet = MaterialSwitch(ctx).apply { text = L10n.s(R.string.rule_no_internet); isChecked = true }

        box.addView(etName)
        box.addView(btnStart, topMarginLp(8))
        box.addView(btnEnd, topMarginLp(6))
        box.addView(dayGroup, topMarginLp(8))
        box.addView(swLock)
        box.addView(swNet)

        AlertDialog.Builder(ctx)
            .setTitle(R.string.add_custom_rule)
            .setView(ScrollView(ctx).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val name = etName.text.toString().trim().ifBlank { L10n.s(R.string.custom_rule_default) }
                var mask = 0
                dayChips.forEach { if (it.isChecked) mask = mask or (1 shl (it.tag as Int)) }
                if (mask == 0) mask = ScheduleRule.EVERY_DAY
                addOrReplaceRule(
                    ScheduleRule(
                        id = "r${System.currentTimeMillis()}",
                        name = name,
                        enabled = true,
                        daysMask = mask,
                        startMinute = startMin,
                        endMinute = endMin,
                        blockInternet = swNet.isChecked,
                        lockDevice = swLock.isChecked
                    )
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ── Sheet 2: Call Filtering & Contact Picker Chips ───────────────────────

    private fun openCallsSheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.call_filtering))

        val rgMode = RadioGroup(ctx).apply { orientation = RadioGroup.VERTICAL }
        val rbOff = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.call_off) }
        val rbUnk = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.call_block_unknown) }
        val rbWhi = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.call_whitelist) }
        rgMode.addView(rbOff); rgMode.addView(rbUnk); rgMode.addView(rbWhi)
        rgMode.setOnCheckedChangeListener { rg, id ->
            if (rg.tag == "bind") return@setOnCheckedChangeListener
            val mode = when (id) {
                rbUnk.id -> CallMode.BLOCK_UNKNOWN
                rbWhi.id -> CallMode.WHITELIST_ONLY
                else -> CallMode.OFF
            }
            host?.savePolicy { it.callMode = mode }
        }

        val swOutgoing = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.call_outgoing_too)
            setOnCheckedChangeListener { _, on ->
                if (tag != "bind") host?.savePolicy { it.restrictOutgoing = on }
            }
        }

        val lblLockCalls = sectionLabel(ctx, L10n.s(R.string.lock_calls))
        val rgLock = RadioGroup(ctx).apply { orientation = RadioGroup.VERTICAL }
        val rbLOff = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.lock_calls_off) }
        val rbLTr = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.lock_calls_trusted) }
        val rbLAll = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.lock_calls_all) }
        rgLock.addView(rbLOff); rgLock.addView(rbLTr); rgLock.addView(rbLAll)
        rgLock.setOnCheckedChangeListener { rg, id ->
            if (rg.tag == "bind") return@setOnCheckedChangeListener
            val m = when (id) {
                rbLOff.id -> LockCalls.OFF
                rbLAll.id -> LockCalls.ALL
                else -> LockCalls.TRUSTED
            }
            host?.savePolicy { it.lockCalls = m }
        }

        val cgPriority = ChipGroup(ctx)
        val cgAllowed = ChipGroup(ctx)
        val cgBlocked = ChipGroup(ctx)

        body.addView(rgMode)
        body.addView(swOutgoing)
        body.addView(lblLockCalls)
        body.addView(rgLock)
        body.addView(numberSection(ctx, L10n.s(R.string.always_ring), cgPriority, TARGET_PRIORITY))
        body.addView(numberSection(ctx, L10n.s(R.string.also_allowed), cgAllowed, TARGET_ALLOWED))
        body.addView(numberSection(ctx, L10n.s(R.string.always_blocked), cgBlocked, TARGET_BLOCKED))
        body.addView(captionView(ctx, L10n.s(R.string.emergency_never_blocked)))

        val refresh = {
            val p = GuardianState.snapshot.policy
            rgMode.tag = "bind"
            when (CallMode.of(p)) {
                CallMode.BLOCK_UNKNOWN -> rbUnk.isChecked = true
                CallMode.WHITELIST_ONLY -> rbWhi.isChecked = true
                else -> rbOff.isChecked = true
            }
            rgMode.tag = null

            swOutgoing.tag = "bind"
            swOutgoing.isChecked = p.restrictOutgoing
            swOutgoing.tag = null

            rgLock.tag = "bind"
            when (p.lockCalls) {
                LockCalls.OFF -> rbLOff.isChecked = true
                LockCalls.ALL -> rbLAll.isChecked = true
                else -> rbLTr.isChecked = true
            }
            rgLock.tag = null

            renderNumberChips(ctx, cgPriority, p.priorityNumbers, TARGET_PRIORITY)
            renderNumberChips(ctx, cgAllowed, p.allowedNumbers, TARGET_ALLOWED)
            renderNumberChips(ctx, cgBlocked, p.blockedNumbers, TARGET_BLOCKED)
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    private fun numberSection(ctx: Context, title: String, group: ChipGroup, target: Int): LinearLayout {
        val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(sectionLabel(ctx, title))
        wrap.addView(group)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val btnPick = styledBtn(ctx, L10n.s(R.string.pick_from_contacts), outline = true) {
            pendingContactTarget = target
            try {
                contactPicker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
            } catch (_: Exception) {
                promptAddNumber(target)
            }
        }
        val btnManual = styledBtn(ctx, L10n.s(R.string.add_number_manual), outline = true) {
            promptAddNumber(target)
        }
        row.addView(btnPick, weightLp(endMargin = 8))
        row.addView(btnManual, weightLp())
        wrap.addView(row, topMarginLp(6))
        return wrap
    }

    private fun renderNumberChips(ctx: Context, group: ChipGroup, nums: List<String>, target: Int) {
        group.removeAllViews()
        if (nums.isEmpty()) {
            group.addView(captionView(ctx, L10n.s(R.string.none_added)))
            return
        }
        for (n in nums) {
            val chip = Chip(ctx).apply {
                text = n
                isCloseIconVisible = true
                setOnCloseIconClickListener { removeNumberFromList(target, n) }
            }
            group.addView(chip)
        }
    }

    private fun promptAddNumber(target: Int) {
        val ctx = context ?: return
        val input = EditText(ctx).apply {
            hint = L10n.s(R.string.phone_number_hint)
            inputType = InputType.TYPE_CLASS_PHONE
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.add_number_manual)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotBlank()) addNumberToList(target, raw)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun addNumberToList(target: Int, number: String) {
        host?.savePolicy { p ->
            when (target) {
                TARGET_PRIORITY -> if (!NumberUtils.matchesAny(number, p.priorityNumbers)) p.priorityNumbers = p.priorityNumbers + number
                TARGET_ALLOWED -> if (!NumberUtils.matchesAny(number, p.allowedNumbers)) p.allowedNumbers = p.allowedNumbers + number
                else -> if (!NumberUtils.matchesAny(number, p.blockedNumbers)) p.blockedNumbers = p.blockedNumbers + number
            }
        }
        val digits = NumberUtils.digitsOnly(number).length
        if (digits in 1..8 && target != TARGET_BLOCKED) {
            Toast.makeText(context, L10n.s(R.string.saved_check_short, number), Toast.LENGTH_LONG).show()
        }
    }

    private fun removeNumberFromList(target: Int, number: String) {
        host?.savePolicy { p ->
            when (target) {
                TARGET_PRIORITY -> p.priorityNumbers = p.priorityNumbers.filterNot { it == number }
                TARGET_ALLOWED -> p.allowedNumbers = p.allowedNumbers.filterNot { it == number }
                else -> p.blockedNumbers = p.blockedNumbers.filterNot { it == number }
            }
        }
    }

    // ── Sheet 3: Safe Zones (Child or Parent Location + Individual Delete) ───

    private fun openZonesSheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.safe_zones))

        val zonesHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val etName = EditText(ctx).apply { hint = L10n.s(R.string.name) }

        var selectedRadius = 200
        val rgRadius = ChipGroup(ctx).apply { isSingleSelection = true; isSelectionRequired = true }
        for (r in listOf(100, 200, 500)) {
            val c = Chip(ctx).apply {
                text = "${r}${L10n.s(R.string.unit_m)}"
                isCheckable = true
                isChecked = r == 200
                setOnClickListener { selectedRadius = r }
            }
            rgRadius.addView(c)
        }

        val btnChildLoc = styledBtn(ctx, L10n.s(R.string.add_zone_child), outline = false) {
            val s = GuardianState.snapshot
            if (!s.hasLocation) {
                Toast.makeText(ctx, L10n.s(R.string.no_position_yet), Toast.LENGTH_SHORT).show()
                return@styledBtn
            }
            val name = etName.text.toString().trim().ifBlank {
                L10n.s(R.string.zone_default_name, s.policy.zones.size + 1)
            }
            saveNewZone(name, s.lat, s.lng, selectedRadius)
            etName.setText("")
        }

        val btnParentLoc = styledBtn(ctx, L10n.s(R.string.add_zone_here), outline = true) {
            val name = etName.text.toString().trim().ifBlank {
                L10n.s(R.string.zone_default_name, GuardianState.snapshot.policy.zones.size + 1)
            }
            etName.setText("")
            locateAndAddZone(name, selectedRadius)
        }

        body.addView(zonesHost)
        body.addView(sectionLabel(ctx, L10n.s(R.string.add_zone_new)))
        body.addView(etName)
        body.addView(rgRadius, topMarginLp(6))
        body.addView(btnChildLoc, topMarginLp(10))
        body.addView(btnParentLoc, topMarginLp(8))

        val refresh = {
            val zones = GuardianState.snapshot.policy.zones
            zonesHost.removeAllViews()
            if (zones.isEmpty()) {
                zonesHost.addView(captionView(ctx, L10n.s(R.string.no_zones_yet)))
            } else {
                val inflater = LayoutInflater.from(ctx)
                for (z in zones) {
                    val row = inflater.inflate(R.layout.item_action_row, zonesHost, false)
                    row.findViewById<TextView>(R.id.tvRowTitle).text = z.name
                    row.findViewById<TextView>(R.id.tvRowDetail).text = L10n.s(R.string.zone_row, z.name, z.radiusM)
                    row.findViewById<TextView>(R.id.btnRowB).apply {
                        visibility = View.VISIBLE
                        text = L10n.s(R.string.delete)
                        setOnClickListener {
                            host?.savePolicy { p -> p.zones = p.zones.filter { it.id != z.id } }
                        }
                    }
                    zonesHost.addView(row)
                }
            }
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    private fun locateAndAddZone(name: String, radius: Int) {
        val ctx = context ?: return
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingZoneName = name
            pendingZoneRadius = radius
            locPermission.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        Toast.makeText(ctx, L10n.s(R.string.locating), Toast.LENGTH_SHORT).show()
        try {
            LocationServices.getFusedLocationProviderClient(ctx)
                .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
                .addOnSuccessListener { loc ->
                    if (loc == null) {
                        Toast.makeText(ctx, L10n.s(R.string.no_position), Toast.LENGTH_LONG).show()
                        return@addOnSuccessListener
                    }
                    saveNewZone(name, loc.latitude, loc.longitude, radius)
                }
        } catch (_: SecurityException) {}
    }

    private fun saveNewZone(name: String, lat: Double, lng: Double, radius: Int) {
        host?.savePolicy { p ->
            p.zones = p.zones + GeoZone(
                id = "z${System.currentTimeMillis()}",
                name = name, lat = lat, lng = lng,
                radiusM = radius, notifyOnExit = true, notifyOnEnter = true
            )
        }
        Toast.makeText(context, L10n.s(R.string.saved), Toast.LENGTH_SHORT).show()
    }

    // ── Sheet 4: Safe Browsing, Blocked Domains, & Device Controls ───────────

    private fun openWebAndControlsSheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.set_card_web))

        val swSafe = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.safe_browsing)
            setOnCheckedChangeListener { _, on -> if (tag != "bind") host?.savePolicy { it.filterWeb = on } }
        }
        val tvSafeHint = captionView(ctx, L10n.s(R.string.safe_browsing_hint))

        val lblDomains = sectionLabel(ctx, L10n.s(R.string.blocked_domains_title))
        val cgDomains = ChipGroup(ctx)
        val btnAddDomain = styledBtn(ctx, L10n.s(R.string.add_blocked_domain), outline = true) {
            val input = EditText(ctx).apply { hint = "tiktok.com"; inputType = InputType.TYPE_TEXT_VARIATION_URI }
            AlertDialog.Builder(ctx)
                .setTitle(R.string.add_blocked_domain)
                .setView(input)
                .setPositiveButton(R.string.save) { _, _ ->
                    val d = input.text.toString().trim().lowercase()
                        .removePrefix("https://").removePrefix("http://").substringBefore("/")
                    if (d.isNotBlank()) {
                        host?.savePolicy { p ->
                            if (d !in p.blockedDomains) p.blockedDomains = p.blockedDomains + d
                        }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        val swExtVpn = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.allow_external_vpn)
            setOnCheckedChangeListener { _, on -> if (tag != "bind") host?.savePolicy { it.allowExternalVpn = on } }
        }
        val swCam = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.disable_camera)
            setOnCheckedChangeListener { _, on -> if (tag != "bind") host?.savePolicy { it.cameraDisabled = on } }
        }
        val swPowerLocked = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.block_power_when_locked)
            setOnCheckedChangeListener { _, on ->
                if (tag == "bind") return@setOnCheckedChangeListener
                host?.savePolicy { it.blockPowerWhenLocked = on }
                if (on && GuardianState.snapshot.policy.parentPin.length < 4) {
                    promptParentPinSetup(ctx)
                }
            }
        }
        val swPowerAlways = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.block_power_always)
            setOnCheckedChangeListener { _, on ->
                if (tag == "bind") return@setOnCheckedChangeListener
                host?.savePolicy { it.blockPowerAlways = on }
                if (on && GuardianState.snapshot.policy.parentPin.length < 4) {
                    promptParentPinSetup(ctx)
                }
            }
        }
        val swSos = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.sos_on_child)
            setOnCheckedChangeListener { _, on -> if (tag != "bind") host?.savePolicy { it.sosEnabled = on } }
        }
        val swWeekly = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.weekly_report)
            setOnCheckedChangeListener { _, on -> if (tag != "bind") host?.savePolicy { it.weeklyReport = on } }
        }
        val swFeed = MaterialSwitch(ctx).apply {
            text = L10n.s(R.string.record_feed)
            setOnCheckedChangeListener { _, on -> if (tag != "bind") host?.savePolicy { it.activityFeedEnabled = on } }
        }

        body.addView(swSafe)
        body.addView(tvSafeHint)
        body.addView(lblDomains)
        body.addView(cgDomains)
        body.addView(btnAddDomain, topMarginLp(6))
        body.addView(swExtVpn, topMarginLp(10))
        body.addView(swCam)
        body.addView(swPowerLocked)
        body.addView(swPowerAlways)
        body.addView(swSos)
        body.addView(swWeekly)
        body.addView(swFeed)

        val refresh = {
            val p = GuardianState.snapshot.policy
            fun setSw(sw: MaterialSwitch, v: Boolean) { sw.tag = "bind"; sw.isChecked = v; sw.tag = null }
            setSw(swSafe, p.filterWeb)
            setSw(swExtVpn, p.allowExternalVpn)
            setSw(swCam, p.cameraDisabled)
            setSw(swPowerLocked, p.blockPowerWhenLocked)
            setSw(swPowerAlways, p.blockPowerAlways)
            setSw(swSos, p.sosEnabled)
            setSw(swWeekly, p.weeklyReport)
            setSw(swFeed, p.activityFeedEnabled)

            cgDomains.removeAllViews()
            if (p.blockedDomains.isEmpty()) {
                cgDomains.addView(captionView(ctx, L10n.s(R.string.none_added)))
            } else {
                for (d in p.blockedDomains) {
                    cgDomains.addView(Chip(ctx).apply {
                        text = d
                        isCloseIconVisible = true
                        setOnCloseIconClickListener {
                            host?.savePolicy { pol -> pol.blockedDomains = pol.blockedDomains.filterNot { it == d } }
                        }
                    })
                }
            }
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    private fun promptParentPinSetup(ctx: Context) {
        val pad = dp(ctx, 16)
        val input = EditText(ctx).apply {
            hint = L10n.s(R.string.parent_pin_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.set_pin_for_power_title)
            .setMessage(R.string.set_pin_for_power_body)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val pin = input.text.toString().trim()
                if (pin.length < 4) {
                    Toast.makeText(ctx, L10n.s(R.string.pin_too_short), Toast.LENGTH_SHORT).show()
                } else {
                    host?.savePolicy { it.parentPin = pin }
                    Toast.makeText(ctx, L10n.s(R.string.saved), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    // ── Sheet 5: Rewards ─────────────────────────────────────────────────────

    private fun openRewardsSheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.rewards_title))

        val presets = ChipGroup(ctx)
        listOf(
            L10n.s(R.string.preset_task_homework) to 30,
            L10n.s(R.string.preset_task_room) to 15,
            L10n.s(R.string.preset_task_reading) to 20
        ).forEach { (title, mins) ->
            presets.addView(Chip(ctx).apply {
                text = "+$title (${fmt(mins)})"
                setOnClickListener { addRewardTask(title, mins) }
            })
        }

        val etTitle = EditText(ctx).apply { hint = L10n.s(R.string.task_title_hint) }
        val etMins = EditText(ctx).apply {
            hint = L10n.s(R.string.task_minutes_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("15")
        }
        val btnAdd = styledBtn(ctx, L10n.s(R.string.add_task), outline = false) {
            val t = etTitle.text.toString().trim()
            if (t.isBlank()) {
                Toast.makeText(ctx, L10n.s(R.string.task_need_title), Toast.LENGTH_SHORT).show()
                return@styledBtn
            }
            val m = etMins.text.toString().trim().toIntOrNull()?.coerceIn(5, 240) ?: 15
            addRewardTask(t, m)
            etTitle.setText("")
        }
        val tasksHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        body.addView(captionView(ctx, L10n.s(R.string.rewards_hint)))
        body.addView(presets, topMarginLp(8))
        body.addView(etTitle, topMarginLp(6))
        body.addView(etMins)
        body.addView(btnAdd, topMarginLp(8))
        body.addView(sectionLabel(ctx, L10n.s(R.string.my_tasks)))
        body.addView(tasksHost)

        val refresh = {
            val tasks = GuardianState.snapshot.policy.tasks
            tasksHost.removeAllViews()
            if (tasks.isEmpty()) {
                tasksHost.addView(captionView(ctx, L10n.s(R.string.no_tasks_parent)))
            } else {
                val inflater = LayoutInflater.from(ctx)
                for (t in tasks) {
                    val row = inflater.inflate(R.layout.item_action_row, tasksHost, false)
                    row.findViewById<TextView>(R.id.tvRowTitle).text = t.title
                    row.findViewById<TextView>(R.id.tvRowDetail).text = L10n.s(R.string.task_reward, fmt(t.minutes))
                    row.findViewById<TextView>(R.id.btnRowB).apply {
                        visibility = View.VISIBLE
                        text = L10n.s(R.string.delete)
                        setOnClickListener {
                            host?.savePolicy { p -> p.tasks = p.tasks.filter { it.id != t.id } }
                        }
                    }
                    tasksHost.addView(row)
                }
            }
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    private fun addRewardTask(title: String, minutes: Int) {
        host?.savePolicy { p ->
            p.tasks = p.tasks + RewardTask(id = "t${System.currentTimeMillis()}", title = title, minutes = minutes)
        }
    }

    // ── Sheet 6: Family, Child Name, PIN, Language & About ───────────────────

    private fun openFamilySheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.set_card_family))

        val etName = EditText(ctx).apply {
            hint = L10n.s(R.string.child_name_hint)
            setText(GuardianState.snapshot.policy.childName)
        }
        val btnSaveName = styledBtn(ctx, L10n.s(R.string.save_child_name), outline = true) {
            val name = etName.text.toString().trim()
            host?.savePolicy { it.childName = name }
            Toast.makeText(ctx, L10n.s(R.string.saved), Toast.LENGTH_SHORT).show()
        }

        val etPin = EditText(ctx).apply {
            hint = L10n.s(R.string.parent_pin_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(GuardianState.snapshot.policy.parentPin)
        }
        val btnSavePin = styledBtn(ctx, L10n.s(R.string.save_parent_pin), outline = true) {
            val pin = etPin.text.toString().trim()
            if (pin.isNotEmpty() && pin.length < 4) {
                Toast.makeText(ctx, L10n.s(R.string.pin_too_short), Toast.LENGTH_SHORT).show()
                return@styledBtn
            }
            host?.savePolicy { it.parentPin = pin }
            Toast.makeText(ctx, L10n.s(R.string.saved), Toast.LENGTH_SHORT).show()
        }

        val btnPairChildQr = styledBtn(ctx, L10n.s(R.string.open_pairing_window), outline = false) {
            dlg.dismiss()
            host?.openPairingWindow()
        }
        val btnInviteParent = styledBtn(ctx, L10n.s(R.string.invite_parent), outline = true) {
            dlg.dismiss()
            host?.inviteSecondParent()
        }
        val btnAddChild = styledBtn(ctx, L10n.s(R.string.add_child_title), outline = true) {
            dlg.dismiss()
            host?.addChildFlow()
        }

        val btnRemoveChild = styledBtn(ctx, L10n.s(R.string.remove_child_title), outline = true) {
            dlg.dismiss()
            host?.removeCurrentChild()
        }.apply {
            setTextColor(ctx.getColor(R.color.error))
            visibility = if (Prefs.getPairCodes(ctx).size > 1) View.VISIBLE else View.GONE
        }

        val lblLang = sectionLabel(ctx, L10n.s(R.string.language))
        val rgLang = RadioGroup(ctx).apply { orientation = RadioGroup.HORIZONTAL }
        val rbSys = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.lang_system) }
        val rbAr = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.lang_ar) }
        val rbEn = RadioButton(ctx).apply { id = View.generateViewId(); text = L10n.s(R.string.lang_en) }
        rgLang.addView(rbSys); rgLang.addView(rbAr); rgLang.addView(rbEn)
        rgLang.setOnCheckedChangeListener { rg, id ->
            if (rg.tag == "bind") return@setOnCheckedChangeListener
            val tag = when (id) {
                rbEn.id -> LocaleManager.EN
                rbAr.id -> LocaleManager.AR
                else -> LocaleManager.SYSTEM
            }
            LocaleManager.apply(tag)
        }

        val tvNotifState = captionView(
            ctx,
            L10n.s(if (AlertNotifier.canPost(ctx)) R.string.alerts_ok else R.string.alerts_blocked)
        )
        val btnNotif = styledBtn(ctx, L10n.s(R.string.notification_settings), outline = true) {
            host?.openNotificationSettings()
        }
        val btnAbout = styledBtn(ctx, L10n.s(R.string.about), outline = true) {
            dlg.dismiss()
            host?.openAbout()
        }

        body.addView(sectionLabel(ctx, L10n.s(R.string.child_name_label)))
        body.addView(etName)
        body.addView(btnSaveName, topMarginLp(6))
        body.addView(sectionLabel(ctx, L10n.s(R.string.parent_pin_title)))
        body.addView(etPin)
        body.addView(btnSavePin, topMarginLp(6))
        body.addView(sectionLabel(ctx, L10n.s(R.string.pairing)))
        body.addView(btnPairChildQr, topMarginLp(6))
        body.addView(btnInviteParent, topMarginLp(8))
        body.addView(btnAddChild, topMarginLp(8))
        body.addView(btnRemoveChild, topMarginLp(8))
        body.addView(lblLang)
        body.addView(rgLang)
        body.addView(tvNotifState, topMarginLp(8))
        body.addView(btnNotif, topMarginLp(6))
        body.addView(btnAbout, topMarginLp(8))

        val refresh = {
            rgLang.tag = "bind"
            when (LocaleManager.current(ctx)) {
                LocaleManager.EN -> rbEn.isChecked = true
                LocaleManager.AR -> rbAr.isChecked = true
                else -> rbSys.isChecked = true
            }
            rgLang.tag = null
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    // ── Sheet 7: Appearance, Dark Mode & GitHub Updates ──────────────────────

    private fun openAppearanceAndUpdatesSheet() {
        val ctx = context ?: return
        val (dlg, body) = makeSheet(ctx, L10n.s(R.string.set_card_appearance))

        val lblPalette = sectionLabel(ctx, L10n.s(R.string.theme_palette_label))
        val cgPalette = ChipGroup(ctx).apply { isSingleSelection = true; isSelectionRequired = true }
        val currentPal = ThemeManager.getPalette(ctx)
        listOf(
            ThemeManager.PALETTE_ROYAL to R.string.pal_royal,
            ThemeManager.PALETTE_NAVY to R.string.pal_navy,
            ThemeManager.PALETTE_VIOLET to R.string.pal_violet,
            ThemeManager.PALETTE_FOREST to R.string.pal_forest
        ).forEach { (key, strRes) ->
            cgPalette.addView(Chip(ctx).apply {
                text = L10n.s(strRes)
                isCheckable = true
                isChecked = currentPal == key
                setOnClickListener {
                    if (ThemeManager.getPalette(ctx) != key) {
                        ThemeManager.setPalette(ctx, key)
                        dlg.dismiss()
                        activity?.recreate()
                    }
                }
            })
        }

        val lblNight = sectionLabel(ctx, L10n.s(R.string.dark_mode_label))
        val cgNight = ChipGroup(ctx).apply { isSingleSelection = true; isSelectionRequired = true }
        val currentNight = ThemeManager.getNightMode(ctx)
        listOf(
            ThemeManager.NIGHT_SYSTEM to R.string.night_system,
            ThemeManager.NIGHT_LIGHT to R.string.night_light,
            ThemeManager.NIGHT_DARK to R.string.night_dark
        ).forEach { (key, strRes) ->
            cgNight.addView(Chip(ctx).apply {
                text = L10n.s(strRes)
                isCheckable = true
                isChecked = currentNight == key
                setOnClickListener {
                    if (ThemeManager.getNightMode(ctx) != key) {
                        dlg.dismiss()
                        ThemeManager.setNightMode(ctx, key)
                    }
                }
            })
        }

        val lblUpdates = sectionLabel(ctx, L10n.s(R.string.updates_section_title))
        val tvVers = captionView(ctx, "")
        val btnCheckUpdate = styledBtn(ctx, L10n.s(R.string.check_updates_btn), outline = false) {
            val act = activity as? AppCompatActivity ?: return@styledBtn
            dlg.dismiss()
            UpdateManager.checkAndPrompt(act, manual = true)
        }
        val btnUpdateChild = styledBtn(ctx, L10n.s(R.string.update_child_remote_btn), outline = true) {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.update_child_remote_btn)
                .setMessage(R.string.update_child_remote_confirm)
                .setPositiveButton(R.string.send) { _, _ ->
                    host?.sendCommand("UPDATE_APP", L10n.s(R.string.child_update_sent))
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        val btnAbout = styledBtn(ctx, L10n.s(R.string.about), outline = true) {
            dlg.dismiss()
            host?.openAbout()
        }

        body.addView(lblPalette)
        body.addView(cgPalette)
        body.addView(lblNight)
        body.addView(cgNight)
        body.addView(lblUpdates)
        body.addView(tvVers)
        body.addView(btnCheckUpdate, topMarginLp(6))
        body.addView(btnUpdateChild, topMarginLp(8))
        body.addView(btnAbout, topMarginLp(8))

        val refresh = {
            val s = GuardianState.snapshot
            val childVer = s.childAppVersion.ifBlank { "—" }
            tvVers.text = L10n.s(R.string.versions_summary, BuildConfig.VERSION_NAME, childVer)
        }
        activeSheetRefresh = refresh
        refresh()
        dlg.show()
    }

    // ── Sheet & View Builders ────────────────────────────────────────────────

    private fun makeSheet(ctx: Context, title: String): Pair<BottomSheetDialog, LinearLayout> {
        val dlg = BottomSheetDialog(ctx)
        val pad = dp(ctx, 20)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(ctx).apply {
            text = title
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ThemeManager.primaryColor(ctx))
            setPadding(0, 0, 0, dp(ctx, 10))
        })
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)
        dlg.setContentView(ScrollView(ctx).apply { addView(root) })
        dlg.setOnDismissListener { activeSheetRefresh = null }
        return dlg to body
    }

    private fun sectionLabel(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 12f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setTextColor(ThemeManager.primaryColor(ctx))
        setPadding(0, dp(ctx, 14), 0, dp(ctx, 4))
    }

    private fun labelView(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 15f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setTextColor(ctx.getColor(R.color.on_surface))
    }

    private fun captionView(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 13f
        setTextColor(ctx.getColor(R.color.on_surface_variant))
        setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
    }

    private fun styledBtn(ctx: Context, label: String, outline: Boolean, onClick: () -> Unit): Button {
        val attr = if (outline) com.google.android.material.R.attr.materialButtonOutlinedStyle
                   else com.google.android.material.R.attr.materialButtonStyle
        return com.google.android.material.button.MaterialButton(ctx, null, attr).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }
    }

    private fun topMarginLp(dpVal: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(requireContext(), dpVal) }

    private fun weightLp(endMargin: Int = 0) = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
    ).apply { marginEnd = dp(requireContext(), endMargin) }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    companion object {
        private const val TARGET_PRIORITY = 1
        private const val TARGET_ALLOWED = 2
        private const val TARGET_BLOCKED = 3
    }

    override fun onDestroyView() {
        activeSheetRefresh = null
        _b = null
        super.onDestroyView()
    }
}
