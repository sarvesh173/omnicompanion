package com.personal.omnicompanion.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.personal.omnicompanion.core.LogBus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * v6.5.0 — MCP-driven background automation ("cron for the phone",
 * MCP jobs_*). Same model as Tasker, only driven by JSON-RPC.
 *
 * Job shape (jobs.json):
 *  { id, label, trigger {"every_minutes":N} | {"daily":[h,m]},
 *    action, payload, enabled, last_run, run_count, created_at }
 *
 * Fire model: chained AllowWhileIdle scheduling (alarm fires → action runs →
 * next occurrence is armed by this code). Reboot → BootReceiver.rearmAll.
 *
 * Result queue (job_results.json, last 50): the "task complete, take the
 * data" flow — the agent polls jobs_results when it reconnects and gets
 * artifact paths (e.g. the screen-time archive zip).
 *
 * Actions (feature-tied):
 *  - "screentime_snapshot" — ScreenTimeArchivist.snapshot (zip + json)
 *  - "notify"              — payload {title, text}
 */
object JobEngine {

    const val ACTION_FIRE = "com.personal.omnicompanion.job.FIRE"
    const val EXTRA_JOB_ID = "job_id"
    private const val QUEUE_LIMIT = 50

    data class Job(
        val id: String,
        val label: String,
        val trigger: JSONObject,       // {"every_minutes":N} | {"daily":[h,m]}
        val action: String,
        val payload: JSONObject,
        var enabled: Boolean = true,
        var lastRun: Long = 0,
        var runCount: Int = 0
    )

    // ---------------- store ---------------- //

    private fun jobsFile(ctx: Context) = File(ctx.filesDir, "jobs.json")
    private fun resultsFile(ctx: Context) = File(ctx.filesDir, "job_results.json")

