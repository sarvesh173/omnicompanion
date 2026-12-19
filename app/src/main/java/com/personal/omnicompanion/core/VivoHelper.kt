package com.personal.omnicompanion.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings

/**
 * Vivo / BBK FuntouchOS survival helpers. iManager locks background apps down
 * aggressively; these intents deep-link the user straight into the relevant
 * whitelist screens so the bridge service is not frozen or killed.
 *
 * Also implements the v2 spec's resilient "All Files Access" 3-stage fix —
 * Vivo ROMs crash on the package-URI form of the All-Files screen, so we
 * auto-grant via Shizuku appops first, then fall back to the generic screen,
 * then to plain app details.
 */
object VivoHelper {

    private val AUTOSTART_TARGETS = listOf(
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManagerActivity")
    )

    private val BACKGROUND_POWER_TARGETS = listOf(
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.PurviewTabActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
    )

    /** @return true if a Vivo manager screen was opened. */
    fun openAutostart(ctx: Context): Boolean = launchFirst(ctx, AUTOSTART_TARGETS)

    /** @return true if a Vivo background-power screen was opened. */
    fun openBackgroundPower(ctx: Context): Boolean = launchFirst(ctx, BACKGROUND_POWER_TARGETS)

    /**
     * All-Files-Access fix (v2 spec §1.C) — NEVER invokes the package-URI form
     * of ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION (Vivo ROMs break on it).
     *
     * Stage 1: silent auto-grant via privileged Shizuku appops.
     * Stage 2: generic all-files-access list screen (no package URI).
     * Stage 3: this app's details page (manual permissions path).
     *
     * @return a short human label describing which stage fired.
     */
    fun requestAllFilesAccess(ctx: Context): String {
        // Stage 1 — privileged appops auto-grant.
        if (ShizukuBridge.permissionGranted()) {
            val pkg = ctx.packageName
            try {
                val r = ShizukuBridge.exec("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
                if (r.exitCode == 0) {
                    // AppOps change is instant; give the storage layer a beat.
                    Thread.sleep(150)
                    if (Environment.isExternalStorageManager()) {
                        AppLogEngine.info("VIVO", "All Files Access auto-granted via Shizuku appops")
                        return "granted automatically (Shizuku)"
                    }
                }
                AppLogEngine.warn("VIVO", "Shizuku appops grant did not stick (exit=${r.exitCode}) — trying manual screens")
            } catch (t: Throwable) {
                AppLogEngine.warn("VIVO", "Shizuku appops grant failed: ${t.message} — trying manual screens")
            }
        }

        // Stage 2 — generic All-Files screen WITHOUT the package URI.
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                AppLogEngine.info("VIVO", "Opened generic All-Files Access screen (no package URI)")
                return "opened the All-Files Access screen — enable OmniCompanion there"
            } catch (_: Throwable) {
                // fall through to stage 3
            }
        }

        // Stage 3 — app details page.
        try {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", ctx.packageName, null)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            AppLogEngine.info("VIVO", "Opened app details settings (final fallback)")
            return "opened app details — enable storage access there"
        } catch (_: Throwable) {
            AppLogEngine.warn("VIVO", "No All-Files screen could be opened on this ROM")
            return "no settings screen available"
        }
    }

    private fun launchFirst(ctx: Context, targets: List<ComponentName>): Boolean {
        for (target in targets) {
            try {
                val intent = Intent().setComponent(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                AppLogEngine.info("VIVO", "Opened Vivo screen: ${target.className}")
                return true
            } catch (_: Throwable) {
                // try next known component
            }
        }
        return false
    }
}
