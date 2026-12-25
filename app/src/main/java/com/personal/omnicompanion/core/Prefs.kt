package com.personal.omnicompanion.core

import android.content.Context

/**
 * Tiny typed wrapper over the "omni_prefs" SharedPreferences store
 * (ARCHITECTURE.md §2.2). Holds persistent one-shot flags so the
 * SuperGrant / runtime-permission gate fires exactly once per install.
 */
object Prefs {

    const val PREFS = "omni_prefs"

    private const val KEY_BATCH_PROMPTED = "batch_permissions_prompted"
    private const val KEY_ROOT_AUTO_ENABLE = "root_auto_enable"
    private const val KEY_SERVER_PORT = "server_port"
    private const val KEY_AUTO_START = "auto_start_enabled"

    private fun store(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** True once the runtime-permission batch dialog has been shown for this install. */
    fun batchPermissionsPrompted(ctx: Context): Boolean =
        store(ctx).getBoolean(KEY_BATCH_PROMPTED, false)

    /** Marks the batch as prompted — commits synchronously so the flag survives an immediate process death. */
    fun setBatchPermissionsPrompted(ctx: Context) {
        store(ctx).edit().putBoolean(KEY_BATCH_PROMPTED, true).commit()
    }

    /** Opt-in: allow root (su) backend for privileged ops + boot-time accessibility re-enable. */
    fun rootAutoEnable(ctx: Context): Boolean =
        store(ctx).getBoolean(KEY_ROOT_AUTO_ENABLE, false)

    fun setRootAutoEnable(ctx: Context, enabled: Boolean) {
        store(ctx).edit().putBoolean(KEY_ROOT_AUTO_ENABLE, enabled).commit()
    }

    /** Per-device server port (0 = unset). Stable across restarts for this install. */
    fun serverPort(ctx: Context): Int = store(ctx).getInt(KEY_SERVER_PORT, 0)

    fun setServerPort(ctx: Context, port: Int) {
        store(ctx).edit().putInt(KEY_SERVER_PORT, port).commit()
    }

    /** Auto-launch on boot/update. Default OFF — service never resurrects unattended. */
    fun autoStartEnabled(ctx: Context): Boolean =
        store(ctx).getBoolean(KEY_AUTO_START, false)

    fun setAutoStartEnabled(ctx: Context, enabled: Boolean) {
        store(ctx).edit().putBoolean(KEY_AUTO_START, enabled).commit()
    }
}
