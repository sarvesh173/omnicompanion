package com.personal.omnicompanion.core

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver
import com.personal.omnicompanion.service.NotificationStreamService

/**
 * Single source of truth for every permission OmniCompanion v6.0 tracks
 * (PERMISSIONS_MATRIX.md). Exposes the runtime-requestable dangerous batch
 * and the 22 special-access grants (v6.4 A→Z + v6.5 Health Connect) together with
 * their launchable manual settings intents, plus the aggregate granted/total pair used by
 * the dashboard "X/Y Ready" badge.
 */
object PermissionRegistry {

    /** Number of special-access grants tracked in [specialAccessItems]. */
    const val SPECIAL_ACCESS_COUNT = 22

    /** v6.5.0: the Health Connect read permissions declared in the manifest —
     * the Health Connect row is "granted" when any one of them is allowed. */
    private val HEALTH_READ_PERMS = listOf(
        "android.permission.health.READ_STEPS",
        "android.permission.health.READ_HEART_RATE",
        "android.permission.health.READ_SLEEP",
        "android.permission.health.READ_EXERCISE",
        "android.permission.health.READ_NUTRITION",
        "android.permission.health.READ_WEIGHT",
        "android.permission.health.READ_HEIGHT",
        "android.permission.health.READ_BODY_TEMPERATURE",
        "android.permission.health.READ_BLOOD_PRESSURE",
        "android.permission.health.READ_BLOOD_GLUCOSE",
        "android.permission.health.READ_OXYGEN_SATURATION",
        "android.permission.health.READ_RESPIRATORY_RATE"
    )

    private const val BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"

    /** Hidden appops op strings used by the v6.4 special-access detectors. */
    private const val OPSTR_MANAGE_MEDIA = "android:manage_media"
    private const val OPSTR_RUN_IN_BACKGROUND = "android:run_in_background"
    private const val OPSTR_TURN_SCREEN_ON = "android:turn_screen_on"

    /** The Wi-Fi-control appop goes by two names across AOSP builds. */
    private val OPSTR_WIFI_CONTROL = listOf("android:change_wifi_state", "android:wifi_change")

    /**
     * Dangerous runtime-requestable permissions — exactly the 34-entry
     * runtime-requestable section of PERMISSIONS_MATRIX.md §2 (33 first-dialog
     * entries + ACCESS_BACKGROUND_LOCATION), filtered per device by the §5
     * API-level guards so the X/Y summary never counts entries the OS cannot
     * grant. ACCESS_BACKGROUND_LOCATION is included here but MUST be launched
     * in a separate second dialog (see [mainBatch] / [backgroundBatch]).
     */
    val runtimeBatch: List<String> = buildList {
        // 28+ — always available on the minSdk 28 floor.
        add("android.permission.ACCESS_FINE_LOCATION")
        add("android.permission.ACCESS_COARSE_LOCATION")
        add("android.permission.CAMERA")
        add("android.permission.RECORD_AUDIO")
        add("android.permission.BODY_SENSORS")
        add("android.permission.READ_PHONE_STATE")
        add("android.permission.READ_PHONE_NUMBERS")
        add("android.permission.CALL_PHONE")
        add("android.permission.ANSWER_PHONE_CALLS")
        add("android.permission.READ_CALL_LOG")
        add("android.permission.WRITE_CALL_LOG")
        add("android.permission.READ_CONTACTS")
        add("android.permission.WRITE_CONTACTS")
        add("android.permission.GET_ACCOUNTS")
        add("android.permission.READ_SMS")
        add("android.permission.SEND_SMS")
        add("android.permission.RECEIVE_SMS")
        add("android.permission.RECEIVE_MMS")
        add("android.permission.READ_CALENDAR")
        add("android.permission.WRITE_CALENDAR")
        if (Build.VERSION.SDK_INT >= 29) {
            add("android.permission.ACTIVITY_RECOGNITION")                 // 29+
            add(BACKGROUND_LOCATION)                                     // the 34th — second launch
        }
        if (Build.VERSION.SDK_INT >= 31) {
            add("android.permission.BLUETOOTH_SCAN")                      // 31+
            add("android.permission.BLUETOOTH_CONNECT")                   // 31+
            add("android.permission.BLUETOOTH_ADVERTISE")                  // 31+
            add("android.permission.UWB_RANGING")                          // 31+
        }
        if (Build.VERSION.SDK_INT <= 30) {
            add("android.permission.BLUETOOTH")                           // legacy dialog batch ≤ 30
            add("android.permission.BLUETOOTH_ADMIN")                      // legacy dialog batch ≤ 30
        }
        if (Build.VERSION.SDK_INT <= 28) {
            add("android.permission.PROCESS_OUTGOING_CALLS")               // deprecated at 29
        }
        // v6.4 A→Z completion: the remaining dialog-grantable telephony tier.
        add("android.permission.ADD_VOICEMAIL")
        add("android.permission.USE_SIP")
        add("android.permission.RECEIVE_WAP_PUSH")
        if (Build.VERSION.SDK_INT <= 32) {
            add("android.permission.READ_EXTERNAL_STORAGE")               // request-only window ≤ 32
        }
        if (Build.VERSION.SDK_INT >= 33) {
            add("android.permission.BODY_SENSORS_BACKGROUND")            // 33+
            add("android.permission.NEARBY_WIFI_DEVICES")                  // 33+
            add("android.permission.READ_MEDIA_IMAGES")                    // 33+
            add("android.permission.READ_MEDIA_VIDEO")                     // 33+
            add("android.permission.READ_MEDIA_AUDIO")                     // 33+
            add("android.permission.POST_NOTIFICATIONS")                   // 33+
        }
        if (Build.VERSION.SDK_INT >= 34) {
            add("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")      // 34+
        }
    }

