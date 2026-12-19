package com.personal.omnicompanion.core

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.FileInputStream
import java.io.IOException

/**
 * Thin wrapper over the Shizuku AIDL bridge. When the Shizuku manager app is
 * running (ADB or root mode) and the user has granted this app permission,
 * /api/shizuku/exec can run privileged shell commands on the device.
 */
object ShizukuBridge {

    fun binderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun permissionGranted(): Boolean = try {
        binderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission() {
        try {
            Shizuku.requestPermission(0)
        } catch (t: Throwable) {
            LogBus.log("Shizuku permission request failed: ${t.message}")
        }
    }

    data class ExecResult(val stdout: String, val stderr: String, val exitCode: Int)

    /**
     * Runs `sh -c <command>` in the privileged Shizuku server process.
     * Blocks until the command finishes — keep commands non-interactive.
     */
    fun exec(command: String): ExecResult {
        val binder = Shizuku.getBinder()
            ?: throw IllegalStateException("Shizuku binder is not available")
        val service = IShizukuService.Stub.asInterface(binder)
        val process = service.newProcess(arrayOf("sh", "-c", command), null, null)
        try {
            val stdout = readStream(process.inputStream)
            val stderr = readStream(process.errorStream)
            val code = process.waitFor()
            return ExecResult(stdout, stderr, code)
        } finally {
            try { process.destroy() } catch (_: Throwable) {}
        }
    }

    /**
     * Runs a privileged command and returns its raw stdout BYTES — required for
     * binary payloads such as `screencap -p` PNG streams used by the silent
     * screenshot fallback pipeline.
     */
    fun execBytes(command: String): ByteArray? {
        val binder = try {
            Shizuku.getBinder() ?: return null
        } catch (_: Throwable) {
            return null
        }
        val service = IShizukuService.Stub.asInterface(binder)
        val process = try {
            service.newProcess(arrayOf("sh", "-c", command), null, null)
        } catch (_: Throwable) {
            return null
        }
        return try {
            val bytes = readStreamBytes(process.inputStream)
            process.waitFor()
            bytes
        } catch (_: Throwable) {
            null
        } finally {
            try { process.destroy() } catch (_: Throwable) {}
        }
    }

    private fun readStreamBytes(pfd: ParcelFileDescriptor?): ByteArray? = try {
        if (pfd == null) null else {
            val bytes = FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
            pfd.close()
            bytes
        }
    } catch (_: IOException) {
        null
    } catch (_: Throwable) {
        null
    }

    private fun readStream(pfd: ParcelFileDescriptor?): String = try {
        if (pfd == null) "" else {
            val bytes = FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
            pfd.close()
            bytes.decodeToString()
        }
    } catch (_: IOException) {
        ""
    } catch (_: Throwable) {
        ""
    }
}
