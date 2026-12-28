package com.personal.omnicompanion.core

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import com.personal.omnicompanion.BuildConfig
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver
import com.personal.omnicompanion.service.AutomationAccessibilityService
import com.personal.omnicompanion.service.NotificationStreamService
import org.json.JSONObject
import java.net.NetworkInterface

/** Read-only device telemetry helpers used by /api/status, the WS bridge and the dashboard. */
object DeviceState {

    fun battery(ctx: Context): Pair<Int, Boolean> {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    /** Battery temperature in degrees Celsius, or null when unreported. */
    fun batteryTemperature(ctx: Context): Double? {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return if (tenths == Int.MIN_VALUE) null else tenths / 10.0
    }

    /** Human network label: "Wi-Fi", "Cellular (4G LTE)", "Cellular (5G NR)", … */
    fun networkType(ctx: Context): String {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return "No network"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "No network"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                "Cellular (${cellularGeneration(ctx)})"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }
    }

    private fun cellularGeneration(ctx: Context): String {
        val granted = ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted) return "mobile data"
        return try {
            val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return "mobile data"
            when (tm.dataNetworkType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
                TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
                TelephonyManager.NETWORK_TYPE_HSPAP,
                TelephonyManager.NETWORK_TYPE_HSDPA,
                TelephonyManager.NETWORK_TYPE_HSUPA,
                TelephonyManager.NETWORK_TYPE_HSPA -> "3.5G HSPA"
                TelephonyManager.NETWORK_TYPE_EVDO_0,
                TelephonyManager.NETWORK_TYPE_EVDO_A,
                TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G EVDO"
                TelephonyManager.NETWORK_TYPE_UMTS,
                TelephonyManager.NETWORK_TYPE_CDMA,
                TelephonyManager.NETWORK_TYPE_1xRTT -> "3G"
                TelephonyManager.NETWORK_TYPE_EDGE,
                TelephonyManager.NETWORK_TYPE_GPRS,
                TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
                else -> "mobile data"
            }
        } catch (_: Throwable) {
            "mobile data"
        }
    }

    fun tailscaleIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<java.net.Inet4Address>()
            .mapNotNull { it.hostAddress }
            .firstOrNull { addr ->
                val parts = addr.split(".")
                parts.size == 4 && parts[0].toInt() == 100 && parts[1].toInt() in 64..127
            }
    } catch (_: Throwable) { null }

    fun tailscaleInterfaceName(): String? = try {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .mapNotNull { it.name }
            .firstOrNull { it.startsWith("tailscale") }
    } catch (_: Throwable) { null }

    fun lanIp(): String = try {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<java.net.Inet4Address>()
            .mapNotNull { it.hostAddress }
            .firstOrNull { it != "127.0.0.1" } ?: "127.0.0.1"
    } catch (_: Throwable) {
        "127.0.0.1"
    }

    @Suppress("DEPRECATION")
    fun wifiSsid(ctx: Context): String? = try {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val ssid = wm.connectionInfo?.ssid?.removeSurrounding("\"")
        if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") null else ssid
    } catch (_: Throwable) {
        null
    }

    fun ram(ctx: Context): Pair<Long, Long> {
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return 0L to 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }

    private fun statFs(path: String): Triple<Long, Long, Boolean> = try {
        val st = StatFs(path)
        Triple(st.totalBytes, st.availableBytes, true)
    } catch (_: Throwable) {
        Triple(0L, 0L, false)
    }

    fun internalStorage(): Triple<Long, Long, Boolean> =
        statFs(Environment.getDataDirectory().absolutePath)

    @Suppress("DEPRECATION")
    fun externalStorage(): Triple<Long, Long, Boolean> = try {
        if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED)
            statFs(Environment.getExternalStorageDirectory().absolutePath)
        else Triple(0L, 0L, false)
    } catch (_: Throwable) {
        Triple(0L, 0L, false)
    }

    /**
     * Full telemetry payload shared by the WebSocket "status" command.
     * Battery level + temperature, RAM, storage, Wi-Fi SSID, network type.
     */
    fun telemetryJson(ctx: Context): JSONObject {
        val (batteryPct, charging) = battery(ctx)
        val (ramTotal, ramAvail) = ram(ctx)
        val (intTotal, intAvail, intOk) = internalStorage()
        val network = networkType(ctx)
        return JSONObject()
            .put("ok", true)
            .put("service", "OmniCompanion")
            .put("version", BuildConfig.VERSION_NAME)
            .put("device", JSONObject()
                .put("manufacturer", Build.MANUFACTURER)
                .put("model", Build.MODEL)
                .put("android_version", Build.VERSION.RELEASE)
                .put("sdk_int", Build.VERSION.SDK_INT))
            .put("battery", JSONObject()
                .put("level", batteryPct)
                .put("charging", charging)
                .put("temperature_c", batteryTemperature(ctx) ?: JSONObject.NULL))
            .put("network", JSONObject()
                .put("type", network)
                .put("wifi_ssid", if (network == "Wi-Fi") wifiSsid(ctx) ?: "" else "")
                .put("lan_ip", lanIp()))
            .put("memory", JSONObject()
                .put("total_mb", ramTotal / 1048576)
                .put("avail_mb", ramAvail / 1048576))
            .put("storage", JSONObject()
                .put("internal_total_gb", if (intOk) intTotal / 1073741824.0 else 0.0)
                .put("internal_avail_gb", if (intOk) intAvail / 1073741824.0 else 0.0))
            .put("capabilities", JSONObject()
                .put("accessibility_connected", AutomationAccessibilityService.connected())
                .put("notification_listener_connected", NotificationStreamService.connected())
                .put("silent_screenshot_available", ScreenshotAvailability.available(ctx))
                .put("device_admin_active", CompanionDeviceAdminReceiver.isAdminActive(ctx))
                .put("shizuku_privileged", com.personal.omnicompanion.core.ShizukuBridge.permissionGranted()))
            .put("uptime_device_ms", SystemClock.elapsedRealtime())
    }
}

