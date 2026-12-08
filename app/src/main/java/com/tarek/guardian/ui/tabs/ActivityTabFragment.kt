package com.tarek.guardian.ui.tabs

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.calls.NumberUtils
import com.tarek.guardian.data.ActivityEvent
import com.tarek.guardian.data.CallRecord
import com.tarek.guardian.databinding.FragmentActivityTabBinding
import com.tarek.guardian.ui.GuardianState
import com.tarek.guardian.ui.Timeline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tab 2 — Unified Apps & Usage, Call Log & Today's Places, and Live Feed.
 */
class ActivityTabFragment : TabBase() {

    private var _b: FragmentActivityTabBinding? = null
    private val b get() = _b!!

    private var appSearch = ""
    private var filterMode = FILTER_ALL

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentActivityTabBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        b.toggleSection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            b.groupSecApps.visibility = if (checkedId == R.id.btnSecApps) View.VISIBLE else View.GONE
            b.groupSecCalls.visibility = if (checkedId == R.id.btnSecCalls) View.VISIBLE else View.GONE
            b.groupSecLive.visibility = if (checkedId == R.id.btnSecLive) View.VISIBLE else View.GONE
        }

        b.etAppSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                appSearch = s?.toString()?.trim()?.lowercase() ?: ""
                renderApps(GuardianState.snapshot)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        b.cgAppFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            filterMode = when (checkedIds.firstOrNull()) {
                R.id.chipFilterBlocked -> FILTER_BLOCKED
                R.id.chipFilterUsed -> FILTER_USED
                else -> FILTER_ALL
            }
            renderApps(GuardianState.snapshot)
        }

        b.tvToggleChooser.setOnClickListener { chooseEventTypes() }
    }

    override fun render(s: GuardianState.Snapshot) {
        val total = s.usage.values.sum()
        b.tvTotal.text = if (s.usage.isEmpty()) "—" else fmt(total)
        b.tvBreakdown.text = if (s.usage.isEmpty()) {
            L10n.s(R.string.no_usage_grant)
        } else {
            L10n.p(R.plurals.apps_used_today, s.usage.size)
        }

        renderApps(s)
        renderCalls(s)
        renderTimeline(s)
        renderAlerts(s)
        renderLiveFeed(s)
    }

    // ── Section 1: Unified Apps & Usage ──────────────────────────────────────

    private fun renderApps(s: GuardianState.Snapshot) {
        val hostView = b.appsHost
        hostView.removeAllViews()

        // Merge installed apps with any apps appearing in today's usage.
        val allApps = LinkedHashMap<String, String>(s.installedApps)
        s.usage.keys.forEach { pkg -> if (pkg !in allApps) allApps[pkg] = appLabel(pkg) }

        if (allApps.isEmpty()) {
            b.tvAppsHint.text = L10n.s(R.string.apps_not_sent)
            return
        }

        val blocked = s.policy.blockedApps.toSet()
        val matching = allApps.entries
            .filter { (pkg, label) ->
                val searchOk = appSearch.isEmpty() || label.lowercase().contains(appSearch)
                val filterOk = when (filterMode) {
                    FILTER_BLOCKED -> pkg in blocked || appLimitMinutes(pkg) > 0
                    FILTER_USED -> (s.usage[pkg] ?: 0) > 0
                    else -> true
                }
                searchOk && filterOk
            }
            .sortedWith(
                compareByDescending<Map.Entry<String, String>> { it.key in blocked }
                    .thenByDescending { s.usage[it.key] ?: 0 }
                    .thenBy { it.value.lowercase() }
            )

        b.tvAppsHint.text = L10n.s(R.string.apps_restricted_of, blocked.size, allApps.size) +
            if (appSearch.isNotEmpty() || filterMode != FILTER_ALL) {
                "  ·  " + L10n.s(R.string.apps_matching, matching.size)
            } else ""

        val inflater = LayoutInflater.from(context)
        for ((pkg, label) in matching.take(60)) {
            val row = inflater.inflate(R.layout.item_app_toggle, hostView, false)
            row.findViewById<TextView>(R.id.tvAppBadge).text =
                label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            row.findViewById<TextView>(R.id.tvAppName).text = label

            val isBlocked = pkg in blocked
            val limitMinutes = appLimitMinutes(pkg)
            val usedToday = s.usage[pkg] ?: 0
            val stateLabel = when {
                isBlocked -> L10n.s(R.string.app_restricted)
                limitMinutes > 0 -> L10n.s(R.string.app_limit_day, fmt(limitMinutes))
                else -> L10n.s(R.string.app_allowed)
            }
            row.findViewById<TextView>(R.id.tvAppState).text = if (usedToday > 0) {
                "${fmt(usedToday)}  ·  $stateLabel"
            } else stateLabel

            row.findViewById<TextView>(R.id.btnAppLimit).apply {
                text = if (limitMinutes > 0) L10n.s(R.string.app_limit_btn, fmt(limitMinutes))
                       else L10n.s(R.string.set_limit)
                setOnClickListener { showAppLimitDialog(pkg, label) }
            }

            val sw = row.findViewById<MaterialSwitch>(R.id.swApp)
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = isBlocked
            sw.setOnCheckedChangeListener { _, checked ->
                host?.savePolicy { p ->
                    val set = p.blockedApps.toMutableSet()
                    if (checked) set.add(pkg) else set.remove(pkg)
                    p.blockedApps = set.toList()
                }
            }
            hostView.addView(row)
        }
        if (matching.size > 60) {
            hostView.addView(TextView(context).apply {
                text = L10n.s(R.string.apps_more, matching.size - 60)
                textSize = 12f
                setPadding(0, 12, 0, 0)
            })
        }
    }

    private fun appLimitMinutes(pkg: String): Int =
        GuardianState.snapshot.policy.limits
            .firstOrNull { it.substringBefore("=", "") == pkg }
            ?.substringAfter("=", "")
            ?.toIntOrNull() ?: 0

    private fun setAppLimit(pkg: String, minutes: Int) {
        host?.savePolicy { p ->
            val current = p.limits.mapNotNull { entry ->
                val parts = entry.split("=")
                if (parts.size == 2) parts[0] to (parts[1].toIntOrNull() ?: 0) else null
            }.toMap().toMutableMap()
            if (minutes <= 0) current.remove(pkg) else current[pkg] = minutes
            p.limits = current.map { (k, v) -> "$k=$v" }
        }
    }

    private fun showAppLimitDialog(pkg: String, label: String) {
        val ctx = context ?: return
        val presets = listOf(0, 10, 15, 30, 60, 120, 240)
        val labels = presets.map { if (it == 0) L10n.s(R.string.no_limit) else fmt(it) } + L10n.s(R.string.custom)
        AlertDialog.Builder(ctx)
            .setTitle(L10n.s(R.string.daily_limit_for, label))
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < presets.size) setAppLimit(pkg, presets[which])
                else showCustomMinutesDialog(pkg, label)
            }
            .show()
    }

    private fun showCustomMinutesDialog(pkg: String, label: String) {
        val ctx = context ?: return
        val current = appLimitMinutes(pkg)
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = L10n.s(R.string.minutes_per_day)
            if (current > 0) setText(current.toString())
        }
        AlertDialog.Builder(ctx)
            .setTitle(L10n.s(R.string.daily_limit_for, label))
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                setAppLimit(pkg, input.text.toString().toIntOrNull() ?: 0)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ── Section 2: Call Log, Places & Alerts ─────────────────────────────────

    private fun renderCalls(s: GuardianState.Snapshot) {
        val hostView = b.callsHost
        hostView.removeAllViews()
        b.tvCallsEmpty.visibility = if (s.calls.isEmpty()) View.VISIBLE else View.GONE
        if (s.calls.isEmpty()) return

        val timeFmt = SimpleDateFormat("d MMM, HH:mm", L10n.dateLocale())
        val inflater = LayoutInflater.from(context)
        val blockedList = s.policy.blockedNumbers

        for (c in s.calls.take(40)) {
            val row = inflater.inflate(R.layout.item_action_row, hostView, false)
            row.findViewById<TextView>(R.id.tvRowIcon).apply {
                visibility = View.VISIBLE
                text = callIcon(c)
            }
            val displayNum = NumberUtils.display(c.number)
            row.findViewById<TextView>(R.id.tvRowTitle).text =
                if (c.contactName.isNotBlank()) "${c.contactName} ($displayNum)" else displayNum

            val dirLabel = when (c.type) {
                "outgoing" -> L10n.s(R.string.call_outgoing)
                "missed" -> L10n.s(R.string.call_missed)
                "rejected" -> L10n.s(R.string.call_rejected)
                else -> L10n.s(R.string.call_incoming)
            }
            val durText = if (c.durationSec > 0) "${c.durationSec}s" else if (c.blockedByFilter) L10n.s(R.string.app_restricted) else "—"
            row.findViewById<TextView>(R.id.tvRowDetail).text =
                "${timeFmt.format(Date(c.ts))}  ·  $dirLabel  ·  $durText"

            val hasNum = !NumberUtils.isWithheld(c.number)
            val isBlocked = hasNum && NumberUtils.matchesAny(c.number, blockedList)

            row.findViewById<TextView>(R.id.btnRowA).apply {
                visibility = if (hasNum) View.VISIBLE else View.GONE
                text = L10n.s(R.string.action_call)
                setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${c.number}")))
                    } catch (_: Exception) {}
                }
            }
            row.findViewById<TextView>(R.id.btnRowB).apply {
                visibility = if (hasNum) View.VISIBLE else View.GONE
                text = L10n.s(if (isBlocked) R.string.unblock_number else R.string.block_number)
                setOnClickListener { toggleBlockNumber(c.number, isBlocked) }
            }
            hostView.addView(row)
        }
    }

    private fun toggleBlockNumber(number: String, currentlyBlocked: Boolean) {
        host?.savePolicy { p ->
            val list = p.blockedNumbers.toMutableList()
            if (currentlyBlocked) {
                list.removeAll { NumberUtils.sameNumber(it, number) }
            } else if (!NumberUtils.matchesAny(number, list)) {
                list.add(number)
            }
            p.blockedNumbers = list
        }
        Toast.makeText(context, L10n.s(R.string.saved), Toast.LENGTH_SHORT).show()
    }

    private fun callIcon(c: CallRecord): String = when {
        c.blockedByFilter || c.type == "rejected" -> "⛔"
        c.type == "outgoing" -> "↗"
        c.type == "missed" -> "✕"
        else -> "↙"
    }

    private fun renderTimeline(s: GuardianState.Snapshot) {
        val stops = Timeline.stops(s.track, s.policy.zones)
        b.tvTimelineEmpty.visibility = if (stops.isEmpty()) View.VISIBLE else View.GONE
        b.btnRoute.visibility = if (stops.size >= 2) View.VISIBLE else View.GONE
        b.btnRoute.setOnClickListener { openUrl(Timeline.routeUrl(stops)) }

        val hostView = b.stopsHost
        hostView.removeAllViews()
        val time = SimpleDateFormat("HH:mm", Locale.ENGLISH)
        val inflater = LayoutInflater.from(context)
        for ((i, st) in stops.withIndex().reversed()) {
            val row = inflater.inflate(R.layout.item_action_row, hostView, false)
            row.findViewById<TextView>(R.id.tvRowIcon).apply {
                visibility = View.VISIBLE
                text = if (i == stops.lastIndex) "📍" else "•"
            }
            row.findViewById<TextView>(R.id.tvRowTitle).text =
                st.zone ?: String.format(Locale.ENGLISH, "%.4f, %.4f", st.lat, st.lng)
            row.findViewById<TextView>(R.id.tvRowDetail).text =
                if (st.to - st.from < 5 * 60_000L) time.format(Date(st.from))
                else L10n.s(R.string.timeline_range, time.format(Date(st.from)), time.format(Date(st.to)))
            row.findViewById<TextView>(R.id.btnRowA).apply {
                visibility = View.VISIBLE
                text = L10n.s(R.string.action_map)
                setOnClickListener { openUrl("https://maps.google.com/?q=${st.lat},${st.lng}") }
            }
            hostView.addView(row)
        }
    }

    private fun renderAlerts(s: GuardianState.Snapshot) {
        b.tvTimeline.text = if (s.alerts.isEmpty()) L10n.s(R.string.nothing_yet) else {
            val f = SimpleDateFormat("d MMM، HH:mm".takeIf { L10n.isArabic } ?: "MMM d, HH:mm", L10n.dateLocale())
            s.alerts.take(12).joinToString("\n\n") { a ->
                "${f.format(Date(a.ts))}\n${a.title}\n${a.body}"
            }
        }
    }

    // ── Section 3: Live Activity Feed ────────────────────────────────────────

    private fun renderLiveFeed(s: GuardianState.Snapshot) {
        val chosen = s.policy.notifyOnEvents
        b.tvNotifySummary.text = if (chosen.isEmpty()) {
            L10n.s(R.string.notify_nothing)
        } else {
            chosen.joinToString(if (L10n.isArabic) "، " else ", ") { ActivityEvent.label(it) }
        }

        b.tvLiveHint.text = when {
            !s.policy.activityFeedEnabled -> L10n.s(R.string.feed_off)
            s.events.isEmpty() && s.lastSeen == 0L -> L10n.s(R.string.feed_pair_first)
            s.events.isEmpty() -> L10n.s(R.string.feed_need_acc)
            else -> L10n.p(R.plurals.recent_events, s.events.size)
        }

        val hostView = b.liveFeedHost
        hostView.removeAllViews()
        if (s.events.isEmpty()) return

        val time = SimpleDateFormat("HH:mm", Locale.US)
        val day = SimpleDateFormat("d MMM", L10n.dateLocale())
        val today = day.format(Date())
        val inflater = LayoutInflater.from(context)

        for (e in s.events.sortedByDescending { it.ts }.take(60)) {
            val row = inflater.inflate(R.layout.item_event, hostView, false)
            row.findViewById<TextView>(R.id.tvIcon).text = eventIcon(e.type)
            row.findViewById<TextView>(R.id.tvEventTitle).text =
                e.title.ifBlank { ActivityEvent.label(e.type) }
            val stamp = day.format(Date(e.ts)).let { d ->
                if (d == today) time.format(Date(e.ts)) else "$d ${time.format(Date(e.ts))}"
            }
            val meta = listOfNotNull(
                stamp,
                ActivityEvent.label(e.type),
                e.detail.takeIf { it.isNotBlank() }
            ).joinToString("  ·  ")
            row.findViewById<TextView>(R.id.tvEventMeta).text = meta
            hostView.addView(row)
        }
    }

    private fun eventIcon(type: String) = when (type) {
        ActivityEvent.APP_OPENED      -> "▶"
        ActivityEvent.APP_BLOCKED     -> "⛔"
        ActivityEvent.APP_INSTALLED   -> "＋"
        ActivityEvent.APP_UNINSTALLED -> "－"
        ActivityEvent.UNLOCK          -> "🔓"
        ActivityEvent.SCREEN_ON       -> "☀"
        ActivityEvent.SCREEN_OFF      -> "☾"
        ActivityEvent.CALL            -> "📞"
        ActivityEvent.POWER           -> "⚡"
        ActivityEvent.INTERNET        -> "🌐"
        ActivityEvent.LIMIT_REACHED   -> "⏳"
        ActivityEvent.BOOT            -> "⟳"
        else                          -> "•"
    }

    private fun chooseEventTypes() {
        val ctx = context ?: return
        val types = ActivityEvent.ALL
        val labels = types.map { ActivityEvent.label(it) }.toTypedArray()
        val current = GuardianState.snapshot.policy.notifyOnEvents.toMutableSet()
        val checked = BooleanArray(types.size) { types[it] in current }

        AlertDialog.Builder(ctx)
            .setTitle(R.string.notify_me_about)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                if (isChecked) current.add(types[which]) else current.remove(types[which])
            }
            .setPositiveButton(R.string.save) { _, _ ->
                host?.savePolicy { it.notifyOnEvents = current.toList() }
            }
            .setNeutralButton(R.string.everything) { _, _ ->
                host?.savePolicy { it.notifyOnEvents = ActivityEvent.ALL }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(context, L10n.s(R.string.no_app_for_link), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    companion object {
        private const val FILTER_ALL = 0
        private const val FILTER_BLOCKED = 1
        private const val FILTER_USED = 2
    }
}
