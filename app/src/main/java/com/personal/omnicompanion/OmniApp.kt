package com.personal.omnicompanion

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.personal.omnicompanion.core.AppLogEngine

class OmniApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // v6.1.2 startup marker — proves the process + Application class got
        // this far; recorded in the ring buffer so the exported crash report
        // shows exactly how far a doomed launch got.
        try {
            AppLogEngine.info(
                "SYS",
                "Process up — OmniApp.onCreate entered " +
                        "(v${BuildConfig.VERSION_NAME}, Android ${android.os.Build.VERSION.RELEASE} API ${android.os.Build.VERSION.SDK_INT})"
            )
        } catch (_: Throwable) {
        }

        // v2/v3.1: dedicated log + crash engine (500-event ring buffer,
        // UncaughtExceptionHandler -> files/crash.log persistence).
        try {
            AppLogEngine.install(this)
        } catch (t: Throwable) {
            android.util.Log.e("OmniCompanion", "AppLogEngine install failed", t)
        }

        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_BRIDGE,
                    "Device Bridge",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Persistent bridge service status"
                    setShowBadge(false)
                }
            )
        } catch (t: Throwable) {
            // v6.1.1: channel creation must never crash Application.onCreate
            // (an exception here kills the app before any UI ever appears).
            android.util.Log.e("OmniCompanion", "Notification channel creation failed", t)
        }
        try {
            AppLogEngine.info("SYS", "OmniCompanion application initialized (v${BuildConfig.VERSION_NAME})")
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val CHANNEL_BRIDGE = "omni_bridge"
    }
}
