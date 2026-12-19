package com.personal.omnicompanion.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.personal.omnicompanion.core.LogBus
import org.json.JSONObject

/**
 * v6.5.0 — agent → user notification tool (MCP notify_send).
 * "Hey, this is the time." — the agent can raise a local banner.
 * Permission: POST_NOTIFICATIONS (runtime, already declared + in the batch).
 */
object NotifySender {

    const val CHANNEL_AGENT = "omni_agent_messages"

    fun notificationsEnabled(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun send(
        ctx: Context,
        title: String,
        text: String,
        id: Int,
        style: String
    ): JSONObject {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_AGENT, "Agent messages", NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "Messages raised by your AI agent via MCP" }
            )
        }
        if (!notificationsEnabled(ctx)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "POST_NOTIFICATIONS not granted — open the app once to trigger the request dialog")
        }
        val notifId = if (id > 0) id else (System.currentTimeMillis() % 100_000).toInt()
        var builder = NotificationCompat.Builder(ctx, CHANNEL_AGENT)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
        if (style == "big_text") {
            builder = builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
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
