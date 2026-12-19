package com.personal.omnicompanion.core

import android.content.Context
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Stdlib-only `su` bridge (no libsu): detect Magisk/root, probe grant via
 * `id -u`, run commands via `ProcessBuilder(su, -c, cmd)` with timeouts.
 */
object RootBridge {

    data class Status(
        val suPath: String?,
        val magiskApp: Boolean,
        val magiskBinary: Boolean,
        val granted: Boolean
    )

    @Volatile
    private var cached: Status? = null

    @Volatile
    private var cachedSuPath: String? = null

    @Volatile
    private var suPathProbed = false

    private fun findSuPath(): String? {
        try {
            val p = ProcessBuilder("which", "su").start()
            if (p.waitFor(2, TimeUnit.SECONDS)) {
                val out = p.inputStream.bufferedReader().readText().trim()
                    .lineSequence().firstOrNull { it.isNotBlank() }
                if (!out.isNullOrBlank()) return out
            } else p.destroy()
        } catch (_: Throwable) {
        }
        return listOf("/data/adb/magisk", "/system/bin/su", "/system/xbin/su", "/sbin/su")
            .firstOrNull { File(it).exists() }
    }

    fun detect(ctx: Context, probeGranted: Boolean = true): Status {
        cached?.let { return it }
        val suPath = if (suPathProbed) cachedSuPath
            else findSuPath().also { cachedSuPath = it; suPathProbed = true }
        val magiskApp = try {
            ctx.packageManager.getPackageInfo("com.topjohnwu.magisk", 0)
            true
        } catch (_: Throwable) {
            false
        }
        val status = Status(
            suPath,
            magiskApp,
            File("/data/adb/magisk").exists(),
            probeGranted && suPath != null && granted()
        )
        if (!probeGranted) return status
        synchronized(this) {
            if (cached == null) cached = status
            return cached!!
        }
    }

    fun granted(): Boolean = try {
        val r = exec("id -u", 3000)
        r.exitCode == 0 && r.stdout.trim() == "0"
    } catch (_: Throwable) {
        false
    }

    fun exec(command: String, timeoutMs: Int = 10_000): ShizukuBridge.ExecResult {
        val su = cached?.suPath ?: findSuPath()
            ?: return ShizukuBridge.ExecResult("", "su not found", -1)
        val process = try {
            ProcessBuilder(su, "-c", command).start()
        } catch (t: Throwable) {
            return ShizukuBridge.ExecResult("", t.message ?: "su exec failed", -1)
        }
        val out = StringBuilder()
        val err = StringBuilder()
        fun reader(stream: InputStream, sink: StringBuilder) = Thread {
            try {
                stream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        synchronized(sink) { sink.append(line).append("\n") }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val tOut = reader(process.inputStream, out).apply { isDaemon = true }
        val tErr = reader(process.errorStream, err).apply { isDaemon = true }
        tOut.start(); tErr.start()
        val done = process.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        if (!done) {
            try { process.destroy() } catch (_: Throwable) {}
            try { tOut.join(500); tErr.join(500) } catch (_: Throwable) {}
            return ShizukuBridge.ExecResult("", "su timeout", -2)
        }
        try { tOut.join(2000); tErr.join(2000) } catch (_: Throwable) {}
        return ShizukuBridge.ExecResult(synchronized(out) { out.toString() }, synchronized(err) { err.toString() }, process.exitValue())
    }

    fun ensureAccessibility(): Boolean = try {
        // Guard: skip the append when our service is already listed (BootReceiver
        // rearm would otherwise duplicate the entry on every boot).
        val comp = "com.personal.omnicompanion/.service.AutomationAccessibilityService"
        val cur = exec("settings get secure enabled_accessibility_services").stdout.trim()
        val base = cur.takeIf { it.isNotBlank() && it != "null" } ?: ""
        if (!base.split(':').contains(comp)) {
            val joined = if (base.isEmpty()) comp else "$base:$comp"
            exec("settings put secure enabled_accessibility_services \"$joined\"")
        }
        exec("settings put secure accessibility_enabled 1")
        val ok = exec("settings get secure enabled_accessibility_services")
            .stdout.contains("com.personal.omnicompanion")
        LogBus.log("RootBridge.ensureAccessibility: $ok")
        ok
    } catch (t: Throwable) {
        LogBus.log("RootBridge.ensureAccessibility failed: ${t.message}")
        false
    }
}
