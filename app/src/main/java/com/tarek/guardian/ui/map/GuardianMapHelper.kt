package com.tarek.guardian.ui.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.view.MotionEvent
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.ThemeManager
import com.tarek.guardian.ui.GuardianState
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.io.File

/**
 * Configures and renders the embedded OpenStreetMap card on the parent
 * dashboard: child marker, safe-zone radius circles, and today's track.
 */
object GuardianMapHelper {

    private var initialized = false

    private val nightTileFilter by lazy {
        ColorMatrixColorFilter(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    fun init(ctx: Context) {
        if (initialized) return
        initialized = true
        val app = ctx.applicationContext
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = app.packageName
        cfg.osmdroidBasePath = File(app.cacheDir, "osmdroid")
        cfg.osmdroidTileCache = File(app.cacheDir, "osmdroid/tiles")
    }

    @SuppressLint("ClickableViewAccessibility")
    fun prepare(map: MapView) {
        init(map.context)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.controller.setZoom(15.5)
        map.overlayManager.tilesOverlay.setColorFilter(
            if (ThemeManager.isNightActive(map.context)) nightTileFilter else null
        )
        // Prevent parent ScrollView from stealing pan/zoom gestures on the map.
        map.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    fun renderDashboardMap(map: MapView, s: GuardianState.Snapshot, recenter: Boolean) {
        val accent = ThemeManager.primaryColor(map.context)
        val fillAccent = Color.argb(45, Color.red(accent), Color.green(accent), Color.blue(accent))
        map.overlays.clear()

        // Safe-zone circles
        for (z in s.policy.zones) {
            val circle = Polygon(map).apply {
                points = Polygon.pointsAsCircle(GeoPoint(z.lat, z.lng), z.radiusM.toDouble())
                fillPaint.color = fillAccent
                outlinePaint.color = accent
                outlinePaint.strokeWidth = 3f
                title = z.name
            }
            map.overlays.add(circle)
        }

        // Today's route polyline
        if (s.track.size >= 2) {
            val line = Polyline(map).apply {
                setPoints(s.track.map { GeoPoint(it.lat, it.lng) })
                outlinePaint.color = accent
                outlinePaint.strokeWidth = 6f
            }
            map.overlays.add(line)
        }

        // Child marker
        if (s.hasLocation) {
            val pos = GeoPoint(s.lat, s.lng)
            val zone = s.currentZone()
            val label = s.policy.childName.ifBlank { s.model.ifBlank { L10n.s(R.string.map_label_child) } }
            val marker = Marker(map).apply {
                position = pos
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = if (zone != null) "$label · ${zone.name}" else label
            }
            map.overlays.add(marker)
            if (recenter) {
                map.controller.setCenter(pos)
            }
        } else if (s.policy.zones.isNotEmpty() && recenter) {
            val first = s.policy.zones.first()
            map.controller.setCenter(GeoPoint(first.lat, first.lng))
        }

        map.invalidate()
    }
}
