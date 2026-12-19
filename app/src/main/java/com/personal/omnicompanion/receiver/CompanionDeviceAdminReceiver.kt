package com.personal.omnicompanion.receiver

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.admin.DevicePolicyManager
import com.personal.omnicompanion.core.LogBus

/**
 * Device admin entry point. Once enabled it allows the bridge to lock the
 * screen instantly (POST /api/action/key {"key":"lock"}).
 */
class CompanionDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        LogBus.log("Device admin policy enabled")
        super.onEnabled(context, intent)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        LogBus.log("Device admin policy disabled")
        super.onDisabled(context, intent)
    }

    companion object {
        fun isAdminActive(context: Context): Boolean {
            val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
            return dpm.isAdminActive(ComponentName(context, CompanionDeviceAdminReceiver::class.java))
        }

        /** Locks the screen now. @return true if admin is active and lock was issued. */
        fun lockNow(context: Context): Boolean {
            if (!isAdminActive(context)) return false
            return try {
                context.getSystemService(DevicePolicyManager::class.java)?.lockNow() != null
            } catch (t: Throwable) {
                LogBus.log("lockNow failed: ${t.message}")
                false
            }
        }
    }
}
