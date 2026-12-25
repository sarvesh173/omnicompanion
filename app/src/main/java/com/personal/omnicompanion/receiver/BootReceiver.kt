package com.personal.omnicompanion.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.personal.omnicompanion.core.LogBus
import com.personal.omnicompanion.core.Prefs
import com.personal.omnicompanion.core.RootBridge
import com.personal.omnicompanion.service.CompanionForegroundService

/**
 * Relaunches the bridge service after reboots, app updates and quick-boots.
 * BOOT_COMPLETED is an exempted broadcast, so a foreground service may be
 * started directly from here even on Android 12+.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val interesting = action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                action == "android.intent.action.QUICKBOOT_POWERON"
        if (!interesting) return

        // v6.1.2: MY_PACKAGE_REPLACED is NOT on the Android-12+ FGS-start
        // exemption list (only BOOT_COMPLETED is) — startForegroundService
        // from it would throw ForegroundServiceStartNotAllowedException right
        // after every app update. Skip it there; MainActivity brings the
        // service up on the next open anyway.
        if (action == Intent.ACTION_MY_PACKAGE_REPLACED && Build.VERSION.SDK_INT >= 31) {
            LogBus.log(
                "BootReceiver: app updated — service will start on next app open " +
                        "(Android 12+ forbids service start from MY_PACKAGE_REPLACED)"
            )
            return
        }

        // v6.5.0: re-arm MCP automation jobs + alarm store after boot/update.
        runCatching { com.personal.omnicompanion.tools.AlarmScheduler.rearmAll(context) }
        runCatching { com.personal.omnicompanion.tools.JobEngine.rearmAll(context) }

        // Opt-in root: re-assert accessibility after reboot (su prompts possible).
        val bootOnly = action == Intent.ACTION_BOOT_COMPLETED ||
                action == "android.intent.action.QUICKBOOT_POWERON"
        if (bootOnly && try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }) {
            Thread {
                try {
                    if (RootBridge.granted()) RootBridge.ensureAccessibility()
                } catch (_: Throwable) {
                }
            }.start()
        }

        if (!try { Prefs.autoStartEnabled(context) } catch (_: Throwable) { false }) {
            LogBus.log("BootReceiver fired: $action — auto-start OFF, jobs/alarms re-armed only, service stays stopped")
            return
        }
        LogBus.log("BootReceiver fired: $action — relaunching bridge service")
        try {
            CompanionForegroundService.start(context)
        } catch (t: Throwable) {
            LogBus.log("BootReceiver autostart failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
