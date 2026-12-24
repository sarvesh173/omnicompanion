package com.personal.omnicompanion.ai

import java.io.File

object CactusNative {
    var available: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("omni_cactus")
            available = true
        } catch (e: UnsatisfiedLinkError) {
            available = false
        }
    }

    external fun nativeLoad(modelBytes: ByteArray): Int
    external fun nativeLoadPath(path: String): Int
    external fun nativeInit(system: String, toolsJson: String, indexPath: String): Int
    external fun nativeComplete(prompt: String, maxTokens: Int): String?
    external fun nativeLastError(): String
    external fun nativeVersion(): String

    fun loadFromFile(file: File): Int {
        // Prefer mmap path (no 35MB heap copy); fall back to ByteArray overload.
        try {
            val rc = nativeLoadPath(file.absolutePath)
            if (rc == 0) return rc
        } catch (_: Throwable) {
        }
        return try {
            nativeLoad(file.readBytes())
        } catch (t: Throwable) {
            -1
        }
    }

    fun initDefault(): Int = nativeInit("", "[]", "")

    fun completeText(prompt: String, maxTokens: Int): String? {
        val r = nativeComplete(prompt, maxTokens)
        if (r == null) {
            val err = try { nativeLastError() } catch (_: Throwable) { "" }
            if (err.isNotBlank()) return "ERROR: $err"
        }
        return r
    }
}
