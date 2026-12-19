package com.personal.omnicompanion.tools

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * v6.5.0 — persisted alarm definitions (alarms.json in the app files dir).
 *
 * Store entry shape:
 *  { id, label, at (epoch ms), sound, snooze_minutes, vibrate,
 *    routine_id, hour, minutes, days:[1..7 ISO Mon..Sun], repeat_daily,
 *    enabled, created_at, last_fired }
 *
 * Routines fan out into per-day alarm ids "<routineId>:<day>" so each day is
 * independently re-armed on fire (chained exact scheduling, no drift).
 */
object AlarmStore {

    data class AlarmDef(
        val id: String,
        val label: String,
        var at: Long,
        val sound: String,            // "alarm"|"ringtone"|"notification"|"silent"|"file:<rel>"|"<uri>"
        val snoozeMinutes: Int,
        val vibrate: Boolean,
        val routineId: String?,       // null = standalone alarm/timer
        val hour: Int?,               // for daily re-arm
        val minutes: Int?,
        val days: List<Int>,          // ISO 1=Mon..7=Sun; empty + repeatDaily = every day
        val repeatDaily: Boolean,
        var enabled: Boolean = true,
        var lastFired: Long = 0
    )

    private fun file(ctx: Context) = File(ctx.filesDir, "alarms.json")

    fun list(ctx: Context): MutableList<AlarmDef> {
        val f = file(ctx)
        if (!f.exists()) return mutableListOf()
        val out = mutableListOf<AlarmDef>()
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    AlarmDef(
                        id = o.getString("id"),
                        label = o.optString("label", "Alarm"),
                        at = o.getLong("at"),
                        sound = o.optString("sound", "alarm"),
                        snoozeMinutes = o.optInt("snooze_minutes", 5),
                        vibrate = o.optBoolean("vibrate", true),
                        routineId = o.optString("routine_id").takeIf { it.isNotEmpty() },
                        hour = if (o.isNull("hour")) null else o.optInt("hour"),
                        minutes = if (o.isNull("minutes")) null else o.optInt("minutes"),
                        days = o.optJSONArray("days")?.let { d ->
                            (0 until d.length()).map { d.getInt(it) }
                        } ?: emptyList(),
                        repeatDaily = o.optBoolean("repeat_daily", false),
                        enabled = o.optBoolean("enabled", true),
                        lastFired = o.optLong("last_fired", 0)
                    )
                )
            }
        }
        return out
    }

    fun upsert(ctx: Context, def: AlarmDef) {
        val all = list(ctx)
        all.removeAll { it.id == def.id }
        all.add(def)
        persist(ctx, all)
    }

    fun remove(ctx: Context, id: String) {
        val all = list(ctx)
        all.removeAll { it.id == id }
        persist(ctx, all)
    }

    fun removeRoutine(ctx: Context, routineId: String): Int {
        val all = list(ctx)
        val before = all.size
        all.removeAll { it.routineId == routineId }
        persist(ctx, all)
        return before - all.size
    }

    fun touch(ctx: Context, id: String, at: Long) {
        val all = list(ctx)
        all.firstOrNull { it.id == id }?.let {
            it.lastFired = System.currentTimeMillis()
            it.at = at
            persist(ctx, all)
        }
    }

    fun active(ctx: Context): List<AlarmDef> = list(ctx).filter { it.enabled }

    private fun persist(ctx: Context, all: List<AlarmDef>) {
        val arr = JSONArray()
        all.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id).put("label", d.label).put("at", d.at)
                    .put("sound", d.sound).put("snooze_minutes", d.snoozeMinutes)
                    .put("vibrate", d.vibrate)
                    .put("routine_id", d.routineId ?: JSONObject.NULL)
                    .put("hour", d.hour ?: JSONObject.NULL)
                    .put("minutes", d.minutes ?: JSONObject.NULL)
                    .put("days", JSONArray(d.days))
                    .put("repeat_daily", d.repeatDaily)
                    .put("enabled", d.enabled)
                    .put("last_fired", d.lastFired)
            )
        }
        file(ctx).writeText(arr.toString())
    }
}
