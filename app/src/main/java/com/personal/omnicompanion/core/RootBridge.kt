package com.personal.omnicompanion.core

import android.content.Context
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

object RootBridge {

    data class Status(
        val suPath: String?,
        val magiskApp: Boolean,
        val magiskBinary: Boolean,
        val granted: Boolean,
        val manager: String? = null,
        val suVersion: String? = null
    )

    @Volatile
    private var cached: Status? = null

    @Volatile
    private var cachedSuPath: String? = null

    @Volatile
    private var suPathProbed = false

    private val managers = mapOf(
        "com.topjohnwu.magisk" to "Magisk",
        "io.github.vvb2060.magisk" to "Magisk Alpha",
        "io.github.huskydg.magisk" to "Kitsune Mask",
        "me.weishu.kernelsu" to "KernelSU",
        "com.rifsxd.ksunext" to "KernelSU Next",
        "com.sukisu.ultra" to "SukiSU",
        "com.sukisu.ultra.pr" to "SukiSU",
        "com.sukisu.nova" to "SukiSU Nova",
        "com.sukisu.nova.pr" to "SukiSU Nova",
        "me.bmax.apatch" to "APatch",
        "me.yuki.fina" to "FinaSU"
    )

    private fun findSuPath(): String? {
        try {
            val p = ProcessBuilder("which", "su").start()
            if (p.waitFor(2, TimeUnit.SECONDS)) {
                val out = p.inputStream.bufferedReader().readText().trim()
                    .lineSequence().firstOrNull { it.isNotBlank() }
                if (!out.isNullOrBlank() && File(out).canExecute()) return out
            } else p.destroy()
        } catch (_: Throwable) {
        }
        val candidates = listOf(
            "/product/bin/su", "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/su/bin/su", "/debug_ramdisk/su", "/system/bin/kp", "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su", "/data/adb/apd/bin/su", "/data/adb/magisk/su"
        )
        for (c in candidates) {
            val f = File(c)
            if (f.exists() && f.isFile && f.canExecute()) {
                try {
                    val p = ProcessBuilder(c, "-c", "id -u").start()
                    if (p.waitFor(2, TimeUnit.SECONDS)) {
                        val out = p.inputStream.bufferedReader().readText().trim()
                        if (out == "0") return c
                    } else p.destroy()
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    fun invalidate() {
        cached = null
        cachedSuPath = null
        suPathProbed = false
    }

    private fun suVersion(suPath: String?): String? {
        if (suPath == null) return null
        for (arg in listOf("-v", "--version")) {
            try {
                val p = ProcessBuilder(suPath, arg).start()
                if (p.waitFor(2, TimeUnit.SECONDS)) {
                    val line = p.inputStream.bufferedReader().readText().lineSequence().firstOrNull { it.isNotBlank() }
                    if (!line.isNullOrBlank()) return line.trim()
                } else p.destroy()
            } catch (_: Throwable) {
            }
        }
        for (prop in listOf("ro.kernelsu.version", "ro.magisk.version")) {
            try {
                val p = ProcessBuilder("getprop", prop).start()
                if (p.waitFor(2, TimeUnit.SECONDS)) {
                    val out = p.inputStream.bufferedReader().readText().trim()
                    if (out.isNotBlank()) return out
                } else p.destroy()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    fun detect(ctx: Context, probeGranted: Boolean = true): Status {
        cached?.let { return it }
        val suPath = if (suPathProbed) cachedSuPath
        else findSuPath().also { cachedSuPath = it; suPathProbed = true }
        val installed = try {
            managers.keys.filter { pkg ->
                try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Throwable) { false }
            }
        } catch (_: Throwable) { emptyList() }
        val manager = installed.mapNotNull { managers[it] }.firstOrNull()
        val magiskApp = installed.isNotEmpty()
        val magiskBinary = listOf("/data/adb/magisk", "/data/adb/ksu", "/data/adb/ap")
            .any { File(it).exists() }
        val grantedVal = probeGranted && suPath != null && granted()
        val status = Status(
            suPath,
            magiskApp,
            magiskBinary,
            grantedVal,
            manager,
            suVersion(suPath)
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