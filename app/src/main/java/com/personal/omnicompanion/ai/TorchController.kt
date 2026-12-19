package com.personal.omnicompanion.ai

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.personal.omnicompanion.core.AppLogEngine

/**
 * Hardware flashlight controller (v4.0 Pillar 3).
 *
 * Direct Camera2 torch control — instant (< 50ms, AC-02), no camera UI, no
 * CameraDevice open, no preview surface and therefore no camera lock that
 * would conflict with other apps.
 *
 * Fixes vs. the reference implementation:
 *  1. `cameraIdList[0]` is NOT guaranteed to own a flash unit — the first
 *     lens may be a depth/wide sensor without FLASH_INFO_AVAILABLE. We pick
 *     the first camera that actually reports a flash.
 *  2. The reference kept no torch state, so "toggle" could desynchronise
 *     from hardware reality (e.g. after the torch was killed by the system
 *     when a camera client took over). We register a TorchCallback and
 *     track the authoritative hardware state.
 *  3. setTorchMode failures surface a descriptive reason instead of a bare
 *     boolean.
 */
object TorchController {

    @Volatile
    var torchOn: Boolean = false
        private set

    @Volatile
    private var callbackRegistered = false

    private var appContext: Context? = null

    /** Call once from the foreground service. Idempotent. */
    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        attach(ctx)
    }

    /** Registers the hardware-state tracker. Idempotent. */
    private fun attach(ctx: Context) {
        if (callbackRegistered) return
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(id: String, enabled: Boolean) {
                    torchOn = enabled
                }
            }, null)
            callbackRegistered = true
            AppLogEngine.info("TORCH", "TorchCallback attached — hardware state tracking live")
        } catch (t: Throwable) {
            AppLogEngine.warn("TORCH", "TorchCallback registration failed: ${t.message}")
        }
    }

    /**
     * Toggles (or sets) the flashlight. AC-02: executes in < 50 ms via
     * CameraManager with zero camera locks.
     *
     * @param enabled true = on, false = off, null = invert current state.
     * @return null on success, or a human-readable failure reason.
     */
    fun set(enabled: Boolean? = null): String? {
        val target = enabled ?: !torchOn
        return try {
            val cm = appContext?.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return "camera service unavailable — service not initialised"
            val id = flashCameraId(cm) ?: return "no camera with a flash unit on this device"
            cm.setTorchMode(id, target)
            // setTorchMode returns before the TorchCallback fires; optimistically
            // mirror the request so back-to-back toggles feel instant.
            torchOn = target
            AppLogEngine.info("TORCH", "Flashlight set to $target (camera=$id)")
            null
        } catch (t: Throwable) {
            val reason = "torch failed: ${t.javaClass.simpleName}: ${t.message}"
            AppLogEngine.warn("TORCH", reason)
            reason
        }
    }

    /** First camera that actually reports a physical flash unit. */
    private fun flashCameraId(cm: CameraManager): String? = try {
        cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: cm.cameraIdList.firstOrNull()
    } catch (_: Throwable) {
        null
    }
}
