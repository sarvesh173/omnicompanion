package com.personal.omnicompanion.tools

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.json.JSONObject

/**
 * v6.5.0 — Do Not Disturb tools (MCP dnd_*).
 * Permission: ACCESS_NOTIFICATION_POLICY (special app access — already
 * declared; user grants once via Settings › Do Not Disturb access).
 */
object DndController {

    const val MODE_ALL = "all"            // DND off
    const val MODE_NONE = "none"          // total silence
    const val MODE_PRIORITY = "priority"  // priority-only
    const val MODE_ALARMS = "alarms"      // alarms-only

    fun isAccessGranted(ctx: Context): Boolean =
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .isNotificationPolicyAccessGranted

    fun requestAccess(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun currentMode(ctx: Context): String {
        val f = (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .currentInterruptionFilter
        return when (f) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> MODE_ALL
            NotificationManager.INTERRUPTION_FILTER_NONE -> MODE_NONE
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> MODE_PRIORITY
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> MODE_ALARMS
            else -> "unknown"
        }
    }

    fun setMode(ctx: Context, mode: String): JSONObject {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!isAccessGranted(ctx)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "DND access not granted — dnd_request_access opens the grant screen")
                .put("current_mode", currentMode(ctx))
        }
        val target = when (mode) {
            "all", "off" -> NotificationManager.INTERRUPTION_FILTER_ALL
            "none", "on" -> NotificationManager.INTERRUPTION_FILTER_NONE
            "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            else -> return JSONObject()
                .put("ok", false)
                .put("error", "mode must be one of: all | none | priority | alarms")
        }
        // Known platform quirk: a current filter of UNKNOWN rejects direct set —
        // route through ALL first, then the target.
        if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
            runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
        }
        return try {
            nm.setInterruptionFilter(target)
            JSONObject()
                .put("ok", true)
                .put("mode", currentMode(ctx))
                .put("requested", mode)
        } catch (t: Throwable) {
            JSONObject()
                .put("ok", false)
                .put("error", "${t.javaClass.simpleName}: ${t.message ?: "setInterruptionFilter failed"}")
                .put("mode", currentMode(ctx))
        }
    }
}
