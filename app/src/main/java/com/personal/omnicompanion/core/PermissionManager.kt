package com.personal.omnicompanion.core

import android.content.Context
import androidx.activity.result.ActivityResultLauncher

/**
 * One-tap SuperGrant engine (PERMISSIONS_MATRIX.md §4) plus the once-per-
 * install auto-request gate that drives the v6.0 runtime permission flow.
 *
 * [superGrant] is BLOCKING — callers MUST run it on Dispatchers.IO and
 * surface [onProgress] on the main thread.
 */
object PermissionManager {

    /** Process-wide one-shot guard for the initial permission check. */
    object PermissionStateGate {
        @Volatile
        var hasRunInitialCheck: Boolean = false

        @Volatile
        var isRequestInProgress: Boolean = false
    }

    private val gateLock = Any()
    private val superGrantLock = Any()

    /**
     * Developer-permission extras that `pm grant` can hand out from shell uid
     * (Shizuku ADB mode) beyond the dangerous runtime batch. The v6.4 A→Z
     * tier: every shell-held signature permission — SuperGrant requests them
     * all and tolerates the ones the device refuses.
     */
    private val PM_GRANT_EXTRAS = listOf(
        "android.permission.WRITE_SETTINGS",
        "android.permission.WRITE_SECURE_SETTINGS",
        "android.permission.READ_LOGS",
        "android.permission.DUMP",
        "android.permission.BATTERY_STATS",
        "android.permission.SET_TIME",
        "android.permission.SET_TIME_ZONE",
        "android.permission.REBOOT",
        "android.permission.CHANGE_CONFIGURATION",
        "android.permission.FORCE_STOP_PACKAGES",
        "android.permission.USE_FULL_SCREEN_INTENT",
        "android.permission.MANAGE_MEDIA",
        "android.permission.SMS_FINANCIAL_TRANSACTIONS",
        "android.permission.MODIFY_PHONE_STATE"
    )

    /**
     * Special-access shell commands in PERMISSIONS_MATRIX.md §3 order
     * (notification listener FIRST). Row 7 (Write Settings) is covered by the
     * pm-grant loop; rows 1, 2, 11 are `settings put secure`, row 3 `ime`,
     * row 4 `dpm`, row 10 `dumpsys`, rows 5, 6, 8, 9 `appops … allow`.
     */
    private class SpecialCommand(val label: String, val command: String)

    private val SPECIAL_GRANT_COMMANDS = listOf(
        SpecialCommand(
            "notification listener secure write",
            "settings put secure enabled_notification_listeners \"\$(settings get secure enabled_notification_listeners),com.personal.omnicompanion/.service.NotificationStreamService\""
        ),
        SpecialCommand(
            "accessibility service secure write",
            "settings put secure enabled_accessibility_services \"\$(settings get secure enabled_accessibility_services),com.personal.omnicompanion/.service.AutomationAccessibilityService\""
        ),
        SpecialCommand(
            "accessibility master switch",
            "settings put secure accessibility_enabled 1"
        ),
        SpecialCommand(
            "ime enable",
            "ime enable com.personal.omnicompanion/.service.CompanionInputMethodService"
        ),
        SpecialCommand(
            "device admin activation",
            "dpm set-active-admin com.personal.omnicompanion/.receiver.CompanionDeviceAdminReceiver"
        ),
        SpecialCommand(
            "all-files access appop",
            "appops set com.personal.omnicompanion MANAGE_EXTERNAL_STORAGE allow"
        ),
        SpecialCommand(
            "overlay appop",
            "appops set com.personal.omnicompanion SYSTEM_ALERT_WINDOW allow"
        ),
        SpecialCommand(
            "usage-stats appop",
            "appops set com.personal.omnicompanion PACKAGE_USAGE_STATS allow"
        ),
        SpecialCommand(
            "exact-alarm appop",
            "appops set com.personal.omnicompanion SCHEDULE_EXACT_ALARM allow"
        ),
        SpecialCommand("battery-optimization whitelist", "dumpsys deviceidle whitelist +com.personal.omnicompanion"),
        SpecialCommand(
            "DND policy access",
            "settings put secure notification_policy_access_granted 1"
        ),
        // ── v6.4 A→Z: the special-app-access rows from the user's screenshots ──
        SpecialCommand(
            "media-management appop",
            "appops set com.personal.omnicompanion MANAGE_MEDIA allow"
        ),
        SpecialCommand(
            "full-screen-intent appop",
            "appops set com.personal.omnicompanion USE_FULL_SCREEN_INTENT allow"
        ),
        SpecialCommand(
            "install-unknown-apps appop",
            "appops set com.personal.omnicompanion REQUEST_INSTALL_PACKAGES allow"
        ),
        SpecialCommand(
            "unrestricted-data appop",
            "appops set com.personal.omnicompanion RUN_IN_BACKGROUND allow"
        ),
        SpecialCommand(
            "unrestricted-data (any) appop",
            "appops set com.personal.omnicompanion RUN_ANY_IN_BACKGROUND allow"
        ),
        SpecialCommand(
            "turn-screen-on appop",
            "appops set com.personal.omnicompanion TURN_SCREEN_ON allow"
        ),
        SpecialCommand(
            "wi-fi-control appop (AOSP name)",
            "appops set com.personal.omnicompanion CHANGE_WIFI_STATE allow"
        ),
        SpecialCommand(
            "wi-fi-control appop (alt name)",
            "appops set com.personal.omnicompanion WIFI_CHANGE allow"
        ),
        SpecialCommand(
            "VR helper listener registration",
            "settings put secure enabled_vr_listeners \"\$(settings get secure enabled_vr_listeners),com.personal.omnicompanion/.service.VrModeListenerService\""
        ),
        SpecialCommand(
            "premium-SMS appop",
            "appops set com.personal.omnicompanion SEND_SMS allow"
        )
    )