/** Availability check for the silent screenshot pipeline (kept apart from ScreenshotManager to avoid cycles). */
private object ScreenshotAvailability {
    fun available(ctx: Context): Boolean =
        (Build.VERSION.SDK_INT >= 30 && AutomationAccessibilityService.connected()) ||
                ShizukuBridge.permissionGranted()
}

/** The set of runtime (dangerous) permissions this bridge requests, SDK-gated. */
object RuntimePermissions {

    /** Main batch — safe to request together. */
    fun required(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.WRITE_CONTACTS)
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.CALL_PHONE)
        add(Manifest.permission.BODY_SENSORS)
        if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.UWB_RANGING)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.READ_MEDIA_AUDIO)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.WRITE_CALENDAR)
    }

    /**
     * Background batch — Android deliberately refuses "while-in-use" and
     * "background" grants in the same dialog, so these must be requested in a
     * SECOND pass after the main batch is granted.
     */
    fun background(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.BODY_SENSORS_BACKGROUND)
    }

    fun snapshot(ctx: Context): Map<String, Boolean> =
        required().associateWith { granted(ctx, it) }

    fun grantedCount(ctx: Context): Int = snapshot(ctx).count { it.value }

    fun granted(ctx: Context, perm: String): Boolean =
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
}

/** Snapshot of every special-access capability the bridge cares about. */
object CapabilityState {

    fun isBatteryExempt(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(ctx.packageName) ?: false

    fun allFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    fun canDrawOverlays(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun canWriteSettings(ctx: Context): Boolean = Settings.System.canWrite(ctx)

    fun deviceAdminActive(ctx: Context): Boolean {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java) ?: return false
        return dpm.isAdminActive(ComponentName(ctx, CompanionDeviceAdminReceiver::class.java))
    }

    fun shizukuInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    } catch (_: Throwable) {
        false
    }
}
