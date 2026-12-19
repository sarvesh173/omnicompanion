package com.personal.omnicompanion.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import com.personal.omnicompanion.core.LogBus
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * v6.5.0 — alarm scheduling engine (MCP tools alarm_*).
 *
 * Permissions used (all already declared in the v6.4 A→Z manifest):
 *  - SCHEDULE_EXACT_ALARM / USE_EXACT_ALARM : exact doze-safe scheduling
 *  - POST_NOTIFICATIONS + VIBRATE            : the ring banner + vibration
 *  - SET_ALARM                               : the stock-Clock-app insert flow
 *
 * Repeat model: chained exact scheduling. On FIRE the receiver re-arms the
 * next occurrence itself (AllowWhileIdle) — no drift, no setRepeating
 * inexactness. Reboot: BootReceiver calls [rearmAll].
 */
object AlarmScheduler {

    const val ACTION_FIRE = "com.personal.omnicompanion.alarm.FIRE"
    const val EXTRA_ALARM_ID = "alarm_id"
    private const val DEFAULT_SNOOZE_MIN = 5

    // ------------------------------------------------------------------ //
    // Scheduling primitives
    // ------------------------------------------------------------------ //

    fun canScheduleExact(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
    }

    fun requestExactAlarmAccess(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun firePendingIntent(ctx: Context, alarmId: String): PendingIntent {
        val intent = Intent(ctx, AlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_ALARM_ID, alarmId)
        return PendingIntent.getBroadcast(
            ctx, alarmId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun armAt(ctx: Context, alarmId: String, at: Long, exact: Boolean) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = firePendingIntent(ctx, alarmId)
        if (exact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancelArm(ctx: Context, alarmId: String) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(firePendingIntent(ctx, alarmId))
    }

    // ------------------------------------------------------------------ //
    // Public MCP-facing API — every method returns a JSON report
    // ------------------------------------------------------------------ //

    /** alarm_set: one alarm at epoch millis (or in_minutes). */
    fun set(
        ctx: Context,
        id: String?,
        label: String,
        atEpochMillis: Long?,
        inMinutes: Long?,
        sound: String,
        snoozeMinutes: Int?,
        vibrate: Boolean,
        repeatDaily: Boolean,
        hour: Int?,
        minutes: Int?
    ): JSONObject {
        val alarmId = id ?: "alarm_" + System.currentTimeMillis()
        val at = when {
            atEpochMillis != null -> atEpochMillis
            inMinutes != null -> System.currentTimeMillis() + inMinutes * 60_000L
            hour != null && minutes != null -> {
                val cal = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minutes)
                    set(Calendar.SECOND, 0)
                    if (timeInMillis <= System.currentTimeMillis()) {
                        add(Calendar.DAY_OF_YEAR, 1)
                    }
                }
                cal.timeInMillis
            }
            else -> return err("at | in_minutes | hour+minutes — one trigger form required")
        }
        val def = AlarmStore.AlarmDef(
            id = alarmId, label = label, at = at,
            sound = normalizeSound(sound), snoozeMinutes = snoozeMinutes ?: DEFAULT_SNOOZE_MIN,
            vibrate = vibrate, routineId = null,
            hour = hour, minutes = minutes,
            days = emptyList(), repeatDaily = repeatDaily
        )
        AlarmStore.upsert(ctx, def)
        armAt(ctx, alarmId, at, canScheduleExact(ctx))
        LogBus.log("AlarmScheduler: set '$alarmId' at=$at sound=${def.sound}")
        return ok(ctx, alarmId, at, def)
    }

    /** alarm_timer_set: one-shot countdown timer. */
    fun setTimer(ctx: Context, label: String, minutes: Long, sound: String): JSONObject {
        val alarmId = "timer_" + System.currentTimeMillis()
        val at = System.currentTimeMillis() + minutes * 60_000L
        val def = AlarmStore.AlarmDef(
            id = alarmId, label = label, at = at,
            sound = normalizeSound(sound), snoozeMinutes = DEFAULT_SNOOZE_MIN,
            vibrate = true, routineId = null,
            hour = null, minutes = null,
            days = emptyList(), repeatDaily = false
        )
        AlarmStore.upsert(ctx, def)
        armAt(ctx, alarmId, at, canScheduleExact(ctx))
        LogBus.log("AlarmScheduler: timer '$alarmId' in ${minutes}m")
        return ok(ctx, alarmId, at, def)
    }

    /** alarm_routine_set: one routine = up to 7 per-day alarms sharing id prefix. */
    fun setRoutine(
        ctx: Context,
        routineId: String?,
        label: String,
        hour: Int,
        minutes: Int,
        days: List<Int>,
        sound: String,
        snoozeMinutes: Int?,
        vibrate: Boolean
    ): JSONObject {
        if (hour !in 0..23 || minutes !in 0..59) {
            return err("hour 0..23 and minutes 0..59 required")
        }
        val rid = routineId ?: "routine_" + System.currentTimeMillis()
        val validDays = days.filter { it in 1..7 }.distinct()
        if (validDays.isEmpty()) return err("days required — ISO 1=Mon..7=Sun")
        val made = JSONArray()
        validDays.sorted().forEach { day ->
            val alarmId = "$rid:$day"
            val at = nextOccurrence(hour, minutes, day)
            val def = AlarmStore.AlarmDef(
                id = alarmId, label = label, at = at,
                sound = normalizeSound(sound), snoozeMinutes = snoozeMinutes ?: DEFAULT_SNOOZE_MIN,
                vibrate = vibrate, routineId = rid,
                hour = hour, minutes = minutes,
                days = listOf(day), repeatDaily = true
            )
            AlarmStore.upsert(ctx, def)
            armAt(ctx, alarmId, at, canScheduleExact(ctx))
            made.put(JSONObject().put("id", alarmId).put("at", at))
        }
        LogBus.log("AlarmScheduler: routine '$rid' ${validDays.size} alarms @ $hour:$minutes")
        return JSONObject()
            .put("ok", true)
            .put("routine_id", rid)
            .put("alarms", made)
    }

    /** alarm_snooze: re-arm a ringing (or fired) alarm N minutes from now. */
    fun snooze(ctx: Context, alarmId: String?, minutes: Int?): JSONObject {
        val id = alarmId ?: AlarmRinger.ringingId
            ?: return err("no alarm_id given and nothing is ringing")
        val mins = minutes ?: (AlarmStore.list(ctx).firstOrNull { it.id == id }?.snoozeMinutes
            ?: DEFAULT_SNOOZE_MIN)
        val at = System.currentTimeMillis() + mins * 60_000L
        val def = AlarmStore.list(ctx).firstOrNull { it.id == id }
        if (def != null) {
            AlarmStore.upsert(ctx, def.copy2(at = at))
        }
        armAt(ctx, id, at, canScheduleExact(ctx))
        AlarmRinger.stop(ctx)
        LogBus.log("AlarmScheduler: snoozed '$id' +${mins}m")
        return JSONObject().put("ok", true).put("id", id).put("rescheduled_at", at)
            .put("snooze_minutes", mins)
    }

    /** alarm_cancel: one alarm (or a whole routine when the id has :day or matches a routine). */
    fun cancel(ctx: Context, id: String): JSONObject {
        val removed = AlarmStore.removeRoutine(ctx, id)
        cancelArm(ctx, id)
        if (removed == 0) {
            AlarmStore.remove(ctx, id)
            // also clear any day-arms of a routine id
            (1..7).forEach { d -> cancelArm(ctx, "$id:$d") }
        } else {
            (1..7).forEach { d -> cancelArm(ctx, "$id:$d") }
        }
        LogBus.log("AlarmScheduler: cancelled '$id' (routine arms removed: ${removed.coerceAtLeast(0)})")
        return JSONObject().put("ok", true).put("cancelled", id)
            .put("routine_arms", removed)
    }

    /** alarm_stop: silence the ringing now. */
    fun stopRinging(ctx: Context): JSONObject {
        val was = AlarmRinger.ringingId
        AlarmRinger.stop(ctx)
        return JSONObject().put("ok", true).put("was_ringing_id", was ?: JSONObject.NULL)
    }

    /** alarm_list: full live inventory. */
    fun status(ctx: Context): JSONObject {
        val defs = AlarmStore.list(ctx)
        val arr = JSONArray()
        defs.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id).put("label", d.label).put("at", d.at)
                    .put("sound", d.sound).put("snooze_minutes", d.snoozeMinutes)
                    .put("vibrate", d.vibrate)
                    .put("routine_id", d.routineId ?: JSONObject.NULL)
                    .put("repeat_daily", d.repeatDaily)
                    .put("enabled", d.enabled)
                    .put("in_minutes", (d.at - System.currentTimeMillis()) / 60_000)
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("count", defs.size)
            .put("exact_alarms_allowed", canScheduleExact(ctx))
            .put("notifications_enabled", NotifySender.notificationsEnabled(ctx))
            .put("ringing", AlarmRinger.ringingId ?: JSONObject.NULL)
            .put("alarms", arr)
    }

