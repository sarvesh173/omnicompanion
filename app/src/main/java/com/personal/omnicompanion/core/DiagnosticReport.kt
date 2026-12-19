package com.personal.omnicompanion.core

import android.content.Context
import android.os.Build
import java.io.File

/**
 * v6.1.1 — user-shareable diagnostic report.
 *
 * The app already persists every uncaught exception to files/crash.log, but a
 * phone-only user had no way to hand that stacktrace to anyone. This object
 * bundles everything needed to diagnose a crash over WhatsApp / Telegram /
 * email into ONE plain-text blob:
 *
 *   - environment header (device, Android, app version, uptime)
 *   - the last crash stacktrace (crash.log) and the one before it (crash.prev.log)
 *   - the tail of the AppLogEngine ring buffer (the last events BEFORE the crash)
 *
 * Capped at a sane size so no share-sheet chokes on it.
 */
object DiagnosticReport {

    private const val MAX_LOG_EVENTS = 80
    private const val MAX_CHARS = 100_000

    fun build(context: Context): String {
        val sb = StringBuilder()
        sb.appendLine("=== OmniCompanion diagnostic report ===")
        sb.appendLine("generated: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
        sb.appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        sb.appendLine("app: ${BuildInfo.appVersion} (versionCode ${BuildInfo.versionCode})")
        sb.appendLine()

        // ---- Last crash ----
        val crash = AppLogEngine.lastCrash()
        if (crash != null) {
            sb.appendLine("---- LAST CRASH (crash.log) ----")
            sb.append(crash.take(40_000))
            sb.appendLine()
        } else {
            sb.appendLine("---- no crash recorded in crash.log ----")
        }

        // ---- The crash before that, if any ----
        runCatching {
            val prev = File(context.filesDir, "crash.prev.log")
            if (prev.exists()) {
                val text = prev.readText()
                if (text.isNotBlank()) {
                    sb.appendLine()
                    sb.appendLine("---- CRASH BEFORE THAT (crash.prev.log) ----")
                    sb.append(text.take(40_000))
                    sb.appendLine()
                }
            }
        }

        // ---- Last buffered events ----
        runCatching {
            val events = AppLogEngine.snapshot().takeLast(MAX_LOG_EVENTS)
            if (events.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("---- LAST ${events.size} LOG EVENTS ----")
                events.forEach { e ->
                    val lvl = when (e.severity) {
                        AppLogEngine.Severity.INFO -> "I"
                        AppLogEngine.Severity.WARN -> "W"
                        AppLogEngine.Severity.ERROR -> "E"
                    }
                    sb.appendLine("[$lvl/${e.tag}] ${e.message}")
                }
            }
        }

        return sb.toString().take(MAX_CHARS)
    }
}

/** Tiny indirection so core never needs to import the generated BuildConfig directly. */
internal object BuildInfo {
    val appVersion: String get() = com.personal.omnicompanion.BuildConfig.VERSION_NAME
    val versionCode: Int get() = com.personal.omnicompanion.BuildConfig.VERSION_CODE
}
