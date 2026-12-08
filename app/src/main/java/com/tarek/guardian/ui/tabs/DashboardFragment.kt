package com.tarek.guardian.ui.tabs

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.ThemeManager
import com.tarek.guardian.alerts.AlertNotifier
import com.tarek.guardian.data.ActivityEvent
import com.tarek.guardian.data.Alert
import com.tarek.guardian.data.ChildRequest
import com.tarek.guardian.databinding.FragmentDashboardBinding
import com.tarek.guardian.ui.GuardianState
import com.tarek.guardian.ui.map.GuardianMapHelper
import com.tarek.guardian.update.UpdateManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The parent's unified Home tab: live status, embedded map, smart controls,
 * daily screen-time ring with 1-tap bonuses, pending requests, and today's highlights.
 */
class DashboardFragment : TabBase() {

    private var _b: FragmentDashboardBinding? = null
    private val b get() = _b!!
    private var lastMapLat = 0.0
    private var lastMapLng = 0.0

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentDashboardBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        GuardianMapHelper.prepare(b.mapDashboard)

        b.btnFixNotif.setOnClickListener { host?.openNotificationSettings() }
        b.btnFixDoze.setOnClickListener { host?.requestNoDoze() }
        b.btnLocate.setOnClickListener { host?.sendCommand("LOCATE", L10n.s(R.string.locating_child)) }
        b.btnRingPhone.setOnClickListener { host?.sendCommand("RING_PHONE", L10n.s(R.string.ring_sent)) }
        b.btnPair.setOnClickListener { host?.openPairingWindow() }
        b.btnMap.setOnClickListener { openMap() }
        b.btnUpdateBanner.setOnClickListener {
            val info = GuardianState.snapshot.availableUpdate ?: return@setOnClickListener
            (activity as? AppCompatActivity)?.let { UpdateManager.showAvailableDialog(it, info) }
        }

        b.btnToggleLock.setOnClickListener {
            val locked = GuardianState.snapshot.policy.locked
            host?.setDeviceLocked(!locked)
        }
        b.btnToggleNet.setOnClickListener {
            val p = GuardianState.snapshot.policy
            val timerRunning = p.internetTimerUntil > System.currentTimeMillis()
            val pausedNow = p.internetBlocked && !timerRunning
            host?.setInternetPaused(!pausedNow)
        }
        b.btnTogglePauseToday.setOnClickListener {
            val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            val active = GuardianState.snapshot.policy.isPausedToday(today)
            host?.setPausedToday(!active)
        }

        b.chipNet15.setOnClickListener { host?.openInternetTimer(15) }
        b.chipNet30.setOnClickListener { host?.openInternetTimer(30) }
        b.chipNet60.setOnClickListener { host?.openInternetTimer(60) }
        b.chipNet120.setOnClickListener { host?.openInternetTimer(120) }

        b.btnBonus15.setOnClickListener { host?.grantInstantBonus(15) }
        b.btnBonus30.setOnClickListener { host?.grantInstantBonus(30) }

