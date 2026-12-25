package com.personal.omnicompanion.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.personal.omnicompanion.core.LogBus
import org.json.JSONArray
import org.json.JSONObject

object HealthBridge {

    val READ_PERMS = listOf(
        "android.permission.health.READ_STEPS",
        "android.permission.health.READ_HEART_RATE",
        "android.permission.health.READ_RESTING_HEART_RATE",
        "android.permission.health.READ_SLEEP",
        "android.permission.health.READ_EXERCISE",
        "android.permission.health.READ_NUTRITION",
        "android.permission.health.READ_WEIGHT",
        "android.permission.health.READ_HEIGHT",
        "android.permission.health.READ_BODY_TEMPERATURE",
        "android.permission.health.READ_BLOOD_PRESSURE",
        "android.permission.health.READ_BLOOD_GLUCOSE",
        "android.permission.health.READ_OXYGEN_SATURATION",
        "android.permission.health.READ_RESPIRATORY_RATE",
        "android.permission.health.READ_DISTANCE",
        "android.permission.health.READ_ACTIVE_CALORIES_BURNED",
        "android.permission.health.READ_TOTAL_CALORIES_BURNED",
        "android.permission.health.READ_FLOORS_CLIMBED",
        "android.permission.health.READ_SPEED",
        "android.permission.health.READ_VO2_MAX",
        "android.permission.health.READ_HYDRATION"
    )

    private val WRITE_PERMS = listOf(
        "android.permission.health.WRITE_STEPS",
        "android.permission.health.WRITE_EXERCISE",
        "android.permission.health.WRITE_NUTRITION",
        "android.permission.health.WRITE_WEIGHT",
        "android.permission.health.WRITE_HEIGHT"
    )

    private const val HC_PACKAGE = "com.google.android.apps.healthdata"

    fun status(ctx: Context): JSONObject {
        val pm = ctx.packageManager
        fun granted(p: String): Boolean = runCatching {
            pm.checkPermission(p, ctx.packageName) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val packagePresent = runCatching { pm.getPackageInfo(HC_PACKAGE, 0); true }.getOrDefault(false)
        val available = packagePresent || android.os.Build.VERSION.SDK_INT >= 34

        val grantedSet = JSONArray()
        val missingSet = JSONArray()
        (READ_PERMS + WRITE_PERMS).forEach { p ->
            if (granted(p)) grantedSet.put(p) else missingSet.put(p)
        }
        val grantedCount = grantedSet.length()

        val nextStep = when {
            !available -> "Health Connect not available on this device"
            grantedCount == READ_PERMS.size + WRITE_PERMS.size -> "all health permissions granted"
            else -> "call health_request_access to open Health Connect › App permissions"
        }

        LogBus.log("HealthBridge: status — $grantedCount/${READ_PERMS.size + WRITE_PERMS.size} granted, available=$available")
        return JSONObject()
            .put("ok", true)
            .put("available", available)
            .put("package_present", packagePresent)
            .put("sdk_int", android.os.Build.VERSION.SDK_INT)
            .put("declared", READ_PERMS.size + WRITE_PERMS.size)
            .put("granted", grantedCount)
            .put("granted_set", grantedSet)
            .put("missing_set", missingSet)
            .put("next_step", nextStep)
    }

    fun requestAccess(ctx: Context): JSONObject {
        val intent = Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS")
            .putExtra(Intent.EXTRA_PACKAGE_NAME, ctx.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            JSONObject().put("ok", true).put("opened", "Health Connect › App permissions")
        } catch (t: Throwable) {
            try {
                ctx.startActivity(
                    Intent("android.health.connect.action.MANAGE_HEALTH_DATA_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                JSONObject().put("ok", true).put("opened", "Health Connect data settings")
            } catch (t2: Throwable) {
                try {
                    ctx.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(android.net.Uri.fromParts("package", ctx.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    JSONObject().put("ok", false)
                        .put("error", "Health Connect UI not reachable on this build — opened app details instead")
                        .put("next_step", "grant health.* manually in Health Connect › App permissions")
                } catch (t3: Throwable) {
                    JSONObject().put("ok", false)
                        .put("error", "could not open any settings screen: ${t3.message ?: t2.message ?: t.message}")
                        .put("next_step", "open Health Connect manually and grant health.* for ${ctx.packageName}")
                }
            }
        }
    }
}