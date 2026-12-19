package com.personal.omnicompanion.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Termux RUN_COMMAND bridge (v5.0 UniversalAiBridge pattern). Dispatches
 * shell scripts to the Termux app's RunCommandService so OmniCompanion can
 * execute on-device scripts (Local Edge LLM daemon, helpers) on demand.
 */
object TermuxBridge {

    /** Extra: session action — "0" = keep the terminal session open after execution. */
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"

    /** Termux home working directory for dispatched commands. */
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"

    /** True when the Termux app package is installed on this device. */
    fun isTermuxInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(Constants.TERMUX_PACKAGE, 0)
        true
    } catch (_: Throwable) {
        false
    }

    /**
     * Dispatches a script execution request to Termux via the RUN_COMMAND
     * intent: component `com.termux/com.termux.app.RunCommandService` with
     * extras PATH, ARGUMENTS, WORKDIR, BACKGROUND=true and SESSION_ACTION "0".
     * Launched as a foreground service (Termux requires FGS launch).
     * SecurityException (RUN_COMMAND permission missing) is logged, not thrown.
     */
    fun runCommand(ctx: Context, scriptPath: String, args: List<String>) {
        val intent = Intent(Constants.TERMUX_RUN_COMMAND).apply {
            component = ComponentName(Constants.TERMUX_PACKAGE, Constants.TERMUX_RUN_COMMAND_SERVICE)
            putExtra(Constants.EXTRA_PATH, scriptPath)
            putExtra(Constants.EXTRA_ARGUMENTS, args.toTypedArray())
            putExtra(Constants.EXTRA_WORKDIR, TERMUX_HOME)
            putExtra(Constants.EXTRA_BACKGROUND, true)
            putExtra(EXTRA_SESSION_ACTION, "0")
        }
        try {
            ctx.startForegroundService(intent)
            AppLogEngine.info(
                "TERMUX",
                "RUN_COMMAND dispatched: $scriptPath ${args.joinToString(" ")}"
            )
        } catch (e: SecurityException) {
            AppLogEngine.warn(
                "TERMUX",
                "RUN_COMMAND denied (Termux permission missing): ${e.message}"
            )
        } catch (t: Throwable) {
            AppLogEngine.warn("TERMUX", "RUN_COMMAND failed: ${t.message}")
        }
    }

    /** Array overload — see [runCommand]. */
    fun runCommand(ctx: Context, scriptPath: String, args: Array<String>) =
        runCommand(ctx, scriptPath, args.toList())

    /** "Ready" when Termux is installed, "Not installed" otherwise. */
    fun statusLabel(ctx: Context): String =
        if (isTermuxInstalled(ctx)) "Ready" else "Not installed"
}
