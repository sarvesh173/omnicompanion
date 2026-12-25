package com.personal.omnicompanion.core

/**
 * Global immutable constants for OmniCompanion v6.3 (ARCHITECTURE.md §2.1).
 *
 * Single source of truth for version surfaces, the local MCP/HTTP server port,
 * the MCP protocol version and every Termux RUN_COMMAND intent extra used by
 * [TermuxBridge].
 */
object Constants {

    /** Human-visible app version (must match build.gradle.kts versionName). */
    const val APP_VERSION = "6.5.14"

    /** Fallback port only. The live port is per-device (Prefs.serverPort,
     *  stable per install) so multiple phones on one Tailscale network
     *  never collide. See HttpServerEngine.port(). */
    const val SERVER_PORT = 8788

    /** This application's package name. */
    const val PACKAGE = "com.personal.omnicompanion"

    /** MCP protocolVersion reported by McpServer.initialize. */
    const val PROTOCOL_VERSION = "2025-06-18"

    /** MCP serverInfo.name. */
    const val SERVER_NAME = "omnicompanion"

    // ------------------------------------------------------------------ //
    // Termux RUN_COMMAND bridge (v5.0 UniversalAiBridge pattern)
    // ------------------------------------------------------------------ //

    /** Termux app package. */
    const val TERMUX_PACKAGE = "com.termux"

    /** Intent action for the Termux RUN_COMMAND API. */
    const val TERMUX_RUN_COMMAND = "com.termux.RUN_COMMAND"

    /** Component that receives RUN_COMMAND intents. */
    const val TERMUX_RUN_COMMAND_SERVICE = "com.termux/com.termux.app.RunCommandService"

    /** Extra: absolute path of the script/binary to execute. */
    const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"

    /** Extra: String[] of arguments passed to the script. */
    const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"

    /** Extra: working directory for the command (Termux home). */
    const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"

    /** Extra: run the command in a background session. */
    const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"

    /** Termux usr/bin prefix — handy for composing script paths. */
    const val TERMUX_PREFIX_BIN = "/data/data/com.termux/files/usr/bin"
}
