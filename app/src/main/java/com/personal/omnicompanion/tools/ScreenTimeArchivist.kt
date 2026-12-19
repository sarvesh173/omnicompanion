package com.personal.omnicompanion.tools

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import com.personal.omnicompanion.core.LogBus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * v6.5.0 — screen-time history archivist (MCP screentime_*).
 *
 * Android keeps usage history only for a short window (~7–10 days on many
 * builds) and then silently discards it. This archivist snapshots per-app
 * foreground time into dated JSON files and packs them into a zip the agent
 * can pull (jobs + this action = the user's "proper screen time" archive).
 *
 * Permission: PACKAGE_USAGE_STATS (special app access, already declared —
 * the app already probes this appop in PermissionRegistry row 8).
 */
object ScreenTimeArchivist {

    fun hasUsageAccess(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun requestAccess(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /**
     * Aggregate per-app foreground milliseconds over the last [days] days
     * (UsageEvents ACTIVITY_RESUMED/PAUSED pairs — the honest foreground
     * measure, not UsageStatsManager.queryUsageStats' inflated numbers),
     * write snapshot-<stamp>.json and rebuild screentime-archive.zip.
     */
    fun snapshot(ctx: Context, days: Int): JSONObject {
        if (!hasUsageAccess(ctx)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Usage access not granted — screentime_request_access opens the grant screen")
        }
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val from = now - days * 86_400_000L

        val events = usm.queryEvents(from, now)
        var lastForeground: String? = null
        var lastEnter = 0L
        val perAppMs = HashMap<String, Long>()
        val ev = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            when (ev.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED,
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    lastForeground?.let { pkg ->
                        perAppMs[pkg] = (perAppMs[pkg] ?: 0L) + (ev.timeStamp - lastEnter)
                    }
                    lastForeground = ev.packageName
                    lastEnter = ev.timeStamp
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED,
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    lastForeground?.let { pkg ->
                        perAppMs[pkg] = (perAppMs[pkg] ?: 0L) + (ev.timeStamp - lastEnter)
                    }
                    lastForeground = null
                }
            }
        }
        lastForeground?.let { pkg ->
            perAppMs[pkg] = (perAppMs[pkg] ?: 0L) + (now - lastEnter)
        }

        val apps = JSONArray()
        perAppMs.entries.sortedByDescending { it.value }.forEach { (pkg, ms) ->
            apps.put(JSONObject().put("package", pkg).put("foreground_ms", ms))
        }
        val doc = JSONObject()
            .put("generated_at", now)
            .put("window_days", days)
            .put("total_ms", perAppMs.values.sum())
            .put("apps", apps)

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val dir = File(ctx.filesDir, "screentime").apply { mkdirs() }
        File(dir, "snapshot-$stamp.json").writeText(doc.toString(2))
        val zip = File(dir, "screentime-archive.zip")
        ZipOutputStream(FileOutputStream(zip)).use { zos ->
            dir.listFiles { f -> f.name.startsWith("snapshot-") && f.name.endsWith(".json") }
                ?.sortedBy { it.name }
                ?.forEach { f ->
                    zos.putNextEntry(ZipEntry("screentime/${f.name}"))
                    zos.write(f.readBytes())
                    zos.closeEntry()
                }
        }
        LogBus.log("ScreenTimeArchivist: snapshot $stamp (${perAppMs.size} apps)")
        return JSONObject()
            .put("ok", true)
            .put("archive_path", zip.absolutePath)
            .put("snapshots",
                dir.listFiles { f -> f.name.startsWith("snapshot-") }?.size ?: 0)
            .put("summary", "${perAppMs.size} apps, total ${doc.getLong("total_ms") / 60000} min ($days d)")
    }

    /** screentime_latest: the most recent snapshot JSON (no re-query). */
    fun latest(ctx: Context): JSONObject {
        val dir = File(ctx.filesDir, "screentime")
        val f = dir.listFiles { x -> x.name.startsWith("snapshot-") }
            ?.maxByOrNull { it.name }
        return if (f != null) {
            JSONObject().put("ok", true).put("snapshot", JSONObject(f.readText()))
        } else {
            JSONObject().put("ok", false).put("error", "no snapshot yet — run screentime_snapshot")
        }
    }

    /** screentime_archive_info: zip path/size/count for the agent pull. */
    fun archiveInfo(ctx: Context): JSONObject {
        val zip = File(File(ctx.filesDir, "screentime"), "screentime-archive.zip")
        return JSONObject()
            .put("ok", true)
            .put("archive_path", zip.absolutePath)
            .put("exists", zip.exists())
            .put("bytes", if (zip.exists()) zip.length() else 0)
            .put("usage_access", hasUsageAccess(ctx))
    }
}
