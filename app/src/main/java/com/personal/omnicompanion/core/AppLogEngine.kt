package com.personal.omnicompanion.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated real-time log & crash engine (v2/v3.1 spec).
 *
 * - High-capacity circular in-memory buffer retaining the last 500 log events
 *   with timestamp, severity and tag.
 * - UncaughtExceptionHandler integration: full stacktraces are persisted to
 *   files/crash.log and pushed onto the live bus so the next launch can show
 *   exactly why the app died.
 * - Captures HTTP requests, gesture executions and Shizuku shell commands.
 */
object AppLogEngine {

    enum class Severity { INFO, WARN, ERROR }

    data class Event(
        val timeMs: Long,
        val severity: Severity,
        val tag: String,
        val message: String
    )

    const val CAPACITY = 500

    private val _flow = MutableSharedFlow<String>(
        replay = 120,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val flow: SharedFlow<String> = _flow

    private val buffer = ArrayDeque<Event>(CAPACITY)

    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastCrashReport: String? = null

    // ------------------------------------------------------------------ //
    // Public logging API
    // ------------------------------------------------------------------ //

    fun info(tag: String, msg: String) = append(Severity.INFO, tag, msg)
    fun warn(tag: String, msg: String) = append(Severity.WARN, tag, msg)
    fun error(tag: String, msg: String) = append(Severity.ERROR, tag, msg)

    /** Snapshot of the retained ring buffer (oldest first). */
    fun snapshot(): List<Event> = synchronized(buffer) { buffer.toList() }

    /** Wipe the in-memory buffer (crash.log on disk is untouched). */
    fun clear() {
        synchronized(buffer) { buffer.clear() }
        append(Severity.INFO, "LOG", "Log buffer cleared")
    }

    /** Raw stacktrace of the previous crash, or null. */
    fun lastCrash(): String? = lastCrashReport

    // ------------------------------------------------------------------ //
    // Bootstrap + crash capture
    // ------------------------------------------------------------------ //

    fun install(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext

        // Load any previous crash report for /api/logs/crash + the UI.
        lastCrashReport = try {
            val f = crashFile()
            if (f.exists()) f.readText() else null
        } catch (_: Throwable) {
            null
        }

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrashReport(throwable)
            } catch (_: Throwable) {
                // never let the crash handler itself throw
            }
            previous?.uncaughtException(thread, throwable)
        }

        append(Severity.INFO, "SYS", "AppLogEngine installed — crash interception active")
        if (lastCrashReport != null) {
            append(Severity.ERROR, "SYS", "Previous crash detected — see /api/logs/crash or the Logs screen")
        }
    }

    private fun writeCrashReport(throwable: Throwable) {
        val ctx = appContext ?: return
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val report = buildString {
            appendLine("=== OmniCompanion crash @ $stamp ===")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("App: ${com.personal.omnicompanion.BuildConfig.VERSION_NAME} (code ${com.personal.omnicompanion.BuildConfig.VERSION_CODE})")
            appendLine("Thread: ${Thread.currentThread().name}")
            appendLine()
            appendLine(android.util.Log.getStackTraceString(throwable))
        }
        try {
            val f = crashFile()
            // Keep the single most recent crash; rotate the old one for reference.
            if (f.exists()) {
                val rotated = File(ctx.filesDir, "crash.prev.log")
                rotated.delete()
                f.renameTo(rotated)
            }
            f.writeText(report)
        } catch (_: Throwable) {
        }
        // v6.1.2: ALSO publish the report to the PUBLIC Downloads folder via
        // MediaStore (no runtime permission needed on API 29+), so a phone-only
        // user can open Downloads in ANY file manager and share the stacktrace
        // even when the app dies before showing any UI.
        exportToDownloads(ctx, report)
        append(Severity.ERROR, "CRASH", "Uncaught exception: ${throwable.javaClass.simpleName}: ${throwable.message}")
    }

    /**
     * v6.1.2 diagnostic channel: writes the crash report (stacktrace + the
     * last ring-buffer events) into Downloads/OmniCompanion-crash-report.txt.
     * MediaStore.Downloads inserts by the app itself need NO permission on
     * Android 10+; on older devices this is a silent no-op.
     */
    private fun exportToDownloads(ctx: Context, crashSection: String) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val events = synchronized(buffer) { buffer.toList() }.takeLast(40)
            val full = buildString {
                appendLine("=== OmniCompanion crash report (v${com.personal.omnicompanion.BuildConfig.VERSION_NAME}) ===")
                appendLine("NOTE: this file was written automatically at the moment the app crashed.")
                appendLine("You can share this file (WhatsApp / email / cloud drive) to get the bug fixed.")
                appendLine()
                appendLine("---- CRASH STACKTRACE ----")
                appendLine(crashSection)
                appendLine()
                appendLine("---- LAST ${events.size} LOG EVENTS BEFORE THE CRASH ----")
                events.forEach { e ->
                    val lvl = when (e.severity) {
                        Severity.INFO -> "I"; Severity.WARN -> "W"; Severity.ERROR -> "E"
                    }
                    appendLine("[$lvl/${e.tag}] ${e.message}")
                }
            }
            val resolver = ctx.contentResolver
            val name = "OmniCompanion-crash-report.txt"
            // Exactly one report file — drop any previous export first.
            runCatching {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                    arrayOf(name)
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            runCatching {
                resolver.openOutputStream(uri)?.use { it.write(full.toByteArray(Charsets.UTF_8)) }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            append(Severity.INFO, "SYS", "Crash report exported to Downloads/OmniCompanion-crash-report.txt")
        } catch (_: Throwable) {
            // The crash handler itself must never throw.
        }
    }

    private fun crashFile(): File {
        val ctx = appContext!!
        return File(ctx.filesDir, "crash.log")
    }

    // ------------------------------------------------------------------ //
    // Internals
    // ------------------------------------------------------------------ //

    private fun append(severity: Severity, tag: String, msg: String) {
        val event = Event(System.currentTimeMillis(), severity, tag, msg)
        synchronized(buffer) {
            buffer.addLast(event)
            while (buffer.size > CAPACITY) buffer.removeFirst()
        }
        val prefix = when (severity) {
            Severity.INFO -> "I"
            Severity.WARN -> "W"
            Severity.ERROR -> "E"
        }
        val line = "${fmt.format(Date(event.timeMs))} $prefix/$tag: $msg"
        when (severity) {
            Severity.INFO -> Log.d("OmniCompanion", "[$tag] $msg")
            Severity.WARN -> Log.w("OmniCompanion", "[$tag] $msg")
            Severity.ERROR -> Log.e("OmniCompanion", "[$tag] $msg")
        }
        _flow.tryEmit(line)
    }
}

/**
 * Legacy facade kept so every v1 call-site (LogBus.log(...)) keeps working;
 * all traffic is now routed through [AppLogEngine] with severity support.
 */
object LogBus {
    @JvmStatic
    fun log(msg: String) = AppLogEngine.info("CORE", msg)
}
