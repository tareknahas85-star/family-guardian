package com.tarek.guardian.monitor

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.tarek.guardian.App
import com.tarek.guardian.L10n
import com.tarek.guardian.R

/**
 * Rings the child's phone at full alarm volume for 30 seconds — even when in
 * silent or vibrate mode — so parents can locate a misplaced phone at home.
 */
object PhoneRinger {

    private const val TAG = "PhoneRinger"
    private const val RING_DURATION_MS = 30_000L
    private const val NOTIF_ID = 4199

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var prevAlarmVolume: Int = -1
    private var appCtx: Context? = null

    private val stopTask = Runnable { stopCurrent() }

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        handler.post {
            stopCurrent()
            try {
                val am = app.getSystemService(AudioManager::class.java)
                if (am != null) {
                    prevAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                    am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
                }

                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(app, uri)
                    isLooping = true
                    prepare()
                    start()
                }

                startVibration(app)
                showStopNotification(app)
                handler.postDelayed(stopTask, RING_DURATION_MS)
            } catch (e: Exception) {
                Log.e(TAG, "PhoneRinger start failed: ${e.message}")
                stopCurrent()
            }
        }
    }

    fun stop(ctx: Context? = null) {
        if (ctx != null) appCtx = ctx.applicationContext
        handler.post { stopCurrent() }
    }

    private fun stopCurrent() {
        handler.removeCallbacks(stopTask)
        runCatching {
            player?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        player = null

        val app = appCtx
        if (app != null) {
            if (prevAlarmVolume >= 0) {
                runCatching {
                    app.getSystemService(AudioManager::class.java)
                        ?.setStreamVolume(AudioManager.STREAM_ALARM, prevAlarmVolume, 0)
                }
            }
            stopVibration(app)
            runCatching {
                app.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
            }
        }
        prevAlarmVolume = -1
    }

    private fun startVibration(ctx: Context) {
        runCatching {
            val pattern = longArrayOf(0, 500, 300, 500, 300)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(pattern, 0)
                }
            }
        }
    }

    private fun stopVibration(ctx: Context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator?.cancel()
            } else {
                @Suppress("DEPRECATION")
                (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.cancel()
            }
        }
    }

    private fun showStopNotification(ctx: Context) {
        val stopIntent = Intent(ctx, MonitorService::class.java).setAction(MonitorService.ACTION_STOP_RING)
        val pi = PendingIntent.getService(
            ctx,
            NOTIF_ID,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, App.CH_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(L10n.s(R.string.ring_notif_title))
            .setContentText(L10n.s(R.string.ring_notif_body))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .addAction(0, L10n.s(R.string.ring_stop_btn), pi)
            .build()
        runCatching {
            ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n)
        }
    }
}
