package com.tarek.guardian.alerts

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.ValueEventListener
import com.tarek.guardian.App
import com.tarek.guardian.L10n
import com.tarek.guardian.Prefs
import com.tarek.guardian.R
import com.tarek.guardian.data.ActivityEvent
import com.tarek.guardian.data.Alert
import com.tarek.guardian.data.ChildRequest
import com.tarek.guardian.data.FirebaseRepo
import com.tarek.guardian.data.Policy
import com.tarek.guardian.ui.RoleSelectActivity

/**
 * Keeps database listeners alive on the **parent's** phone across all paired
 * children so alerts, live events, and extra-time requests arrive even when
 * the app is closed.
 */
class ParentAlertService : Service() {

    private class ChildWatcher(val code: String) {
        var alertsL: ChildEventListener? = null
        var policyL: ValueEventListener? = null
        var eventsL: ChildEventListener? = null
        var requestsL: ValueEventListener? = null
        val shownRequests = HashSet<String>()
        @Volatile var notifyTypes: Set<String> = emptySet()
    }

    private val watchers = HashMap<String, ChildWatcher>()
    private var startedAt = 0L

    override fun onCreate() {
        super.onCreate()
        startedAt = System.currentTimeMillis()
        startForeground(NOTIF_ID, statusNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        syncWatchers()
        return START_STICKY
    }

    private fun syncWatchers() {
        val codes = Prefs.getPairCodes(this).toSet()
        // Detach removed children.
        val removed = watchers.keys.filter { it !in codes }
        for (c in removed) {
            watchers.remove(c)?.let { detach(it) }
        }
        // Attach newly added children.
        for (c in codes) {
            if (c !in watchers) {
                val w = ChildWatcher(c)
                watchers[c] = w
                attach(w)
            }
        }
    }

    private fun attach(w: ChildWatcher) {
        FirebaseRepo.claimDevice(w.code) { ok ->
            if (!ok) Log.w(TAG, "claimDevice failed for ${w.code} — listening anyway")
            w.alertsL = FirebaseRepo.listenAlerts(w.code) { alert -> onAlert(w, alert) }
            w.policyL = FirebaseRepo.listenPolicy(w.code) { p ->
                w.notifyTypes = p.notifyOnEvents.toSet()
                if (p.childName.isNotBlank()) Prefs.setChildLabel(this, w.code, p.childName)
                migrateToNotifyAllOnce(w.code, p)
            }
            w.eventsL = FirebaseRepo.listenEvents(w.code) { e -> onEvent(w, e) }
            w.requestsL = FirebaseRepo.listenRequests(w.code) { list -> onRequests(w, list) }
        }
    }

    private fun detach(w: ChildWatcher) {
        w.alertsL?.let { FirebaseRepo.detachAlerts(w.code, it) }
        w.policyL?.let { FirebaseRepo.detachPolicy(w.code, it) }
        w.eventsL?.let { FirebaseRepo.detachEvents(w.code, l = it) }
        w.requestsL?.let { FirebaseRepo.detachRequests(w.code, it) }
        w.alertsL = null
        w.policyL = null
        w.eventsL = null
        w.requestsL = null
    }

    override fun onDestroy() {
        watchers.values.forEach { detach(it) }
        watchers.clear()
        super.onDestroy()
    }

    private fun childPrefix(code: String): String? {
        if (watchers.size <= 1) return null
        return Prefs.getChildLabel(this, code)?.takeIf { it.isNotBlank() } ?: code
    }

    private fun onRequests(w: ChildWatcher, list: List<ChildRequest>) {
        val label = childPrefix(w.code)
        for (r in list) {
            if (r.status != ChildRequest.PENDING) {
                if (w.shownRequests.remove(r.id)) RequestNotifier.cancel(this, w.code, r.id)
                continue
            }
            if (r.id in w.shownRequests) continue
            if (r.ts < startedAt - REQUEST_BACKLOG_MS) continue
            w.shownRequests.add(r.id)
            RequestNotifier.show(this, w.code, r, label)
        }
    }

    private fun onEvent(w: ChildWatcher, e: ActivityEvent) {
        if (e.ts < startedAt - GRACE_MS) return
        if (e.type !in w.notifyTypes) return
        val label = childPrefix(w.code)
        val shown = if (!label.isNullOrBlank()) {
            e.copy(title = "$label — ${e.title.ifBlank { ActivityEvent.label(e.type) }}")
        } else e
        AlertNotifier.showEvent(this, shown)
    }

    private fun migrateToNotifyAllOnce(code: String, p: Policy) {
        if (Prefs.isNotifyAllMigrated(this)) return
        Prefs.setNotifyAllMigrated(this)
        if (p.notifyOnEvents.toSet() != ActivityEvent.ALL.toSet()) {
            FirebaseRepo.updatePolicy(code, mapOf("notifyOnEvents" to ActivityEvent.ALL))
        }
    }

    private fun onAlert(w: ChildWatcher, alert: Alert) {
        if (alert.seen) return
        if (alert.ts < startedAt - GRACE_MS) return
        val label = childPrefix(w.code)
        val shown = if (!label.isNullOrBlank()) {
            alert.copy(title = "$label — ${alert.title.ifBlank { L10n.s(R.string.alert_generic) }}")
        } else alert
        if (AlertNotifier.show(this, shown)) {
            FirebaseRepo.markAlertSeen(w.code, alert.id)
        }
    }

    private fun statusNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, RoleSelectActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, App.CH_MONITOR)
            .setContentTitle(L10n.s(R.string.app_name))
            .setContentText(L10n.s(R.string.notif_watching))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pi)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "ParentAlertService"
        private const val NOTIF_ID = 3
        private const val GRACE_MS = 60_000L
        private const val REQUEST_BACKLOG_MS = 6 * 60 * 60 * 1000L

        fun start(ctx: Context) {
            if (Prefs.getPairCodes(ctx).isEmpty()) return
            val i = Intent(ctx, ParentAlertService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
                else ctx.startService(i)
            } catch (e: Exception) {
                Log.e(TAG, "start failed: ${e.message}")
            }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, ParentAlertService::class.java)) } catch (_: Exception) {}
        }
    }
}
