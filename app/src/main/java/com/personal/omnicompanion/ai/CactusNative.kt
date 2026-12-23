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
    external fun nativeInit(system: String, toolsJson: String, indexPath: String): Int
    external fun nativeComplete(prompt: String, maxTokens: Int): String?
    external fun nativeLastError(): String
    external fun nativeVersion(): String

    fun loadFromFile(file: File): Int = try {
        nativeLoad(file.readBytes())
    } catch (t: Throwable) {
        -1
    }

    fun initDefault(): Int = nativeInit("", "[]", "")

    fun completeText(prompt: String, maxTokens: Int): String? {
        val r = nativeComplete(prompt, maxTokens)
        if (r == null) {
            try { nativeLastError() } catch (_: Throwable) {}
        }
        return r
    }
}
