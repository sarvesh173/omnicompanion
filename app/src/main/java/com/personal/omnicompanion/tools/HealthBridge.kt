package com.personal.omnicompanion.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.personal.omnicompanion.core.LogBus
import org.json.JSONArray
import org.json.JSONObject

/**
 * v6.5.0 — Health Connect status + grant flow (MCP health_*).
 *
 * The health tier is declared in the manifest (android.permission.health.*,
 * 26 permissions: READ vitals + WRITE recordables). Grants are NOT runtime
 * dialogs — they flow through the Health Connect permission UI (Settings ›
 * Apps › Health Connect › App permissions), or `pm grant` where the platform
 * allows. Detection is PackageManager.checkSelfPermission.
 */
object HealthBridge {

    /** Full declared health set (must match the manifest). */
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

    /** health_status: which health permissions are granted right now. */
    fun status(ctx: Context): JSONObject {
        val pm = ctx.packageManager
        fun grantedSafe(p: String): Boolean = runCatching {
            pm.checkPermission(p, ctx.packageName) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        val readArr = JSONArray()
        READ_PERMS.forEach { p ->
            readArr.put(JSONObject().put("permission", p).put("granted", grantedSafe(p)))
        }
        val writeArr = JSONArray()
        WRITE_PERMS.forEach { p ->
            writeArr.put(JSONObject().put("permission", p).put("granted", grantedSafe(p)))
        }
        val grantedCount = READ_PERMS.count(::grantedSafe) + WRITE_PERMS.count(::grantedSafe)
        val hcAvailable = runCatching {
            pm.getPackageInfo("com.google.android.apps.healthdata", 0)
            true
        }.getOrDefault(false) || android.os.Build.VERSION.SDK_INT >= 34

        LogBus.log("HealthBridge: status — $grantedCount health permissions granted")
        return JSONObject()
            .put("ok", true)
            .put("declared", READ_PERMS.size + WRITE_PERMS.size)
            .put("granted", grantedCount)
            .put("health_connect_available", hcAvailable)
            .put("note", "grants flow through the Health Connect permission UI " +
                "(health_request_access opens it) or adb pm grant")
            .put("read", readArr)
            .put("write", writeArr)
    }

    /** health_request_access: open the Health Connect permission screen for this app. */
    fun requestAccess(ctx: Context): JSONObject {
        val intent = Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS")
            .putExtra(Intent.EXTRA_PACKAGE_NAME, ctx.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            JSONObject().put("ok", true).put("opened", "Health Connect › App permissions")
        } catch (t: Throwable) {
            // Fallback: the Health Connect app settings page / app details.
            try {
                ctx.startActivity(
                    Intent("android.health.connect.action.MANAGE_HEALTH_DATA_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                JSONObject().put("ok", true).put("opened", "Health Connect data settings")
            } catch (t2: Throwable) {
                ctx.startActivity(
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.fromParts("package", ctx.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                JSONObject()
                    .put("ok", false)
                    .put("error", "Health Connect UI not reachable on this build — opened app details instead")
            }
        }
    }
}