        b.btnTestNotif.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            val ok = AlertNotifier.show(
                ctx,
                Alert(
                    id = "test-${System.currentTimeMillis()}",
                    type = Alert.SOS,
                    title = L10n.s(R.string.test_alert_title),
                    body = L10n.s(R.string.test_alert_body),
                    ts = System.currentTimeMillis()
                )
            )
            Toast.makeText(
                ctx,
                if (ok) L10n.s(R.string.test_sent) else L10n.s(R.string.test_blocked),
                Toast.LENGTH_LONG
            ).show()
            refreshNotifWarning()
        }
    }

    override fun onResume() {
        super.onResume()
        b.mapDashboard.onResume()
        refreshNotifWarning()
    }

    override fun onPause() {
        b.mapDashboard.onPause()
        super.onPause()
    }

    private fun refreshNotifWarning() {
        val ctx = context ?: return
        val canPost = AlertNotifier.canPost(ctx)
        val noDoze = host?.isBatteryUnrestricted() ?: true

        b.boxNotifWarning.visibility = if (canPost && noDoze) View.GONE else View.VISIBLE
        b.btnFixNotif.visibility = if (canPost) View.GONE else View.VISIBLE
        b.btnFixDoze.visibility = if (noDoze) View.GONE else View.VISIBLE
    }

    override fun render(s: GuardianState.Snapshot) {
        val upd = s.availableUpdate
        b.cardUpdateBanner.visibility = if (upd != null) View.VISIBLE else View.GONE
        if (upd != null) {
            b.tvUpdateBannerTitle.text = L10n.s(R.string.update_banner_title, upd.versionName)
        }
        renderRequests(s)
        renderDeviceAndMap(s)
        renderQuickControls(s)
        renderScreenTime(s)
        renderTodayFeed(s)
    }

    private fun renderRequests(s: GuardianState.Snapshot) {
        val pending = s.requests.filter { it.status == ChildRequest.PENDING }.sortedByDescending { it.ts }
        b.cardRequests.visibility = if (pending.isEmpty()) View.GONE else View.VISIBLE
        val hostView = b.requestsHost
        hostView.removeAllViews()
        val inflater = LayoutInflater.from(context)
        for (r in pending) {
            val row = inflater.inflate(R.layout.item_action_row, hostView, false)
            row.findViewById<TextView>(R.id.tvRowTitle).text =
                if (r.type == ChildRequest.TASK) L10n.s(R.string.req_task_body, r.title, fmt(r.minutes))
                else L10n.s(R.string.req_time_body, fmt(r.minutes))
            row.findViewById<TextView>(R.id.tvRowDetail).text = GuardianState.relativeTime(r.ts)
            row.findViewById<TextView>(R.id.btnRowA).apply {
                visibility = View.VISIBLE
                text = L10n.s(R.string.approve)
                setOnClickListener { host?.decideRequest(r.id, true) }
            }
            row.findViewById<TextView>(R.id.btnRowB).apply {
                visibility = View.VISIBLE
                text = L10n.s(R.string.deny)
                setOnClickListener { host?.decideRequest(r.id, false) }
            }
            hostView.addView(row)
        }
    }

    private fun renderDeviceAndMap(s: GuardianState.Snapshot) {
        val ctx = context
        b.tvDevice.text = s.policy.childName.ifBlank {
            s.model.ifBlank {
                if (s.lastSeen == 0L) L10n.s(R.string.not_connected) else L10n.s(R.string.child_device)
            }
        }
        b.tvSeen.text = when {
            s.error != null           -> s.error
            s.lastSeen == 0L          -> L10n.s(R.string.enter_code_hint)
            s.isOnline                -> L10n.s(R.string.online_now)
            s.minutesSinceSeen < 60   -> L10n.p(R.plurals.last_seen_min, s.minutesSinceSeen.toInt())
            s.minutesSinceSeen < 1440 -> L10n.p(R.plurals.last_seen_hour, (s.minutesSinceSeen / 60).toInt())
            else                      -> L10n.p(R.plurals.offline_days, (s.minutesSinceSeen / 1440).toInt())
        }
        b.tvConnection.text = if (s.isOnline) L10n.s(R.string.online) else L10n.s(R.string.offline)
        if (ctx != null) {
            b.tvConnection.setTextColor(
                if (s.isOnline) ThemeManager.secondaryColor(ctx) else ctx.getColor(R.color.on_surface_variant)
            )
        }
        b.tvBattery.text = when {
            s.battery < 0 -> "—"
            s.charging    -> "${s.battery}% ⚡"
            else          -> "${s.battery}%"
        }

        val zone = s.currentZone()
        b.tvLocation.text = when {
            s.error != null  -> L10n.s(R.string.cannot_connect)
            zone != null     -> L10n.s(R.string.at_zone, zone.name)
            s.hasLocation    -> String.format(Locale.ENGLISH, "%.4f, %.4f", s.lat, s.lng)
            s.lastSeen == 0L -> L10n.s(R.string.not_paired_yet)
            else             -> L10n.s(R.string.no_location_yet)
        }
        b.tvZoneState.text = s.error ?: if (s.hasLocation) {
            val coords = String.format(Locale.ENGLISH, "%.4f, %.4f", s.lat, s.lng)
            val ago = L10n.s(R.string.updated_ago, GuardianState.relativeTime(s.locationTs))
            if (zone != null) "$coords  ·  $ago" else ago
        } else ""

        // Embedded OpenStreetMap
        val moved = lastMapLat != s.lat || lastMapLng != s.lng
        lastMapLat = s.lat
        lastMapLng = s.lng
        GuardianMapHelper.renderDashboardMap(b.mapDashboard, s, recenter = moved || s.lastSeen == 0L)

        // Protection pill: concise green badge if all active, otherwise explicit missing lines.
        val vpnActive = s.vpnReady || s.externalVpn
        val missing = buildList {
            if (!s.adminActive) add(L10n.s(R.string.dash_admin_bad))
            if (!vpnActive) add(L10n.s(R.string.dash_vpn_bad))
            if (!s.accessibilityActive) add(L10n.s(R.string.dash_acc_bad))
        }
        if (s.lastSeen == 0L) {
            b.tvProtectionPill.text = ""
            b.tvProtectionPill.visibility = View.GONE
        } else {
            b.tvProtectionPill.visibility = View.VISIBLE
            if (missing.isEmpty()) {
                b.tvProtectionPill.text = L10n.s(
                    if (s.externalVpn) R.string.dash_vpn_external else R.string.dash_protection_ok
                )
                if (ctx != null) b.tvProtectionPill.setTextColor(ThemeManager.secondaryColor(ctx))
            } else {
                b.tvProtectionPill.text = missing.joinToString("\n")
                if (ctx != null) b.tvProtectionPill.setTextColor(ctx.getColor(R.color.error))
            }
        }

        b.tvZonesSummary.text = if (s.policy.zones.isEmpty()) L10n.s(R.string.no_zones_set)
        else L10n.p(R.plurals.zones_summary, s.policy.zones.size, s.policy.zones.size, s.policy.zones.joinToString(", ") { it.name })
    }

    private fun renderQuickControls(s: GuardianState.Snapshot) {
        val ctx = context ?: return
        val locked = s.policy.locked
        b.tvLockState.text = L10n.s(if (locked) R.string.state_locked else R.string.state_unlocked)
        b.btnToggleLock.text = L10n.s(if (locked) R.string.unlock else R.string.lock)
        b.btnToggleLock.backgroundTintList = ColorStateList.valueOf(
            if (locked) ThemeManager.secondaryColor(ctx) else ThemeManager.primaryColor(ctx)
        )

        val now = System.currentTimeMillis()
        val until = s.policy.internetTimerUntil
        val timerActive = until > now
        val paused = s.policy.internetBlocked && !timerActive

        b.tvNetState.text = when {
            timerActive -> {
                val rem = ((until - now) / 60_000L).toInt().coerceAtLeast(1)
                L10n.s(R.string.net_timer_running, fmt(rem))
            }
            paused -> L10n.s(R.string.state_net_off)
            s.policy.filterWeb -> L10n.s(R.string.state_net_safe)
            else -> L10n.s(R.string.state_net_on)
        }
        b.btnToggleNet.text = L10n.s(if (paused) R.string.resume else R.string.pause_internet)

        val todayYmd = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val freeDay = s.policy.isPausedToday(todayYmd)
        b.tvPauseTodayState.text = L10n.s(
            if (freeDay) R.string.pause_today_active else R.string.pause_today_inactive
        )
        b.btnTogglePauseToday.text = L10n.s(
            if (freeDay) R.string.pause_today_stop else R.string.pause_today_start
        )
    }

    private fun renderScreenTime(s: GuardianState.Snapshot) {
        val total = s.usage.values.sum()
        val limit = dailyLimitMinutes(s)
        b.tvUsedTotal.text = fmt(total)
        val bonus = bonusToday(s)
        b.tvLimit.text = if (limit > 0) {
            L10n.s(R.string.limit_x, fmt(limit)) +
                if (bonus > 0) "  ·  " + L10n.s(R.string.bonus_today, fmt(bonus)) else ""
        } else L10n.s(R.string.no_daily_limit)
        if (limit > 0) {
            b.ring.progress = total.toFloat() / (limit + bonus)
            val left = limit + bonus - total
            b.tvRemaining.text = if (left >= 0) L10n.s(R.string.time_left, fmt(left)) else L10n.s(R.string.time_over, fmt(-left))
        } else {
            b.ring.progress = 0f
            b.tvRemaining.text = ""
        }

        b.tvTopApps.text = if (s.usage.isEmpty()) {
            L10n.s(R.string.no_usage_long)
        } else {
            s.usage.entries.sortedByDescending { it.value }.take(4)
                .joinToString("\n") { (pkg, min) -> "${appLabel(pkg)}  ·  ${fmt(min)}" }
        }
    }

    private fun renderTodayFeed(s: GuardianState.Snapshot) {
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val rows = ArrayList<Triple<Long, String, String>>()
        s.events.filter { it.ts >= midnight }.forEach {
            rows.add(Triple(it.ts, it.title.ifBlank { ActivityEvent.label(it.type) },
                ActivityEvent.label(it.type)))
        }
        s.alerts.filter { it.ts >= midnight }.forEach {
            rows.add(Triple(it.ts, it.title, it.body))
        }
        rows.sortByDescending { it.first }

        b.tvFeedCount.text = if (rows.isEmpty()) "" else "${rows.size}"
        b.tvFeedEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE

        val hostView = b.feedHost
        hostView.removeAllViews()
        if (rows.isEmpty()) return

        val time = SimpleDateFormat("HH:mm", Locale.US)
        val inflater = LayoutInflater.from(context)
        for ((ts, title, meta) in rows.take(8)) {
            val row = inflater.inflate(R.layout.item_event, hostView, false)
            row.findViewById<TextView>(R.id.tvIcon).text = "•"
            row.findViewById<TextView>(R.id.tvEventTitle).text = title
            row.findViewById<TextView>(R.id.tvEventMeta).text =
                "${time.format(Date(ts))}  ·  $meta"
            hostView.addView(row)
        }
    }

    private fun openMap() {
        val s = GuardianState.snapshot
        if (!s.hasLocation) {
            Toast.makeText(context, L10n.s(R.string.no_position_yet), Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:${s.lat},${s.lng}?q=${s.lat},${s.lng}(${Uri.encode(L10n.s(R.string.map_label_child))})"))
            )
        } catch (_: Exception) {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${s.lat},${s.lng}"))
            )
        }
    }

    private fun bonusToday(s: GuardianState.Snapshot): Int {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        return if (s.policy.bonusDate == today) s.policy.bonusMinutes else 0
    }

    private fun dailyLimitMinutes(s: GuardianState.Snapshot): Int =
        if (s.policy.dailyLimitMinutes > 0) s.policy.dailyLimitMinutes
        else s.policy.limits.mapNotNull { it.split("=").getOrNull(1)?.toIntOrNull() }.maxOrNull() ?: 0

    override fun onDestroyView() {
        _b?.mapDashboard?.onDetach()
        _b = null
        super.onDestroyView()
    }
}