    /** alarm_set_in_clock_app: stock Clock app insert (SET_ALARM flow). */
    fun setInClockApp(
        ctx: Context,
        hour: Int,
        minutes: Int,
        message: String,
        skipUi: Boolean
    ): JSONObject {
        if (hour !in 0..23 || minutes !in 0..59) {
            return err("hour 0..23 and minutes 0..59 required")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minutes)
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            JSONObject().put("ok", true).put("inserted", "$hour:$minutes").put("app", "clock")
        } catch (t: Throwable) {
            err("no clock app handled ACTION_SET_ALARM: ${t.javaClass.simpleName}")
        }
    }

    // ------------------------------------------------------------------ //
    // Receiver-side: FIRE handling (ring + chained re-arm)
    // ------------------------------------------------------------------ //

    fun onFire(ctx: Context, alarmId: String) {
        val def = AlarmStore.list(ctx).firstOrNull { it.id == alarmId } ?: return
        AlarmRinger.start(ctx, alarmId, def.label, def.sound, def.vibrate)
        if (def.repeatDaily && def.hour != null && def.minutes != null) {
            val next = nextOccurrence(def.hour, def.minutes, todayIsoDay())
            AlarmStore.touch(ctx, alarmId, next)
            armAt(ctx, alarmId, next, canScheduleExact(ctx))
        } else if (!def.repeatDaily) {
            // one-shot alarm/timer: consume it
            AlarmStore.remove(ctx, alarmId)
        }
    }

    /** Re-arm everything after reboot / app update. */
    fun rearmAll(ctx: Context) {
        val now = System.currentTimeMillis()
        AlarmStore.list(ctx).forEach { d ->
            val at = if (d.at <= now && d.repeatDaily && d.hour != null && d.minutes != null) {
                nextOccurrence(d.hour, d.minutes, todayIsoDay())
            } else if (d.at <= now && !d.repeatDaily) {
                return@forEach // stale one-shot — drop silently
            } else d.at
            AlarmStore.upsert(ctx, d.copy2(at = at))
            armAt(ctx, d.id, at, canScheduleExact(ctx))
        }
        LogBus.log("AlarmScheduler: rearmAll done (${AlarmStore.active(ctx).size} active)")
    }

    // ------------------------------------------------------------------ //
    // Helpers
    // ------------------------------------------------------------------ //

    private fun normalizeSound(s: String?): String =
        when {
            s.isNullOrBlank() -> "alarm"
            s.equals("alarm", true) || s.equals("ringtone", true) ||
                s.equals("notification", true) || s.equals("silent", true) -> s.lowercase()
            s.startsWith("file:") || s.startsWith("content://") || s.startsWith("file://") -> s
            else -> "alarm"
        }

    private fun todayIsoDay(): Int {
        var iso = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1 // Sun=0
        if (iso == 0) iso = 7
        return iso
    }

    private fun nextOccurrence(hour: Int, minute: Int, isoDay: Int): Long {
        val cal = Calendar.getInstance()
        // Java: Sun=1..Sat=7 ; ISO: Mon=1..Sun=7
        val javaDay = if (isoDay == 7) Calendar.SUNDAY else isoDay + 1
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        if (cal.get(Calendar.DAY_OF_WEEK) == javaDay) {
            if (cal.timeInMillis <= System.currentTimeMillis()) {
                cal.add(Calendar.WEEK_OF_YEAR, 1)
            }
            return cal.timeInMillis
        }
        while (cal.get(Calendar.DAY_OF_WEEK) != javaDay) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    private fun ok(ctx: Context, id: String, at: Long, def: AlarmStore.AlarmDef): JSONObject =
        JSONObject()
            .put("ok", true)
            .put("id", id)
            .put("at", at)
            .put("in_minutes", (at - System.currentTimeMillis()) / 60_000)
            .put("sound", def.sound)
            .put("snooze_minutes", def.snoozeMinutes)
            .put("exact", canScheduleExact(ctx))
            .put("repeat_daily", def.repeatDaily)

    private fun err(msg: String): JSONObject =
        JSONObject().put("ok", false).put("error", msg)
}

/** Structural copy helper (AlarmDef has vars; keep copy semantic clean). */
private fun AlarmStore.AlarmDef.copy2(at: Long): AlarmStore.AlarmDef {
    val c = AlarmStore.AlarmDef(
        id, label, at, sound, snoozeMinutes, vibrate, routineId, hour, minutes,
        days, repeatDaily
    )
    c.enabled = this.enabled
    c.lastFired = this.lastFired
    return c
}