    fun list(ctx: Context): MutableList<Job> {
        val f = jobsFile(ctx)
        if (!f.exists()) return mutableListOf()
        val out = mutableListOf<Job>()
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    Job(
                        id = o.getString("id"),
                        label = o.optString("label", o.getString("id")),
                        trigger = o.getJSONObject("trigger"),
                        action = o.getString("action"),
                        payload = o.optJSONObject("payload") ?: JSONObject(),
                        enabled = o.optBoolean("enabled", true),
                        lastRun = o.optLong("last_run", 0),
                        runCount = o.optInt("run_count", 0)
                    )
                )
            }
        }
        return out
    }

    private fun persist(ctx: Context, jobs: List<Job>) {
        val arr = JSONArray()
        jobs.forEach { j ->
            arr.put(
                JSONObject()
                    .put("id", j.id).put("label", j.label)
                    .put("trigger", j.trigger)
                    .put("action", j.action).put("payload", j.payload)
                    .put("enabled", j.enabled).put("last_run", j.lastRun)
                    .put("run_count", j.runCount)
            )
        }
        jobsFile(ctx).writeText(arr.toString())
    }

    fun results(ctx: Context, limit: Int): JSONArray {
        val f = resultsFile(ctx)
        if (!f.exists()) return JSONArray()
        val arr = runCatching { JSONArray(f.readText()) }.getOrNull() ?: JSONArray()
        val start = maxOf(0, arr.length() - limit)
        val out = JSONArray()
        for (i in start until arr.length()) out.put(arr.get(i))
        return out
    }

    private fun record(ctx: Context, r: JSONObject) {
        val arr = runCatching {
            JSONArray(resultsFile(ctx).readText())
        }.getOrNull() ?: JSONArray()
        arr.put(r)
        val trimmed = JSONArray()
        val from = maxOf(0, arr.length() - QUEUE_LIMIT)
        for (i in from until arr.length()) trimmed.put(arr.get(i))
        resultsFile(ctx).writeText(trimmed.toString())
    }

    // ---------------- MCP API ---------------- //

    /** jobs_set: {"every_minutes":30} or {"daily":[3,0]} + action + payload. */
    fun set(
        ctx: Context,
        id: String?,
        label: String,
        trigger: JSONObject?,
        action: String,
        payload: JSONObject?
    ): JSONObject {
        val trig = trigger ?: JSONObject("""{"every_minutes":60}""")
        val minutes = trig.optLong("every_minutes", -1)
        val daily = trig.optJSONArray("daily")
        when {
            minutes > 0 -> { /* ok */ }
            daily != null && daily.length() == 2 &&
                daily.optInt(0) in 0..23 && daily.optInt(1) in 0..59 -> { /* ok */ }
            else -> return JSONObject()
                .put("ok", false)
                .put("error", "trigger must be {\"every_minutes\":N>0} or {\"daily\":[hour,minute]}")
        }
        val validActions = listOf("screentime_snapshot", "notify", "none")
        if (action !in validActions) {
            return JSONObject()
                .put("ok", false)
                .put("error", "action must be one of: $validActions")
        }
        val jobId = id ?: "job_" + System.currentTimeMillis()
        val job = Job(
            id = jobId, label = label, trigger = trig,
            action = action, payload = payload ?: JSONObject()
        )
        val jobs = list(ctx)
        jobs.removeAll { it.id == jobId }
        jobs.add(job)
        persist(ctx, jobs)
        arm(ctx, job)
        LogBus.log("JobEngine: armed '$jobId' ${trig} action=$action")
        return JSONObject()
            .put("ok", true)
            .put("id", jobId)
            .put("armed", true)
            .put("next_fire_at", nextFireAt(job))
    }

    fun cancel(ctx: Context, id: String): JSONObject {
        val jobs = list(ctx)
        val existed = jobs.any { it.id == id }
        jobs.removeAll { it.id == id }
        persist(ctx, jobs)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(firePendingIntent(ctx, id))
        return JSONObject()
            .put("ok", existed)
            .put("cancelled", id)
            .put("note", if (existed) "job removed" else "no such job id")
    }

    fun listJson(ctx: Context): JSONObject {
        val arr = JSONArray()
        list(ctx).forEach { j ->
            arr.put(
                JSONObject()
                    .put("id", j.id).put("label", j.label)
                    .put("trigger", j.trigger)
                    .put("action", j.action)
                    .put("enabled", j.enabled)
                    .put("last_run", j.lastRun)
                    .put("run_count", j.runCount)
                    .put("next_fire_at", nextFireAt(j))
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("count", arr.length())
            .put("jobs", arr)
    }

    /** jobs_run_now: execute a job immediately (test + on-demand). */
    fun runNow(ctx: Context, id: String): JSONObject {
        val job = list(ctx).firstOrNull { it.id == id }
            ?: return JSONObject().put("ok", false).put("error", "no such job id")
        val r = runAction(ctx, job)
        return JSONObject().put("ok", true).put("result", r)
    }

    // ---------------- scheduling ---------------- //

    private fun nextFireAt(job: Job): Long {
        val now = System.currentTimeMillis()
        return if (job.trigger.has("every_minutes")) {
            now + job.trigger.getLong("every_minutes") * 60_000L
        } else {
            val daily = job.trigger.getJSONArray("daily")
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, daily.getInt(0))
                set(java.util.Calendar.MINUTE, daily.getInt(1))
                set(java.util.Calendar.SECOND, 0)
                if (timeInMillis <= now) add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            cal.timeInMillis
        }
    }

    private fun arm(ctx: Context, job: Job) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val at = nextFireAt(job)
        val pi = firePendingIntent(ctx, job.id)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun firePendingIntent(ctx: Context, jobId: String): PendingIntent {
        val intent = Intent(ctx, JobAlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_JOB_ID, jobId)
        return PendingIntent.getBroadcast(
            ctx, jobId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun rearmAll(ctx: Context) {
        list(ctx).filter { it.enabled }.forEach { arm(ctx, it) }
        LogBus.log("JobEngine: rearmAll done")
    }

    // ---------------- execution ---------------- //

    fun runAction(ctx: Context, job: Job): JSONObject {
        var ok = false
        var artifact: String? = null
        var summary = "unknown action '${job.action}'"
        runCatching {
            when (job.action) {
                "screentime_snapshot" -> {
                    val days = job.payload.optInt("days", 1)
                    val r = ScreenTimeArchivist.snapshot(ctx, days)
                    ok = r.getBoolean("ok")
                    if (r.has("archive_path")) artifact = r.getString("archive_path")
                    summary = r.optString("summary", if (ok) "ok" else "failed")
                }
                "notify" -> {
                    val r = NotifySender.send(
                        ctx,
                        job.payload.optString("title", "OmniCompanion job"),
                        job.payload.optString("text", "'${job.label}' fired"),
                        0, "big_text"
                    )
                    ok = r.optBoolean("ok")
                    summary = if (ok) "notification sent" else r.optString("error")
                }
                "none" -> {
                    ok = true
                    summary = "dry run"
                }
            }
        }.onFailure {
            summary = "${it.javaClass.simpleName}: ${it.message}"
        }
        job.lastRun = System.currentTimeMillis()
        job.runCount += 1
        if (job.action != "none") {
            set(ctx, job.id, job.label, job.trigger, job.action, job.payload) // re-arm + store refresh
        } else {
            val jobs = list(ctx)
            jobs.removeAll { it.id == job.id }
            jobs.add(job)
            persist(ctx, jobs)
        }
        val result = JSONObject()
            .put("job_id", job.id)
            .put("label", job.label)
            .put("at", System.currentTimeMillis())
            .put("ok", ok)
            .put("artifact_path", artifact ?: JSONObject.NULL)
            .put("summary", summary)
        record(ctx, result)

        // On-device transparency: a local notification for every job run.
        if (job.payload.optBoolean("notify_on_done", true) && job.action != "notify") {
            runCatching {
                NotifySender.send(
                    ctx, "Job '${job.label}' ${if (ok) "done" else "failed"}",
                    summary, 0, "big_text"
                )
            }
        }
        LogBus.log("JobEngine: ran '${job.id}' → $summary")
        return result
    }
}

/** Chained fire receiver — alarm → run → next alarm scheduled by JobEngine. */
class JobAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != JobEngine.ACTION_FIRE) return
        val jobId = intent.getStringExtra(JobEngine.EXTRA_JOB_ID) ?: return
        val job = JobEngine.list(context).firstOrNull { it.id == jobId } ?: return
        JobEngine.runAction(context, job)
    }
}