    /** First-dialog batch — everything except ACCESS_BACKGROUND_LOCATION. */
    val mainBatch: List<String>
        get() = runtimeBatch.filter { it != BACKGROUND_LOCATION }

    /** Second-dialog batch — the background-location follow-up. */
    val backgroundBatch: List<String>
        get() = runtimeBatch.filter { it == BACKGROUND_LOCATION }

    /**
     * One special-access row of PERMISSIONS_MATRIX.md §3.
     *
     * @param id stable short id ("battery"|"storage"|"overlay"|"settings"|…)
     * @param label human-readable name shown in the UI
     * @param granted live grant state from the exact matrix detector
     * @param actionLabel label for the UI button that fires [action]
     * @param action launchable manual settings intent for this item
     */
    data class SpecialAccessItem(
        val id: String,
        val label: String,
        val granted: Boolean,
        val actionLabel: String = "Open",
        val action: Intent
    )

    /** Simple granted() helper exactly as PERMISSIONS_MATRIX.md §2 specifies. */
    fun granted(ctx: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Hidden-appops detector (v6.4): `checkOpNoThrow(op, uid, pkg)` with the
     * raw op STRING. Unknown op names return MODE_ERRORED — treated as
     * not-granted — so an OEM build using a different op id degrades
     * gracefully to "open the screen" instead of crashing.
     */
    private fun appopAllowed(ctx: Context, op: String): Boolean = try {
        val appOps = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        appOps.checkOpNoThrow(op, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }

    /**
     * All 21 special-access grants (v6.4 A→Z — the full Vivo "Special app
     * access" screen the user photographed) with live detection state and
     * manual settings intents.
     */
    fun specialAccessItems(ctx: Context): List<SpecialAccessItem> {
        val appCtx = ctx.applicationContext

        // 1 — Notification Listener (FULL notification access).
        val listenerComponent =
            ComponentName(appCtx, NotificationStreamService::class.java).flattenToString()
        val listenerGranted =
            Settings.Secure.getString(appCtx.contentResolver, "enabled_notification_listeners")
                ?.contains(listenerComponent) == true

        // 2 — Accessibility service.
        val a11yGranted =
            Settings.Secure.getString(appCtx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.contains("com.personal.omnicompanion/.service.AutomationAccessibilityService") == true &&
                    Settings.Secure.getInt(
                        appCtx.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0
                    ) == 1

        // 3 — IME enabled.
        val imeGranted =
            Settings.Secure.getString(appCtx.contentResolver, "default_input_method")
                ?.contains("com.personal.omnicompanion") == true

        // 4 — Device Admin.
        val dpm = appCtx.getSystemService(DevicePolicyManager::class.java)
        val adminGranted = dpm?.isAdminActive(
            ComponentName(appCtx, CompanionDeviceAdminReceiver::class.java)
        ) == true

        // 5 — All-Files Access (MANAGE_EXTERNAL_STORAGE). API < 30: legacy storage applies.
        val storageGranted = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

        // 6 — Overlay (SYSTEM_ALERT_WINDOW).
        val overlayGranted = Settings.canDrawOverlays(appCtx)

        // 7 — Write Settings.
        val writeSettingsGranted = Settings.System.canWrite(appCtx)

        // 8 — Usage Stats (PACKAGE_USAGE_STATS).
        val usageGranted = try {
            val appOps = appCtx.getSystemService(AppOpsManager::class.java)
            appOps?.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), appCtx.packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }

        // 9 — Exact Alarms. API < 31: exact alarms unrestricted.
        val alarmsGranted = if (Build.VERSION.SDK_INT >= 31) {
            try {
                appCtx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
            } catch (_: Throwable) {
                false
            }
        } else {
            true
        }

        // 10 — Battery-Optimization Exemption.
        val batteryGranted = appCtx.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(appCtx.packageName) == true

        // 11 — DND / Notification-Policy access.
        val dndGranted = appCtx.getSystemService(NotificationManager::class.java)
            ?.isNotificationPolicyAccessGranted() == true

        // v6.4 detector states for the new special-access rows.
        val fullScreenGranted = if (Build.VERSION.SDK_INT >= 35) {
            try {
                appCtx.getSystemService(NotificationManager::class.java)
                    ?.canUseFullScreenIntent() == true
            } catch (_: Throwable) {
                false
            }
        } else {
            granted(appCtx, "android.permission.USE_FULL_SCREEN_INTENT")
        }
        val wifiGranted = OPSTR_WIFI_CONTROL.any { appopAllowed(appCtx, it) }
        val vrComponent = ComponentName(
            appCtx, "com.personal.omnicompanion/.service.VrModeListenerService"
        ).flattenToString()
        val vrGranted = Build.VERSION.SDK_INT >= 26 &&
                Settings.Secure.getString(appCtx.contentResolver, "enabled_vr_listeners")
                    ?.contains(vrComponent) == true
        val installGranted = try {
            appCtx.packageManager.canRequestPackageInstalls()
        } catch (_: Throwable) {
            false
        }

        fun settings(action: String): Intent =
            Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return listOf(
            SpecialAccessItem(
                id = "notifications",
                label = "Notification Listener",
                granted = listenerGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            ),
            SpecialAccessItem(
                id = "accessibility",
                label = "Accessibility Service",
                granted = a11yGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            ),
            SpecialAccessItem(
                id = "ime",
                label = "Input Method (IME)",
                granted = imeGranted,
                actionLabel = "Enable",
                action = settings(Settings.ACTION_INPUT_METHOD_SETTINGS)
            ),
            SpecialAccessItem(
                id = "admin",
                label = "Device Admin",
                granted = adminGranted,
                actionLabel = "Activate",
                action = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(
                        DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                        ComponentName(appCtx, CompanionDeviceAdminReceiver::class.java)
                    )
                    .putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "OmniCompanion uses device admin to lock the screen on command."
                    )
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),
            SpecialAccessItem(
                id = "storage",
                label = "All-Files Access",
                granted = storageGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            ),
            SpecialAccessItem(
                id = "overlay",
                label = "Display Over Other Apps",
                granted = overlayGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            ),
            SpecialAccessItem(
                id = "settings",
                label = "Write Settings",
                granted = writeSettingsGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_MANAGE_WRITE_SETTINGS)
            ),
            SpecialAccessItem(
                id = "usage",
                label = "Usage Stats Access",
                granted = usageGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            ),
            SpecialAccessItem(
                id = "alarms",
                label = "Exact Alarms",
                granted = alarmsGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            ),
            SpecialAccessItem(
                id = "battery",
                label = "Battery Optimization Exempt",
                granted = batteryGranted,
                actionLabel = "Grant",
                action = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${Constants.PACKAGE}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),
            SpecialAccessItem(
                id = "dnd",
                label = "Do Not Disturb Access",
                granted = dndGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            ),
            // ── v6.4: the remaining Vivo "Special app access" rows (A→Z) ──

            // 12 — Media Management (MANAGE_MEDIA appop, 33+).
            SpecialAccessItem(
                id = "media",
                label = "Media Management",
                granted = appopAllowed(appCtx, OPSTR_MANAGE_MEDIA),
                actionLabel = "Grant",
                action = if (Build.VERSION.SDK_INT >= 33) {
                    settings(Settings.ACTION_REQUEST_MANAGE_MEDIA)
                } else {
                    settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                }
            ),

            // 13 — Full-screen notifications (USE_FULL_SCREEN_INTENT).
            SpecialAccessItem(
                id = "fullscreen",
                label = "Full Screen Notifications",
                granted = fullScreenGranted,
                actionLabel = "Grant",
                action = if (Build.VERSION.SDK_INT >= 33) {
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                        .setData(Uri.parse("package:${Constants.PACKAGE}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                } else {
                    settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                }
            ),

            // 14 — Install unknown apps (REQUEST_INSTALL_PACKAGES appop).
            SpecialAccessItem(
                id = "install",
                label = "Install Unknown Apps",
                granted = installGranted,
                actionLabel = "Grant",
                action = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${Constants.PACKAGE}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),

            // 15 — Premium SMS (SEND_SMS carrier tier; manual toggle).
            SpecialAccessItem(
                id = "premiumsms",
                label = "Premium SMS Access",
                granted = granted(appCtx, "android.permission.SEND_SMS"),
                actionLabel = "Open",
                action = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", Constants.PACKAGE, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),

            // 16 — Unrestricted data (RUN_IN_BACKGROUND appop).
            SpecialAccessItem(
                id = "data",
                label = "Unrestricted Data",
                granted = appopAllowed(appCtx, OPSTR_RUN_IN_BACKGROUND),
                actionLabel = "Grant",
                action = Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS)
                    .setData(Uri.parse("package:${Constants.PACKAGE}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),

            // 17 — Wi-Fi control (CHANGE_WIFI_STATE appop; name varies by build).
            SpecialAccessItem(
                id = "wifi",
                label = "Wi-Fi Control",
                granted = wifiGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_WIFI_SETTINGS)
            ),

            // 18 — Turn screen on (TURN_SCREEN_ON appop).
            SpecialAccessItem(
                id = "screenon",
                label = "Turn Screen On",
                granted = appopAllowed(appCtx, OPSTR_TURN_SCREEN_ON),
                actionLabel = "Open",
                action = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", Constants.PACKAGE, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),

            // 19 — Autostart (Vivo/FuntouchOS iManager toggle; no public API —
            // the boot receiver + this whitelist entry is the whole story).
            SpecialAccessItem(
                id = "autostart",
                label = "Autostart (Vivo)",
                granted = false, // not detectable without root; always offer the screen
                actionLabel = "Open",
                action = Intent().setComponent(
                    ComponentName(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.BgStartUpManagerActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),

            // 20 — VR helper services (BIND_VR_SERVICE VrListenerService).
            SpecialAccessItem(
                id = "vr",
                label = "VR Helper Services",
                granted = vrGranted,
                actionLabel = "Grant",
                action = settings(Settings.ACTION_VR_LISTENER_SETTINGS)
            ),

            // 21 — Picture-in-picture (declared on the activity — always live).
            SpecialAccessItem(
                id = "pip",
                label = "Picture-in-Picture",
                granted = Build.VERSION.SDK_INT >= 24,
                actionLabel = "Open",
                action = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", Constants.PACKAGE, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ),

            // 22 — Health Connect (v6.5.0): the health.* permission tier.
            // Grant flows through the Health Connect permission UI; detection
            // is PackageManager.checkSelfPermission over the declared read set.
            SpecialAccessItem(
                id = "health_connect",
                label = "Health Connect",
                granted = HEALTH_READ_PERMS.any { granted(appCtx, it) },
                actionLabel = "Grant",
                action = Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS")
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, Constants.PACKAGE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        )
    }

    /**
     * Aggregate grant score: (granted, total) across the runtime batch and
     * all 21 special-access grants — the "X/Y Ready" badge source.
     */
    fun grantedCount(ctx: Context): Pair<Int, Int> {
        val runtimeGranted = runtimeBatch.count { granted(ctx, it) }
        val specialGranted = specialAccessItems(ctx).count { it.granted }
        return (runtimeGranted + specialGranted) to (runtimeBatch.size + SPECIAL_ACCESS_COUNT)
    }
}
