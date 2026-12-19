package com.personal.omnicompanion.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver

/**
 * Device-admin helper around [CompanionDeviceAdminReceiver]: live state,
 * the activation intent (ACTION_ADD_DEVICE_ADMIN with the component extra)
 * and the management shortcut into the system security screen.
 */
object DeviceAdminManager {

    private fun adminComponent(ctx: Context): ComponentName =
        ComponentName(ctx.applicationContext, CompanionDeviceAdminReceiver::class.java)

    /** True when the OmniCompanion device-admin receiver is active (== CapabilityState.deviceAdminActive). */
    fun isActive(ctx: Context): Boolean =
        ctx.getSystemService(DevicePolicyManager::class.java)
            ?.isAdminActive(adminComponent(ctx)) == true

    /**
     * System dialog asking the user to activate this app's device admin:
     * ACTION_ADD_DEVICE_ADMIN + EXTRA_DEVICE_ADMIN + EXTRA_ADD_EXPLANATION.
     */
    fun activateIntent(ctx: Context): Intent =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(ctx))
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "OmniCompanion uses device admin to lock the screen on command."
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens the device-admin / security management screen. */
    fun manageIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_SECURITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
