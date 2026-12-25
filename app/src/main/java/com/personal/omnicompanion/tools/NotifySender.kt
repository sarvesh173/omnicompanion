package com.personal.omnicompanion.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.personal.omnicompanion.R
import com.personal.omnicompanion.core.LogBus
import org.json.JSONObject

object NotifySender {

    // v658: fresh channel id so HIGH importance applies on installs that
    // already created the legacy channel (Android ignores importance on re-create).
    const val CHANNEL_AGENT = "omni_agent_messages_v2"

    fun notificationsEnabled(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun send(
        ctx: Context,
        title: String,
        text: String,
        id: Int,
        style: String,
        color: Int? = null,
        timeoutMs: Long = 0,
        importance: Int? = null,
        vibrate: Boolean = true
    ): JSONObject {
        val headsUp = importance ?: NotificationManager.IMPORTANCE_HIGH
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_AGENT, "Agent messages", headsUp).apply {
                    description = "Priority heads-up banners raised by your AI agent via MCP"
                    enableVibration(vibrate)
                    if (color != null) enableLights(true)
                }
            )
        }
        if (!notificationsEnabled(ctx)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "POST_NOTIFICATIONS not granted — open the app once to trigger the request dialog")
        }
        val notifId = if (id > 0) id else (System.currentTimeMillis() % 100_000).toInt()
        var builder = NotificationCompat.Builder(ctx, CHANNEL_AGENT)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(
                if (headsUp >= NotificationManager.IMPORTANCE_MAX)
                    NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH
            )
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setVibrate(if (vibrate) longArrayOf(0, 120, 70, 160) else null)
            .setShowWhen(true)
        if (vibrate) builder = builder.setDefaults(NotificationCompat.DEFAULT_SOUND)
        if (color != null) builder = builder.setColor(color).setLights(color, 300, 1000)
        if (timeoutMs > 0) {
            builder = builder.setUsesChronometer(true).setTimeoutAfter(timeoutMs)
        }
        builder = when (style) {
        "big_text" -> builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
        else -> builder  // default "text" style
    }
        return try {
            NotificationManagerCompat.from(ctx).notify(notifId, builder.build())
            LogBus.log("NotifySender: notification $notifId '$title'")
            JSONObject().put("ok", true).put("notification_id", notifId)
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", "${t.javaClass.simpleName}: ${t.message}")
        }
    }
}