    /**
     * True exactly once per install: never prompted, no request currently in
     * flight and the initial check has not already run.
     */
    fun canAutoRequest(ctx: Context): Boolean = synchronized(gateLock) {
        val allowed = !Prefs.batchPermissionsPrompted(ctx) &&
                !PermissionStateGate.isRequestInProgress &&
                !PermissionStateGate.hasRunInitialCheck
        PermissionStateGate.hasRunInitialCheck = true
        allowed
    }

    /**
     * Fires the runtime batch (main + background split exactly as v4.0
     * MainActivity does: the main dialog goes out here, the background
     * follow-up is chained by the caller's launcher callback). Marks
     * [Prefs] and the [PermissionStateGate] around the launch.
     */
    fun requestRuntimeBatch(ctx: Context, launcher: ActivityResultLauncher<Array<String>>) {
        synchronized(gateLock) {
            if (PermissionStateGate.isRequestInProgress) {
                AppLogEngine.warn("PERM", "Runtime permission request already in progress — ignored")
                return
            }
            PermissionStateGate.isRequestInProgress = true
        }
        try {
            Prefs.setBatchPermissionsPrompted(ctx)
            val pending = PermissionRegistry.mainBatch.filter { !PermissionRegistry.granted(ctx, it) }
            if (pending.isEmpty()) {
                AppLogEngine.info(
                    "PERM",
                    "Runtime batch: all ${PermissionRegistry.mainBatch.size} main permissions already granted — no dialog"
                )
            } else {
                AppLogEngine.info(
                    "PERM",
                    "Runtime batch dialog: requesting " + pending.size + "/" + PermissionRegistry.mainBatch.size + " permissions"
                )
                launcher.launch(pending.toTypedArray())
            }
        } finally {
            synchronized(gateLock) { PermissionStateGate.isRequestInProgress = false }
        }
    }

    /**
     * Shizuku SuperGrant — BLOCKING privileged pass per PERMISSIONS_MATRIX.md §4:
     * (a) `pm grant` loop over every declared dangerous permission plus the
     * pm-grantable extras, tolerating failures; (b) special-access grants via
     * appops / settings put secure / ime / dpm / dumpsys exactly as §3 lists
     * them; (c) recompute and return the "X/Y granted" summary.
     *
     * Thread-safety: the whole pass runs under an internal monitor.
     */
    fun superGrant(ctx: Context, onProgress: (String) -> Unit): String = synchronized(superGrantLock) {
        fun step(msg: String) {
            AppLogEngine.info("PERM", msg)
            onProgress(msg)
        }

        fun skip(msg: String) {
            AppLogEngine.warn("PERM", msg)
            onProgress(msg)
        }

        val rootReady = try {
            Prefs.rootAutoEnable(ctx) && RootBridge.granted()
        } catch (_: Throwable) {
            false
        }
        step("SuperGrant started — ${if (rootReady) "root (su)" else "Shizuku"} privileged pass")

        val shizukuReady = try {
            ShizukuBridge.permissionGranted()
        } catch (_: Throwable) {
            false
        }

        if (!shizukuReady && !rootReady) {
            skip("Shizuku/root not available/authorized — privileged grants skipped; grant access and retry")
        } else {
            // (a) pm-grant loop — every declared dangerous permission + extras, failures tolerated.
            val pmTargets = PermissionRegistry.runtimeBatch + PM_GRANT_EXTRAS
            step("pm grant pass: ${pmTargets.size} permission(s)")
            for (perm in pmTargets) {
                val short = perm.removePrefix("android.permission.")
                try {
                    val result = if (rootReady) RootBridge.exec("pm grant ${Constants.PACKAGE} $perm")
                        else ShizukuBridge.exec("pm grant ${Constants.PACKAGE} $perm")
                    if (result.exitCode == 0) step("pm grant $short — ok")
                    else step("pm grant $short — exit ${result.exitCode} (skipped)")
                } catch (t: Throwable) {
                    skip("pm grant $short — failed: ${t.message}")
                }
            }

            // (b) special-access commands, matrix order 1 → 11.
            val totalCommands = SPECIAL_GRANT_COMMANDS.size
            SPECIAL_GRANT_COMMANDS.forEachIndexed { index, spec ->
                try {
                    val result = if (rootReady) RootBridge.exec(spec.command) else ShizukuBridge.exec(spec.command)
                    step("special ${index + 1}/$totalCommands — ${spec.label} (exit ${result.exitCode})")
                } catch (t: Throwable) {
                    skip("special ${index + 1}/$totalCommands — ${spec.label} failed: ${t.message}")
                }
            }
        }

        // (c) Recompute the aggregate score over runtime batch + special access.
        val (granted, total) = PermissionRegistry.grantedCount(ctx)
        val summary = "$granted/$total granted"
        step("SuperGrant finished — $summary")
        summary
    }

    /**
     * Explicit opt-in: switch the active IME to OmniCompanion's virtual
     * keyboard. Only call from an explicit user action — never during
     * SuperGrant, since that would hijack the user's keyboard.
     */
    fun setCompanionIme(ctx: Context): String {
        val command = "ime set com.personal.omnicompanion/.service.CompanionInputMethodService"
        val rootReady = try { Prefs.rootAutoEnable(ctx) && RootBridge.granted() } catch (_: Throwable) { false }
        return try {
            val result = if (rootReady) RootBridge.exec(command) else ShizukuBridge.exec(command)
            "ime set exit ${result.exitCode}"
        } catch (t: Throwable) {
            "ime set failed: ${t.message}"
        }
    }
}
