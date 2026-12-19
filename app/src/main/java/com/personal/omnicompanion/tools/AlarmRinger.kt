package com.personal.omnicompanion.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.personal.omnicompanion.core.LogBus
import java.io.File

/**
 * v6.5.0 — the ringing engine. A process-level singleton so `alarm_stop`
 * can silence it from any thread without launching an activity.
 *
 * Sound sources, in order of preference:
 *  1. "file:<rel>"  — app-local file under filesDir (served to the system
 *     through [FileProvider] as a content:// URI so NotificationChannel can
 *                     play it; agents push songs in via files_write)
 *  2. "<uri>"       — any playable content:// URI (e.g. MediaStore)
 *  3. "ringtone" | "notification" — RingtoneManager defaults
 *  4. "alarm"       — default ALARM sound (default)
 *  5. "silent"      — no channel sound; vibration + UI only
 *
 * Playback uses MediaPlayer with USAGE_ALARM AudioAttributes: rings on the
 * ALARM volume stream and stays audible in DND alarms-only mode.
 * A PARTIAL_WAKE_LOCK (WAKE_LOCK, already declared) is held while ringing.
 */
object AlarmRinger {

    const val CHANNEL_PREFIX = "omni_alarms_"
    const val ACTION_RING_STOP = "com.personal.omnicompanion.alarm.RING_STOP"
    const val ACTION_RING_SNOOZE = "com.personal.omnicompanion.alarm.RING_SNOOZE"
    private const val RING_NOTIFICATION_ID = 90_001

    @Volatile var ringingId: String? = null
        private set

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val main = Handler(Looper.getMainLooper())

    val isRinging: Boolean get() = ringingId != null

    /** Resolve the spec into a playable URI (null = default alarm sound). */
    fun resolveSound(ctx: Context, sound: String): android.net.Uri? {
        return when {
            sound == "silent" -> null
            sound.startsWith("file:") -> {
                val rel = sound.removePrefix("file:").trimStart('/')
                val f = File(File(ctx.filesDir, "alarms"), rel)
                if (!f.exists()) null.also {
                    LogBus.log("AlarmRinger: app-local sound missing: $rel — falling back")
                } else {
                    runCatching {
                        FileProvider.getUriForFile(
                            ctx, "${ctx.packageName}.fileprovider", f
                        )
                    }.getOrNull()
                }
            }
            sound.startsWith("content://") || sound.startsWith("file://") ->
                android.net.Uri.parse(sound)
            else -> null
        }
    }

    /** Distinct channel per sound spec (channel sound is immutable after create). */
    fun channelFor(ctx: Context, sound: String, vibrate: Boolean): String {
        val id = CHANNEL_PREFIX + sound.hashCode().toUInt().toString(16)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager
            val uri = resolveSound(ctx, sound) ?: when (sound) {
                "ringtone" -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                "notification" -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val channel = NotificationChannel(id, "Alarm · $sound", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    description = "OmniCompanion alarms — sound spec: $sound"
                    setSound(uri, attrs)
                    enableVibration(vibrate)
                    if (vibrate) vibrationPattern = longArrayOf(0, 600, 300, 600)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    try { setBypassDnd(true) } catch (_: Exception) { }
                }
            nm.createNotificationChannel(channel)
        }
        return id
    }

    /** Start ringing. Idempotent — a second alarm replaces the first. */
    fun start(ctx: Context, alarmId: String, label: String, sound: String, vibrate: Boolean) {
        val appCtx = ctx.applicationContext
        stop(appCtx)
        ringingId = alarmId

        // Wake lock for the duration of the ring.
        runCatching {
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "omni:alarmRing")
                .also { it.acquire(10 * 60 * 1000L) } // hard cap 10 min
        }

        // MediaPlayer on the main thread (its natural home), USAGE_ALARM attrs.
        main.post {
            runCatching {
                val uri = resolveSound(appCtx, sound)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val mp = MediaPlayer()
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                mp.setDataSource(appCtx, uri)
                mp.isLooping = true
                mp.prepare() // local/content sources prepare synchronously
                mp.setVolume(1f, 1f)
                mp.start()
                player = mp
            }.onFailure {
                LogBus.log("AlarmRinger: MediaPlayer failed (${it.javaClass.simpleName}) — channel sound only")
                player = null
            }
        }

        if (vibrate) runCatching {
            @Suppress("DEPRECATION")
            val v = if (Build.VERSION.SDK_INT >= 31) {
                (appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager)
                    .defaultVibrator
            } else {
                appCtx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator = v
            v.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0, 600, 300, 600, 300, 600), 0
                )
            )
        }

        postRingNotification(appCtx, alarmId, label, sound, vibrate)
        LogBus.log("AlarmRinger: ringing '$alarmId' ($sound)")
    }

    private fun postRingNotification(
        ctx: Context, alarmId: String, label: String, sound: String, vibrate: Boolean
    ) {
        if (!NotifySender.notificationsEnabled(ctx)) {
            LogBus.log("AlarmRinger: POST_NOTIFICATIONS denied — ringing without banner")
            return
        }
        val channelId = channelFor(ctx, sound, vibrate)

        val fullScreen = PendingIntent.getActivity(
            ctx, alarmId.hashCode(),
            Intent(ctx, AlarmRingActivity::class.java)
                .putExtra(AlarmRingActivity.EXTRA_ALARM_ID, alarmId)
                .putExtra(AlarmRingActivity.EXTRA_LABEL, label)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getBroadcast(
            ctx, 1,
            ringIntent(ctx, ACTION_RING_STOP, alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val snooze = PendingIntent.getBroadcast(
            ctx, 2,
            ringIntent(ctx, ACTION_RING_SNOOZE, alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("⏰ $label")
            .setContentText("OmniCompanion alarm — touch to open")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setFullScreenIntent(fullScreen, true)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(0, "Stop", stop)
            .addAction(0, "Snooze", snooze)
            .build()
        runCatching {
            NotificationManagerCompat.from(ctx).notify(RING_NOTIFICATION_ID, notif)
        }
    }

    /** Stop everything (player, vibration, wake lock, notification). */
    fun stop(ctx: Context) {
        ringingId = null
        main.post {
            runCatching { player?.let { if (it.isPlaying) it.stop() } }
            runCatching { player?.release() }
            player = null
        }
        runCatching { vibrator?.cancel() }
        vibrator = null
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching {
            NotificationManagerCompat.from(ctx).cancel(RING_NOTIFICATION_ID)
        }
    }

    private fun ringIntent(ctx: Context, action: String, alarmId: String): Intent =
        Intent(ctx, AlarmReceiver::class.java)
            .setAction(action)
            .putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
}
