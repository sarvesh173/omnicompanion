package com.personal.omnicompanion.server

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.app.RecoverableSecurityException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.personal.omnicompanion.BuildConfig
import com.personal.omnicompanion.ai.LocalEdgeLlmBridge
import com.personal.omnicompanion.ai.TorchController
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.Constants
import com.personal.omnicompanion.core.DeviceState
import com.personal.omnicompanion.core.FakeCall
import com.personal.omnicompanion.core.PermissionManager
import com.personal.omnicompanion.core.PermissionRegistry
import com.personal.omnicompanion.core.Prefs
import com.personal.omnicompanion.core.RootBridge
import com.personal.omnicompanion.core.RuntimePermissions
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.network.TransportFailoverManager
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver
import com.personal.omnicompanion.service.AutomationAccessibilityService
import com.personal.omnicompanion.service.CompanionInputMethodService
import com.personal.omnicompanion.service.NotificationStreamService
import com.personal.omnicompanion.tools.AlarmScheduler
import com.personal.omnicompanion.tools.DndController
import com.personal.omnicompanion.tools.HealthBridge
import com.personal.omnicompanion.tools.JobEngine
import com.personal.omnicompanion.tools.NotifySender
import com.personal.omnicompanion.tools.ScreenTimeArchivist
import com.personal.omnicompanion.tools.SensorBridge
import com.personal.omnicompanion.tools.WallpaperTools
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Single source of truth mapping MCP_TOOLS.md catalog to Kotlin APIs.
 *
 * Exposes the 87-tool catalog (15 categories, doc order §3→§17 pinned) and
 * the blocking dispatch from `tools/call` to the v4.0/v6.0 backend APIs
 * (DeviceState, ShizukuBridge, accessibility/IME/notification services,
 * TorchController, ScreenshotManager, LocalEdgeLlmBridge, PackageManager,
 * AudioManager, …). Every result is one or more `text` content blocks;
 * only `screenshot_capture` additionally appends an `image` block.
 *
 * Threading: [callTool] is blocking and may run on any thread; long-running
 * ops (screenshot, shell, LLM inference) execute synchronously on the calling
 * thread — the Ktor /mcp route runs on its own dispatcher. Callback-style APIs
 * are bridged with [CountDownLatch] (10s-class timeouts).
 *
 * Failure contract: contractual failure modes return `isError:true` text
 * starting with `ERROR: `; uncaught exceptions are scrubbed to one sentence
 * (no stack traces leak). Unknown tool names throw [IllegalArgumentException]
 * which McpServer maps to JSON-RPC -32602.
 *
 * Stateless, thread-safe object — no mutable shared state beyond immutable
 * lazily-built descriptors and the idempotent TorchController bootstrap.
 */
object McpToolRegistry {

    // ------------------------------------------------------------------ //
    // Result type + helpers
    // ------------------------------------------------------------------ //

    data class McpToolResult(val content: JSONArray, val isError: Boolean)

    /** One text content block: [{type:"text", text:<text>}]. */
    fun textResult(text: String, isError: Boolean = false): McpToolResult {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", text))
        return McpToolResult(content, isError)
    }

    private fun errorResult(message: String): McpToolResult =
        textResult("ERROR: $message", isError = true)

    // ------------------------------------------------------------------ //
    // Catalog descriptors (MCP_TOOLS.md §3→§14, exact order & schemas)
    // ------------------------------------------------------------------ //

    private const val EMPTY_SCHEMA =
        """{"type":"object","properties":{},"required":[],"additionalProperties":false}"""

    private fun tool(
        name: String,
        title: String,
        description: String,
        schemaJson: String,
        readOnly: Boolean? = null,
        destructive: Boolean? = null,
        idempotent: Boolean = false
    ): JSONObject = JSONObject()
        .put("name", name)
        .put("title", title)
        .put("description", description)
        .put("inputSchema", JSONObject(schemaJson))
        .put(
            "annotations",
            JSONObject()
                .put("readOnlyHint", readOnly == true)
                .put("destructiveHint", destructive == true)
                .put("idempotentHint", idempotent)
                .put("openWorldHint", false)
        )

    private val descriptors: List<JSONObject> by lazy {
        listOf(
            // ---- §3 device (7) ----
            tool(
                "device_status", "Device status",
                "Report a consolidated live telemetry snapshot of the device.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "device_info", "Device info",
                "Report static device identity and build metadata.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "battery_status", "Battery status",
                "Report battery level, charging state and temperature.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "screen_state", "Screen state",
                "Report whether the screen is interactive and its brightness.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "screen_lock", "Screen lock",
                "Lock the screen immediately.",
                EMPTY_SCHEMA
            ),
            tool(
                "screen_wake", "Screen wake",
                "Wake the screen if it is off.",
                EMPTY_SCHEMA, idempotent = true
            ),
            tool(
                "reboot", "Reboot",
                "Reboot the device now into the selected mode.",
                """{"type":"object","properties":{"mode":{"type":"string","enum":["normal","recovery","bootloader"],"default":"normal","description":"Reboot destination"}},"required":[],"additionalProperties":false}""",
                destructive = true
            ),
            // ---- §4 apps (3) ----
            tool(
                "apps_list", "Apps list",
                "List installed apps with an optional filter.",
                """{"type":"object","properties":{"include_system":{"type":"boolean","default":true,"description":"Include preinstalled system apps"},"filter":{"type":"string","default":"","description":"Case-insensitive substring on package name or app label"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "app_launch", "App launch",
                "Launch an installed app by package name.",
                """{"type":"object","properties":{"package":{"type":"string","description":"Android package name, e.g. com.android.chrome"}},"required":["package"],"additionalProperties":false}"""
            ),
            tool(
                "app_info", "App info",
                "Report version, permission and install metadata for one app.",
                """{"type":"object","properties":{"package":{"type":"string","description":"Android package name to inspect"}},"required":["package"],"additionalProperties":false}""",
                readOnly = true
            ),
            // ---- §5 notifications (3) ----
            tool(
                "notifications_list", "Notifications list",
                "List currently posted notifications.",
                """{"type":"object","properties":{"package":{"type":"string","default":"","description":"Filter by posting app package"},"limit":{"type":"integer","minimum":1,"maximum":500,"default":50,"description":"Max items returned"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "notifications_dismiss", "Dismiss notification",
                "Dismiss one notification by its key.",
                """{"type":"object","properties":{"key":{"type":"string","description":"NotifItem.key from notifications_list"}},"required":["key"],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "notifications_clear_all", "Clear notifications",
                "Dismiss all posted notifications.",
                EMPTY_SCHEMA, destructive = true
            ),
            // ---- §6 torch (3) ----
            tool("torch_on", "Torch on", "Turn on the camera torch.", EMPTY_SCHEMA, idempotent = true),
            tool("torch_off", "Torch off", "Turn off the camera torch.", EMPTY_SCHEMA, idempotent = true),
            tool("torch_toggle", "Torch toggle", "Flip the camera torch to its opposite state.", EMPTY_SCHEMA),
            // ---- §7 screenshot (1) ----
            tool(
                "screenshot_capture", "Screenshot capture",
                "Capture the screen, save it to storage and optionally return the image inline.",
                """{"type":"object","properties":{"format":{"type":"string","enum":["png","webp"],"default":"png","description":"Output encoding"},"quality":{"type":"integer","minimum":1,"maximum":100,"default":90,"description":"WebP quality; ignored for png"},"include_image":{"type":"boolean","default":false,"description":"Append an image content block with base64 bytes"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            // ---- §8 files (4) ----
            tool(
                "files_list", "Files list",
                "List entries of a directory at an absolute path.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Absolute directory path to list"}},"required":["path"],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "files_read", "Files read",
                "Read a bounded text file at an absolute path.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path"},"max_bytes":{"type":"integer","minimum":64,"maximum":262144,"default":8192,"description":"Byte cap; longer files are truncated with a trailing (truncated) marker"}},"required":["path"],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "files_write", "Files write",
                "Write or append text to a file at an absolute path.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path; parent dirs are created"},"content":{"type":"string","description":"UTF-8 text to write"},"append":{"type":"boolean","default":false,"description":"Append instead of overwrite"}},"required":["path","content"],"additionalProperties":false}"""
            ),
            tool(
                "files_delete", "Files delete",
                "Delete a file or empty directory at an absolute path.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Absolute file or empty-directory path"}},"required":["path"],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "files_read_bytes", "Files read bytes",
                "Read a bounded binary file at an absolute path, returning base64 data.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path"},"max_bytes":{"type":"integer","minimum":64,"maximum":2097152,"default":262144,"description":"Byte cap; truncated flag set when the file is longer"}},"required":["path"],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "files_upload", "Files upload",
                "Write base64-decoded bytes to a file at an absolute path.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path; parent dirs are created"},"data_base64":{"type":"string","description":"Base64-encoded bytes to write"},"append":{"type":"boolean","default":false,"description":"Append instead of overwrite"}},"required":["path","data_base64"],"additionalProperties":false}"""
            ),
            tool(
                "media_list", "Media list",
                "List media-store items of a type, newest first.",
                """{"type":"object","properties":{"type":{"type":"string","enum":["image","video","audio"],"default":"image","description":"Media collection to list"},"limit":{"type":"integer","minimum":1,"maximum":500,"default":50,"description":"Max items returned"},"offset":{"type":"integer","minimum":0,"default":0,"description":"Rows to skip before the first returned item"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "media_read", "Media read",
                "Read a media-store item by content URI; images return an inline image block.",
                """{"type":"object","properties":{"uri":{"type":"string","description":"content:// URI from media_list or media_write"},"max_bytes":{"type":"integer","minimum":64,"maximum":2097152,"default":2097152,"description":"Byte cap; truncated flag set when the item is longer"}},"required":["uri"],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "media_write", "Media write",
                "Insert base64-decoded bytes as a new media-store item.",
                """{"type":"object","properties":{"name":{"type":"string","description":"Display name for the new item"},"mime":{"type":"string","description":"MIME type, e.g. image/png"},"data_base64":{"type":"string","description":"Base64-encoded bytes to write"},"relative_path":{"type":"string","description":"Optional RELATIVE_PATH; defaults by mime type"}},"required":["name","mime","data_base64"],"additionalProperties":false}"""
            ),
            tool(
                "media_rename", "Media rename",
                "Rename a media-store item by content URI.",
                """{"type":"object","properties":{"uri":{"type":"string","description":"content:// URI to rename"},"name":{"type":"string","description":"New display name"}},"required":["uri","name"],"additionalProperties":false}"""
            ),
            tool(
                "media_delete", "Media delete",
                "Delete a media-store item by content URI.",
                """{"type":"object","properties":{"uri":{"type":"string","description":"content:// URI to delete"}},"required":["uri"],"additionalProperties":false}""",
                destructive = true
            ),
            // ---- §9 clipboard (2) ----
            tool(
                "clipboard_get", "Clipboard get",
                "Read the current clipboard text.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "clipboard_set", "Clipboard set",
                "Place text on the clipboard.",
                """{"type":"object","properties":{"text":{"type":"string","description":"Text to place on the clipboard"}},"required":["text"],"additionalProperties":false}""",
                idempotent = true
            ),
            // ---- §10 IME & input (8) ----
            tool(
                "ime_enable", "IME enable",
                "Enable the companion IME and show its keyboard.",
                """{"type":"object","properties":{"show":{"type":"boolean","default":true,"description":"Also bring up the soft keyboard"}},"required":[],"additionalProperties":false}"""
            ),
            tool(
                "ime_type", "IME type",
                "Type text into the focused field through the companion IME.",
                """{"type":"object","properties":{"text":{"type":"string","description":"Raw text to commit at the cursor"}},"required":["text"],"additionalProperties":false}"""
            ),
            tool(
                "input_tap", "Input tap",
                "Tap the screen at pixel coordinates.",
                """{"type":"object","properties":{"x":{"type":"integer","minimum":0,"description":"Tap x in pixels"},"y":{"type":"integer","minimum":0,"description":"Tap y in pixels"}},"required":["x","y"],"additionalProperties":false}"""
            ),
            tool(
                "input_long_press", "Input long press",
                "Press and hold the screen at pixel coordinates.",
                """{"type":"object","properties":{"x":{"type":"integer","minimum":0,"description":"Press x in pixels"},"y":{"type":"integer","minimum":0,"description":"Press y in pixels"},"duration_ms":{"type":"integer","minimum":100,"maximum":10000,"default":800,"description":"Hold duration"}},"required":["x","y"],"additionalProperties":false}"""
            ),
            tool(
                "input_swipe", "Input swipe",
                "Swipe the screen from one point to another.",
                """{"type":"object","properties":{"x1":{"type":"integer","minimum":0,"description":"Start x"},"y1":{"type":"integer","minimum":0,"description":"Start y"},"x2":{"type":"integer","minimum":0,"description":"End x"},"y2":{"type":"integer","minimum":0,"description":"End y"},"duration_ms":{"type":"integer","minimum":50,"maximum":10000,"default":300,"description":"Swipe duration"}},"required":["x1","y1","x2","y2"],"additionalProperties":false}"""
            ),
            tool(
                "input_key", "Input key",
                "Press a system navigation key.",
                """{"type":"object","properties":{"key":{"type":"string","enum":["home","back","recents","notifications","quick_settings"],"description":"Navigation key to press"}},"required":["key"],"additionalProperties":false}"""
            ),
            tool(
                "input_text", "Input text",
                "Replace the text of the focused editable field via accessibility.",
                """{"type":"object","properties":{"text":{"type":"string","description":"Replacement text for the focused editable field"}},"required":["text"],"additionalProperties":false}"""
            ),
            tool(
                "input_scroll", "Input scroll",
                "Scroll the current view in one direction.",
                """{"type":"object","properties":{"direction":{"type":"string","enum":["up","down","left","right"],"description":"Scroll direction"}},"required":["direction"],"additionalProperties":false}"""
            ),
            // ---- §11 media (5) ----
            tool(
                "volume_set", "Volume set",
                "Set the volume level of an audio stream.",
                """{"type":"object","properties":{"stream":{"type":"string","enum":["music","ring","alarm","notification","system","voice_call"],"default":"music","description":"Audio stream"},"volume":{"type":"integer","minimum":0,"maximum":15,"description":"Target level"},"show_ui":{"type":"boolean","default":false,"description":"Show the system volume UI"}},"required":["volume"],"additionalProperties":false}""",
                idempotent = true
            ),
            tool(
                "volume_get", "Volume get",
                "Report the current and maximum volume of an audio stream.",
                """{"type":"object","properties":{"stream":{"type":"string","enum":["music","ring","alarm","notification","system","voice_call"],"default":"music","description":"Audio stream"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "media_key", "Media key",
                "Send a media playback key to the active media app.",
                """{"type":"object","properties":{"key":{"type":"string","enum":["play_pause","play","pause","next","previous","stop"],"description":"Media key to send"}},"required":["key"],"additionalProperties":false}"""
            ),
            tool(
                "tts_speak", "TTS speak",
                "Speak text aloud on the device.",
                """{"type":"object","properties":{"text":{"type":"string","description":"Text to synthesize and speak"}},"required":["text"],"additionalProperties":false}"""
            ),
            tool(
                "vibrate", "Vibrate",
                "Vibrate the device for a duration.",
                """{"type":"object","properties":{"duration_ms":{"type":"integer","minimum":10,"maximum":5000,"default":300,"description":"Vibration length"}},"required":[],"additionalProperties":false}"""
            ),
            // ---- §12 shell (5) ----
            tool(
                "root_status", "Root status",
                "Detect su/Magisk and probe grant.",
                "{\"type\":\"object\",\"properties\":{}}"
            ),
            tool(
                "root_appops_get", "Root appops get",
                "Get an appops value via root.",
                "{\"type\":\"object\",\"properties\":{\"op\":{\"type\":\"string\"},\"package\":{\"type\":\"string\"}},\"required\":[\"op\"],\"additionalProperties\":false}",
                readOnly = true
            ),
            tool(
                "root_pm_install", "Root pm install",
                "Install an APK via pm install under root.",
                "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"},\"flags\":{\"type\":\"string\"}},\"required\":[\"path\"],\"additionalProperties\":false}",
                destructive = true
            ),
            tool(
                "root_reboot", "Root reboot",
                "Reboot via root into system/recovery/bootloader.",
                "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"system\",\"recovery\",\"bootloader\"]}},\"required\":[\"mode\"],\"additionalProperties\":false}",
                destructive = true
            ),
            tool(
                "root_selinux", "Root selinux",
                "Get or set SELinux mode via root.",
                "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"get\",\"enforce\",\"permissive\"]}},\"required\":[\"action\"],\"additionalProperties\":false}",
                destructive = true
            ),
            tool(
                "root_exec", "Root exec",
                "Run a command via su (root-gated).",
                """{"type":"object","properties":{"command":{"type":"string"},"timeout_ms":{"type":"integer"}},"required":["command"],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "root_appops_set", "Root appops set",
                "Set an appops value via root.",
                """{"type":"object","properties":{"op":{"type":"string"},"value":{"type":"string","enum":["allow","ignore","deny","default"]}},"required":["op","value"],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "shell_exec", "Shell exec",
                "Run a privileged shell command via Shizuku and return its output.",
                """{"type":"object","properties":{"command":{"type":"string","description":"Shell command line executed as uid 2000 via Shizuku"},"timeout_ms":{"type":"integer","minimum":1000,"maximum":60000,"default":10000,"description":"Hard timeout; timed-out runs report exit: -2"}},"required":["command"],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "termux_run", "Termux run",
                "Run a command inside the Termux environment.",
                """{"type":"object","properties":{"path":{"type":"string","description":"Executable inside Termux, e.g. /data/data/com.termux/files/usr/bin/bash"},"args":{"type":"array","items":{"type":"string"},"default":[],"description":"Arguments passed to the executable"},"workdir":{"type":"string","default":"","description":"Optional working directory inside Termux"}},"required":["path"],"additionalProperties":false}"""
            ),
            tool(
                "settings_get", "Settings get",
                "Read one Android settings value via Shizuku.",
                """{"type":"object","properties":{"domain":{"type":"string","enum":["secure","global","system"],"default":"secure","description":"Settings table"},"key":{"type":"string","description":"Setting key to read"}},"required":["key"],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "settings_put", "Settings put",
                "Write one Android settings value via Shizuku.",
                """{"type":"object","properties":{"domain":{"type":"string","enum":["secure","global","system"],"default":"secure","description":"Settings table"},"key":{"type":"string","description":"Setting key to write"},"value":{"type":"string","description":"Value in string form, e.g. 1 or null"}},"required":["key","value"],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "logcat_tail", "Logcat tail",
                "Dump the last logcat lines via Shizuku.",
                """{"type":"object","properties":{"lines":{"type":"integer","minimum":10,"maximum":2000,"default":200,"description":"Number of recent lines"},"filter":{"type":"string","default":"","description":"Case-insensitive substring filter on each line"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            // ---- §13 security (4) ----
            tool(
                "permissions_status", "Permissions status",
                "Report grant state of the app's critical permissions.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "permissions_grant_all", "Grant all permissions",
                "Batch-grant every missing dangerous permission via root (su) when enabled, else Shizuku.",
                """{"type":"object","properties":{"dry_run":{"type":"boolean","default":false,"description":"Report the grant plan without executing it"}},"required":[],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "device_admin_status", "Device admin status",
                "Report whether device admin is active.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "device_admin_activate", "Device admin activate",
                "Request device-admin activation from the user.",
                EMPTY_SCHEMA, destructive = true
            ),
            // ---- §14 services (8) ----
            tool(
                "accessibility_status", "Accessibility status",
                "Report whether the automation accessibility service is connected.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "accessibility_enable", "Accessibility enable",
                "Re-enable the automation accessibility service via root/Shizuku privileged settings writes.",
                EMPTY_SCHEMA, destructive = true
            ),
            tool(
                "notification_listener_status", "Notification listener status",
                "Report whether the notification listener is connected.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "termux_bridge_status", "Termux bridge status",
                "Report whether Termux and its RUN_COMMAND bridge are available.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "gateway_status", "Gateway status",
                "Report the 3-tier relay transport state.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "local_llm_status", "Local LLM status",
                "Report the on-device LLM engine state.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "local_llm_prompt", "Local LLM prompt",
                "Answer a prompt with the on-device LLM synchronously.",
                """{"type":"object","properties":{"prompt":{"type":"string","description":"Prompt text to answer on-device"}},"required":["prompt"],"additionalProperties":false}"""
            ),
            tool(
                "needle_info", "Needle info",
                "Report inbuilt Needle3 model assets: presence, verified sizes/hashes, total bytes, engine source.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "needle_ensure", "Needle ensure",
                "Extract inbuilt Needle3 assets to internal storage and verify sizes/hashes (idempotent).",
                EMPTY_SCHEMA
            ),
            tool(
                "needle_jni_status", "Needle JNI status",
                "Report inbuilt Needle3 JNI engine state: library available, model loaded, model count, last error.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "needle_complete_jni", "Needle complete (JNI)",
                "Run one in-process Needle3 completion via JNI (loads verified .cact once). Returns null/error text if engine unavailable.",
                """{"type":"object","properties":{"prompt":{"type":"string","description":"Prompt text"},"max_new_tokens":{"type":"integer","minimum":1,"maximum":512,"default":64,"description":"Max response tokens"}},"required":["prompt"],"additionalProperties":false}"""
            ),
            tool(
                "ui_nodes_dump", "UI nodes dump",
                "Dump the accessibility node tree (text/desc/id/class/clickable/bounds) for grounded taps.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "ui_observe_verified", "UI observe (verified)",
                "Observe the current screen via accessibility: epoch, stability and band-filtered visible texts (optionally q-filtered, char-capped). Locked keyguard is refused, never PIN-entered.",
                """{"type":"object","properties":{"timeout_ms":{"type":"integer","minimum":500,"maximum":15000,"default":4000,"description":"Stability poll budget"},"q":{"type":"string","default":"","description":"Case-insensitive substring filter on visible texts"},"screenshot_fallback":{"type":"boolean","default":false,"description":"On null accessibility root, return a screenshot image block instead of an error"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "tap_verified", "Tap (verified)",
                "Tap x/y or a fresh q-resolved target, then poll until the screen verifiably changes (expect_text/expect_package). Refuses destructive taps without confirm, keyguard-locked devices, rotated displays and same-screen tap loops.",
                """{"type":"object","properties":{"x":{"type":"integer","minimum":0,"description":"Tap x in pixels (or q)"},"y":{"type":"integer","minimum":0,"description":"Tap y in pixels (or q)"},"q":{"type":"string","default":"","description":"Fresh-dump substring (text/desc/id, case-insensitive) resolved to a center tap"},"clickable_only":{"type":"boolean","default":false,"description":"q must match a clickable node"},"expect_text":{"type":"string","default":"","description":"Visible text that must appear after the tap"},"expect_package":{"type":"string","default":"","description":"Foreground package that must match after the tap"},"timeout_ms":{"type":"integer","minimum":500,"maximum":15000,"default":4000,"description":"Verification poll budget"},"destructive":{"type":"boolean","default":false,"description":"Mark destructive: keyguard gate + confirm required"},"confirm":{"type":"boolean","default":false,"description":"Required when destructive=true"}},"required":[],"additionalProperties":false}""",
                destructive = true
            ),
            tool(
                "type_verified", "Type (verified)",
                "Replace the focused editable field's text via accessibility and read it back for verification.",
                """{"type":"object","properties":{"text":{"type":"string","description":"Replacement text for the focused editable field"},"expect_text":{"type":"string","description":"Expected read-back text; defaults to text"}},"required":["text"],"additionalProperties":false}"""
            ),
            tool(
                "scroll_until_verified", "Scroll until (verified)",
                "Scroll in a direction until until_text appears, the view stops changing twice (end), or max_scrolls is reached.",
                """{"type":"object","properties":{"direction":{"type":"string","enum":["down","up","left","right"],"description":"Scroll direction"},"until_text":{"type":"string","default":"","description":"Stop when this visible text appears (case-insensitive)"},"max_scrolls":{"type":"integer","minimum":0,"maximum":60,"default":20,"description":"Scroll budget"},"collect":{"type":"boolean","default":false,"description":"Collect deduped texts from every screen visited"}},"required":["direction"],"additionalProperties":false}"""
            ),
            tool(
                "logs_recent", "Logs recent",
                "Report recent app events and the last crash.",
                """{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":200,"default":50,"description":"Max events returned"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "bridge_info", "Bridge info",
                "Report the MCP server endpoints and adb forwarding instructions.",
                EMPTY_SCHEMA, readOnly = true
            ),
            // ---- v6.5.0 §15 · Alarm & Do Not Disturb (10 tools) ----
            tool(
                "alarm_set", "Alarm set",
                "Schedule an alarm: at (epoch ms) | in_minutes | hour+minutes. Custom sound specs: \"alarm\", \"ringtone\", \"notification\", \"silent\", \"file:<rel-path under filesDir/alarms>\", or any content:// URI. snooze_minutes pre-arms the delay; repeat_daily re-arms daily.",
                """{"type":"object","properties":{"id":{"type":"string","description":"stable id (used by cancel/snooze)"},"label":{"type":"string","default":"Alarm"},"at":{"type":"integer","description":"trigger time, epoch milliseconds"},"in_minutes":{"type":"integer","minimum":1,"description":"relative trigger"},"hour":{"type":"integer","minimum":0,"maximum":23},"minutes":{"type":"integer","minimum":0,"maximum":59},"sound":{"type":"string","default":"alarm"},"snooze_minutes":{"type":"integer","default":5},"vibrate":{"type":"boolean","default":true},"repeat_daily":{"type":"boolean","default":false}},"required":[],"additionalProperties":false}"""
            ),
            tool(
                "alarm_timer_set", "Timer set",
                "One-shot countdown timer that rings like an alarm (minutes from now).",
                """{"type":"object","properties":{"label":{"type":"string","default":"Timer"},"minutes":{"type":"integer","minimum":1},"sound":{"type":"string","default":"alarm"}},"required":["minutes"],"additionalProperties":false}"""
            ),
            tool(
                "alarm_routine_set", "Routine set",
                "Schedule a repeating routine: one alarm per selected ISO day (1=Mon..7=Sun) at hour:minutes, re-armed weekly.",
                """{"type":"object","properties":{"routine_id":{"type":"string"},"label":{"type":"string","default":"Routine"},"hour":{"type":"integer","minimum":0,"maximum":23},"minutes":{"type":"integer","minimum":0,"maximum":59},"days":{"type":"array","items":{"type":"integer","minimum":1,"maximum":7},"description":"ISO weekdays 1=Mon..7=Sun"},"sound":{"type":"string","default":"alarm"},"snooze_minutes":{"type":"integer","default":5},"vibrate":{"type":"boolean","default":true}},"required":["hour","minutes","days"],"additionalProperties":false}"""
            ),
            tool(
                "alarm_snooze", "Alarm snooze",
                "Delay the ringing (or fired) alarm by N minutes. Defaults to the alarm's own snooze_minutes.",
                """{"type":"object","properties":{"id":{"type":"string","description":"alarm id; defaults to the ringing one"},"minutes":{"type":"integer","minimum":1,"description":"override snooze length"}},"required":[],"additionalProperties":false}"""
            ),
            tool(
                "alarm_stop", "Alarm stop",
                "Silence the currently ringing alarm immediately (sound, vibration, notification, wake lock).",
                EMPTY_SCHEMA
            ),
            tool(
                "alarm_cancel", "Alarm cancel",
                "Cancel one alarm by id; a routine id cancels all of its weekday arms.",
                """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"],"additionalProperties":false}"""
            ),
            tool(
                "alarm_list", "Alarm list",
                "Live alarm inventory: all stored alarms, exact-alarm capability, ringing state.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "alarm_set_in_clock_app", "Insert into Clock app",
                "Insert an alarm into the stock Clock app via ACTION_SET_ALARM (the SET_ALARM permission flow).",
                """{"type":"object","properties":{"hour":{"type":"integer","minimum":0,"maximum":23},"minutes":{"type":"integer","minimum":0,"maximum":59},"message":{"type":"string","default":"OmniCompanion"},"skip_ui":{"type":"boolean","default":true}},"required":["hour","minutes"],"additionalProperties":false}"""
            ),
            tool(
                "alarm_request_exact_access", "Request exact-alarm access",
                "Open Settings › Alarms & reminders so the user can grant SCHEDULE_EXACT_ALARM (once).",
                EMPTY_SCHEMA
            ),
            tool(
                "dnd_set", "Do Not Disturb set",
                "Set DND mode: none (total silence) | priority | alarms | all (DND off).",
                """{"type":"object","properties":{"mode":{"type":"string","enum":["none","priority","alarms","all"]}},"required":["mode"],"additionalProperties":false}"""
            ),
            tool(
                "dnd_status", "DND status",
                "Report the current Do Not Disturb mode + access state.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "dnd_request_access", "Request DND access",
                "Open Settings › Do Not Disturb access so the user can grant ACCESS_NOTIFICATION_POLICY (once).",
                EMPTY_SCHEMA
            ),
            // ---- v6.5.0 §16 · Agent notifications, automation jobs, screen time (7 tools) ----
            tool(
                "notify_send", "Notify send",
                "Raise a local notification to the user (\"Hey, this is the time.\"). big_text style for long bodies.",
                """{"type":"object","properties":{"title":{"type":"string"},"text":{"type":"string"},"id":{"type":"integer","description":"stable id to replace a previous banner"},"style":{"type":"string","enum":["text","big_text"],"default":"text"}},"required":["title","text"],"additionalProperties":false}"""
            ),
            tool(
                "notify_custom", "Notify custom",
                "Raise a big priority heads-up banner with color, timeout, importance and vibration.",
                """{"type":"object","properties":{"title":{"type":"string"},"text":{"type":"string"},"style":{"type":"string","enum":["text","big_text"],"default":"big_text"},"color":{"type":["integer","string"],"description":"Color int or #RRGGBB"},"timeout_ms":{"type":"integer"},"id":{"type":"integer"},"importance":{"type":"string","enum":["high","max"],"default":"high"},"vibrate":{"type":"boolean","default":true}},"required":["title","text"],"additionalProperties":false}"""
            ),
            tool(
                "fake_call_start", "Fake call start",
                "Simulate an incoming call on this device.",
                "{\"type\":\"object\",\"properties\":{\"caller_name\":{\"type\":\"string\"},\"caller_number\":{\"type\":\"string\"},\"audio_path_rel\":{\"type\":\"string\"},\"duration_ms\":{\"type\":\"integer\"}},\"required\":[\"caller_name\",\"caller_number\",\"audio_path_rel\"],\"additionalProperties\":false}",
                destructive = true
            ),
            tool(
                "fake_call_end", "Fake call end",
                "Disconnect the simulated incoming call.",
                EMPTY_SCHEMA
            ),
            tool(
                "jobs_set", "Automation job set",
                "Register a background automation (MCP cron): {\"every_minutes\":N} or {\"daily\":[h,m]} + action (screentime_snapshot | notify | none). Chained exact re-arm; survives reboot.",
                """{"type":"object","properties":{"id":{"type":"string"},"label":{"type":"string","default":"job"},"trigger":{"type":"object","description":"{\"every_minutes\":30} or {\"daily\":[3,0]}"},"action":{"type":"string","enum":["screentime_snapshot","notify","none"]},"payload":{"type":"object","description":"action options: days (snapshot window), title/text (notify)"}},"required":["trigger","action"],"additionalProperties":false}"""
            ),
            tool(
                "jobs_list", "Automation jobs list",
                "List active automation jobs with their next fire time and run counters.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "jobs_run_now", "Automation job run now",
                "Execute a job immediately (test / on-demand) — records into the result queue.",
                """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"],"additionalProperties":false}"""
            ),
            tool(
                "jobs_cancel", "Automation job cancel",
                "Cancel a background automation job by id.",
                """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"],"additionalProperties":false}"""
            ),
            tool(
                "jobs_results", "Automation results",
                "The completed-run queue (\"task complete, take the data\"): artifact paths + summaries since the agent's last pull.",
                """{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":50,"default":20}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "screentime_snapshot", "Screen-time snapshot",
                "Aggregate per-app foreground time (last N days) and pack it into the persistent archive zip — protects history Android auto-deletes after ~10 days.",
                """{"type":"object","properties":{"days":{"type":"integer","minimum":1,"maximum":7,"default":1}},"required":[],"additionalProperties":false}"""
            ),
            tool(
                "screentime_latest", "Screen-time latest",
                "Return the most recent screen-time snapshot JSON.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "screentime_archive_info", "Screen-time archive info",
                "Archive zip path/size + usage-access state (for the agent's file pull).",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "screentime_request_access", "Request usage access",
                "Open Settings › Usage access so the user can grant PACKAGE_USAGE_STATS (once).",
                EMPTY_SCHEMA
            ),
            // ---- v6.5.0 §17 · Health Connect, hardware sensors, wallpaper (5 tools) ----
            tool(
                "health_status", "Health permissions status",
                "Report the Health Connect tier: which android.permission.health.* READ/WRITE grants are currently allowed (body temperature, heart rate, sleep, exercise, nutrition, blood pressure, glucose, SpO2, …).",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "health_request_access", "Request health access",
                "Open the Health Connect › App permissions screen so the user can grant the health.* tier (body temperature, heart rate, steps, sleep, …).",
                EMPTY_SCHEMA
            ),
            tool(
                "sensors_list", "Sensors list",
                "List the health-relevant hardware sensors present on this device (heart rate, ambient temperature, humidity, pressure, light, step counter, accelerometer, …) with vendor/resolution metadata.",
                EMPTY_SCHEMA, readOnly = true
            ),
            tool(
                "sensors_read", "Sensors read",
                "One-shot sample of every available sensor in the health-relevant set (up to timeout ms). Absent sensors are reported honestly, never faked.",
                """{"type":"object","properties":{"timeout_ms":{"type":"integer","minimum":500,"maximum":5000,"default":2500,"description":"Collection window"}},"required":[],"additionalProperties":false}""",
                readOnly = true
            ),
            tool(
                "wallpaper_set", "Wallpaper set",
                "Set an image (absolute file path or content:// URI) as the system and/or lock wallpaper. target: system | lock | both.",
                """{"type":"object","properties":{"path":{"type":"string","description":"absolute image path or content:// URI"},"target":{"type":"string","enum":["system","lock","both"],"default":"both"}},"required":["path"],"additionalProperties":false}"""
            )
        )
    }

    /** Dispatch names = the 80 catalog names (REST /api/location covers location). */
    private val dispatchableNames: Set<String> by lazy {
        descriptors.map { it.getString("name") }.toSet()
    }

    /** 80 tool descriptors in MCP_TOOLS.md order (§3→§17), single page. */
    fun listTools(): JSONArray = JSONArray(descriptors)

    // ------------------------------------------------------------------ //
    // Dispatch
    // ------------------------------------------------------------------ //

    /**
     * Blocking tool dispatch. May be called from any thread. Unknown names
     * throw [IllegalArgumentException] — McpServer maps that to -32602. All
     * other exceptions are caught and returned as `ERROR: …` isError text.
     */
    fun callTool(context: Context, name: String, args: JSONObject): McpToolResult {
        if (name !in dispatchableNames) {
            throw IllegalArgumentException("Unknown tool: $name")
        }
        return try {
            dispatch(context.applicationContext, name, args)
        } catch (t: Throwable) {
            errorResult("${t.javaClass.simpleName}: ${t.message ?: "unknown error"}")
        }
    }

    private fun dispatch(context: Context, name: String, args: JSONObject): McpToolResult = when (name) {
        // device
        "device_status" -> implDeviceStatus(context)
        "device_info" -> implDeviceInfo(context)
        "battery_status" -> implBatteryStatus(context)
        "screen_state" -> implScreenState(context)
        "screen_lock" -> implScreenLock(context)
        "screen_wake" -> implScreenWake()
        "reboot" -> implReboot(args)
        // apps
        "apps_list" -> implAppsList(context, args)
        "app_launch" -> implAppLaunch(context, args)
        "app_info" -> implAppInfo(context, args)
        // notifications
        "notifications_list" -> implNotificationsList(args)
        "notifications_dismiss" -> implNotificationsDismiss(args)
        "notifications_clear_all" -> implNotificationsClearAll()
        // torch
        "torch_on" -> implTorch(context, true)
        "torch_off" -> implTorch(context, false)
        "torch_toggle" -> implTorch(context, null)
        // screenshot
        "screenshot_capture" -> implScreenshotCapture(context, args)
        // files
        "files_list" -> implFilesList(args)
        "files_read" -> implFilesRead(args)
        "files_write" -> implFilesWrite(args)
        "files_delete" -> implFilesDelete(args)
        "files_read_bytes" -> implFilesReadBytes(args)
        "files_upload" -> implFilesUpload(args)
        "media_list" -> implMediaList(context, args)
        "media_read" -> implMediaRead(context, args)
        "media_write" -> implMediaWrite(context, args)
        "media_rename" -> implMediaRename(context, args)
        "media_delete" -> implMediaDelete(context, args)
        // clipboard
        "clipboard_get" -> implClipboardGet(context)
        "clipboard_set" -> implClipboardSet(context, args)
        // IME & input
        "ime_enable" -> implImeEnable(context, args)
        "ime_type" -> implImeType(args)
        "input_tap" -> implInputTap(args)
        "input_long_press" -> implInputLongPress(args)
        "input_swipe" -> implInputSwipe(args)
        "input_key" -> implInputKey(args)
        "input_text" -> implInputText(args)
        "input_scroll" -> implInputScroll(args)
        // media
        "volume_set" -> implVolumeSet(context, args)
        "volume_get" -> implVolumeGet(context, args)
        "media_key" -> implMediaKey(context, args)
        "tts_speak" -> implTtsSpeak(args)
        "vibrate" -> implVibrate(context, args)
        // shell
        "root_status" -> implRootStatus(context)
        "root_exec" -> implRootExec(context, args)
        "root_appops_set" -> implRootAppopsSet(context, args)
        "root_appops_get" -> implRootAppopsGet(context, args)
        "root_pm_install" -> implRootPmInstall(context, args)
        "root_reboot" -> implRootReboot(context, args)
        "root_selinux" -> implRootSelinux(context, args)
        "shell_exec" -> implShellExec(context, args)
        "termux_run" -> implTermuxRun(context, args)
        "settings_get" -> implSettingsGet(context, args)
        "settings_put" -> implSettingsPut(context, args)
        "logcat_tail" -> implLogcatTail(args)
        // security
        "permissions_status" -> implPermissionsStatus(context)
        "permissions_grant_all" -> implPermissionsGrantAll(context, args)
        "device_admin_status" -> implDeviceAdminStatus(context)
        "device_admin_activate" -> implDeviceAdminActivate(context)
        // services
        "accessibility_status" -> implAccessibilityStatus(context)
        "accessibility_enable" -> implAccessibilityEnable(context)
        "notification_listener_status" -> textResult(
            JSONObject().put("connected", NotificationStreamService.connected()).toString()
        )
        "termux_bridge_status" -> implTermuxBridgeStatus(context)
        "gateway_status" -> implGatewayStatus()
        "local_llm_status" -> implLocalLlmStatus()
        "local_llm_prompt" -> implLocalLlmPrompt(args)
        "needle_info" -> implNeedleInfo(context)
        "needle_ensure" -> implNeedleEnsure(context)
        "needle_jni_status" -> implNeedleJniStatus(context)
        "needle_complete_jni" -> implNeedleCompleteJni(context, args)
        "ui_nodes_dump" -> implUiNodesDump(context)
        "ui_observe_verified" -> implUiObserveVerified(context, args)
        "tap_verified" -> implTapVerified(context, args)
        "type_verified" -> implTypeVerified(context, args)
        "scroll_until_verified" -> implScrollUntilVerified(context, args)
        "logs_recent" -> implLogsRecent(args)
        "bridge_info" -> implBridgeInfo(context)
        // v6.5.0 §15/§16 — alarm, DND, notify, automation jobs, screen time
        "alarm_set" -> implAlarmSet(context, args)
        "alarm_timer_set" -> implAlarmTimerSet(context, args)
        "alarm_routine_set" -> implAlarmRoutineSet(context, args)
        "alarm_snooze" -> textResult(AlarmScheduler.snooze(context, args.optString("id").takeIf { it.isNotEmpty() }, args.optInt("minutes", -1).takeIf { it > 0 }).toString())
        "alarm_stop" -> textResult(AlarmScheduler.stopRinging(context).toString())
        "alarm_cancel" -> textResult(AlarmScheduler.cancel(context, requiredString(args, "id")).toString())
        "alarm_list" -> textResult(AlarmScheduler.status(context).toString())
        "alarm_set_in_clock_app" -> implAlarmClockApp(context, args)
        "alarm_request_exact_access" -> { AlarmScheduler.requestExactAlarmAccess(context); textResult("Settings › Alarms & reminders opened — the user grants once") }
        "dnd_set" -> textResult(DndController.setMode(context, requiredString(args, "mode")).toString())
        "dnd_status" -> implDndStatus(context)
        "dnd_request_access" -> { DndController.requestAccess(context); textResult("Settings › Do Not Disturb access opened — the user grants once") }
        "notify_send" -> implNotifySend(context, args)
        "notify_custom" -> implNotifyCustom(context, args)
        "fake_call_start" -> implFakeCallStart(context, args)
        "fake_call_end" -> implFakeCallEnd()
        "jobs_set" -> implJobsSet(context, args)
        "jobs_list" -> textResult(JobEngine.listJson(context).toString())
        "jobs_run_now" -> textResult(JobEngine.runNow(context, requiredString(args, "id")).toString())
        "jobs_cancel" -> textResult(JobEngine.cancel(context, requiredString(args, "id")).toString())
        "jobs_results" -> textResult(JobEngine.results(context, args.optInt("limit", 20)).toString())
        "screentime_snapshot" -> textResult(ScreenTimeArchivist.snapshot(context, args.optInt("days", 1)).toString())
        "screentime_latest" -> textResult(ScreenTimeArchivist.latest(context).toString())
        "screentime_archive_info" -> textResult(ScreenTimeArchivist.archiveInfo(context).toString())
        "screentime_request_access" -> { ScreenTimeArchivist.requestAccess(context); textResult("Settings › Usage access opened — the user grants once") }
        // v6.5.0 §17 — health connect, hardware sensors, wallpaper
        "health_status" -> textResult(HealthBridge.status(context).toString())
        "health_request_access" -> textResult(HealthBridge.requestAccess(context).toString())
        "sensors_list" -> textResult(SensorBridge.list(context).toString())
        "sensors_read" -> textResult(SensorBridge.read(context, args.optInt("timeout_ms", 2500)).toString())
        "wallpaper_set" -> textResult(WallpaperTools.set(context, requiredString(args, "path"), args.optString("target", "both")).toString())
        // task-mandated extra (not part of the catalog descriptors)
        else -> throw IllegalArgumentException("Unknown tool: $name")
    }

    // ------------------------------------------------------------------ //
    // Argument / backend helpers
    // ------------------------------------------------------------------ //

    private fun requiredString(args: JSONObject, key: String): String {
        val value = args.optString(key, "")
        if (value.isBlank()) throw IllegalArgumentException("missing required argument '$key'")
        return value
    }

    private fun absFile(path: String): File {
        require(path.isNotBlank() && path.startsWith("/") && !path.contains("..")) {
            "path must be absolute, non-blank and free of '..' traversal: '$path'"
        }
        return File(path)
    }

    /** POSIX single-quote shell escaping for `input text` fallbacks. */
    private fun shellQuote(raw: String): String = "'" + raw.replace("'", "'\\''") + "'"

    /** Shizuku preflight (binder liveness + permission) then exec; throws on failure. */
    private fun shizukuExec(command: String): ShizukuBridge.ExecResult {
        if (!ShizukuBridge.binderAlive()) {
            throw IllegalStateException("Shizuku not connected (binder dead; exec not attempted)")
        }
        if (!ShizukuBridge.permissionGranted()) {
            throw IllegalStateException("Shizuku permission not granted — grant it in the Shizuku manager app")
        }
        return ShizukuBridge.exec(command)
    }

    /**
     * Root-preferring privileged exec (settings/accessibility only — NEVER
     * implShellExec): root when opted-in + granted, else Shizuku.
     */
    private fun privilegedExec(context: Context, command: String): ShizukuBridge.ExecResult {
        val useRoot = try {
            Prefs.rootAutoEnable(context) && RootBridge.granted()
        } catch (_: Throwable) {
            false
        }
        return if (useRoot) RootBridge.exec(command) else shizukuExec(command)
    }

    private fun implAccessibilityEnable(context: Context): McpToolResult {
        val useRoot = try {
            Prefs.rootAutoEnable(context) && RootBridge.granted()
        } catch (_: Throwable) {
            false
        }
        return try {
            val ok: Boolean
            if (useRoot) {
                ok = RootBridge.ensureAccessibility()
            } else {
                // Shizuku fallback: colon-joined guarded write (same form as RootBridge).
                val comp = "com.personal.omnicompanion/.service.AutomationAccessibilityService"
                val cur = shizukuExec("settings get secure enabled_accessibility_services").stdout.trim()
                val base = cur.takeIf { it.isNotBlank() && it != "null" } ?: ""
                if (!base.split(':').contains(comp)) {
                    val joined = if (base.isEmpty()) comp else "$base:$comp"
                    shizukuExec("settings put secure enabled_accessibility_services \"$joined\"")
                }
                shizukuExec("settings put secure accessibility_enabled 1")
                ok = shizukuExec("settings get secure enabled_accessibility_services")
                    .stdout.contains("com.personal.omnicompanion")
            }
            if (ok) textResult(JSONObject()
                .put("enabled", true)
                .put("backend", if (useRoot) "root" else "shizuku")
                .toString())
            else errorResult("accessibility_enable failed — service not in enabled list after writes")
        } catch (t: Throwable) {
            errorResult(t.message ?: "accessibility_enable failed")
        }
    }

    private fun implAccessibilityStatus(context: Context): McpToolResult {
        val enabled = try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        } catch (_: Throwable) {
            null
        }
        // Root hints only (detect, no exec): su presence + Magisk app/binary.
        val root = try {
            RootBridge.detect(context, probeGranted = false)
        } catch (_: Throwable) {
            null
        }
        return textResult(
            JSONObject()
                .put("connected", AutomationAccessibilityService.connected())
                .put("enabled_services", enabled ?: "")
                .put("our_service_enabled", enabled?.contains("com.personal.omnicompanion") == true)
                .put("root_su_path", root?.suPath ?: "")
                .put("root_magisk_app", root?.magiskApp == true)
                .put("root_magisk_binary", root?.magiskBinary == true)
                .put("root_auto_enable", try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false })
                .toString()
        )
    }

    private val torchInitLock = Any()

    @Volatile
    private var torchInited = false

    private fun ensureTorch(context: Context) {
        if (torchInited) return
        synchronized(torchInitLock) {
            if (!torchInited) {
                TorchController.init(context)
                torchInited = true
            }
        }
    }

    // ------------------------------------------------------------------ //
    // §3 device
    // ------------------------------------------------------------------ //

    private fun implDeviceStatus(context: Context): McpToolResult {
        val telemetry = DeviceState.telemetryJson(context)
        telemetry.put(
            "server",
            JSONObject()
                .put("running", HttpServerEngine.running)
                .put("port", HttpServerEngine.port(context))
                .put("started_at_ms", HttpServerEngine.startedAtWallMs)
                .put(
                    "uptime_ms",
                    if (HttpServerEngine.running) System.currentTimeMillis() - HttpServerEngine.startedAtWallMs else 0L
                )
        )
        return textResult(telemetry.toString())
    }

    @Suppress("DEPRECATION")
    private fun implDeviceInfo(context: Context): McpToolResult {
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Throwable) {
            null
        }
        val json = JSONObject()
            .put("manufacturer", Build.MANUFACTURER)
            .put("brand", Build.BRAND)
            .put("model", Build.MODEL)
            .put("device", Build.DEVICE)
            .put("product", Build.PRODUCT)
            .put("board", Build.BOARD)
            .put("hardware", Build.HARDWARE)
            .put("build_id", Build.ID)
            .put("bootloader", Build.BOOTLOADER)
            .put("fingerprint", Build.FINGERPRINT)
            .put("android_version", Build.VERSION.RELEASE)
            .put("sdk_int", Build.VERSION.SDK_INT)
            .put("security_patch", Build.VERSION.SECURITY_PATCH)
            .put("supported_abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("android_id", androidId ?: JSONObject.NULL)
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("version_code", BuildConfig.VERSION_CODE)
            .put("lan_ip", DeviceState.lanIp())
            .put("wifi_ssid", DeviceState.wifiSsid(context) ?: JSONObject.NULL)
        return textResult(json.toString())
    }

    private fun implBatteryStatus(context: Context): McpToolResult {
        val (level, charging) = DeviceState.battery(context)
        return textResult(
            JSONObject()
                .put("level", level)
                .put("charging", charging)
                .put("temperature", DeviceState.batteryTemperature(context) ?: JSONObject.NULL)
                .toString()
        )
    }

    private fun implScreenState(context: Context): McpToolResult {
        val power = context.getSystemService(PowerManager::class.java)
        val json = JSONObject().put("interactive", power?.isInteractive ?: false)

        // brightness: local settings read first, Shizuku `settings get` fallback
        var brightness: Int? = try {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Throwable) {
            null
        }
        if (brightness == null) {
            brightness = try {
                val r = shizukuExec("settings get system screen_brightness")
                if (r.exitCode == 0) r.stdout.trim().toIntOrNull() else null
            } catch (_: Throwable) {
                null
            }
        }
        if (brightness != null) json.put("brightness", brightness)
        else json.put("brightness_note", "unavailable — Shizuku not connected")

        val dm = context.getSystemService(DisplayManager::class.java)
        val displays = JSONArray()
        dm?.displays?.forEach { d ->
            displays.put(JSONObject().put("id", d.displayId).put("state", displayStateName(d.state)))
        }
        json.put("displays", displays)
        return textResult(json.toString())
    }

    private fun displayStateName(state: Int): String = when (state) {
        android.view.Display.STATE_ON -> "ON"
        android.view.Display.STATE_OFF -> "OFF"
        android.view.Display.STATE_DOZE -> "DOZE"
        android.view.Display.STATE_UNKNOWN -> "UNKNOWN"
        else -> "STATE_$state"
    }

    private fun implScreenLock(context: Context): McpToolResult {
        if (CompanionDeviceAdminReceiver.lockNow(context)) {
            return textResult("screen locked via device admin (lockNow)")
        }
        val r = try {
            shizukuExec("input keyevent 26")
        } catch (t: Throwable) {
            return errorResult("device admin inactive and keyevent fallback failed (${t.message})")
        }
        return if (r.exitCode == 0) textResult("screen locked via Shizuku input keyevent 26")
        else errorResult("keyevent fallback failed (exit ${r.exitCode})")
    }

    private fun implScreenWake(): McpToolResult {
        val r = try {
            shizukuExec("input keyevent 224")
        } catch (t: Throwable) {
            return errorResult("Shizuku not connected — screen wake needs the privileged keyevent route (${t.message})")
        }
        return if (r.exitCode == 0) textResult("screen wake keyevent sent (KEYCODE_WAKEUP)")
        else errorResult("screen wake keyevent refused (exit ${r.exitCode})")
    }

    private fun implReboot(args: JSONObject): McpToolResult {
        val mode = args.optString("mode", "normal").lowercase(Locale.US)
        val command = when (mode) {
            "normal" -> "reboot"
            "recovery" -> "reboot recovery"
            "bootloader" -> "reboot bootloader"
            else -> return errorResult("invalid mode '$mode' — expected normal|recovery|bootloader")
        }
        val r = try {
            shizukuExec(command)
        } catch (t: Throwable) {
            return errorResult(t.message ?: "Shizuku not connected")
        }
        // Success ack precedes the device dropping the connection.
        return if (r.exitCode == 0) textResult("reboot issued (mode: $mode)")
        else errorResult("reboot exec refused (exit ${r.exitCode})")
    }

    // ------------------------------------------------------------------ //
    // §4 apps
    // ------------------------------------------------------------------ //

    @Suppress("DEPRECATION")
    private fun implAppsList(context: Context, args: JSONObject): McpToolResult {
        val includeSystem = args.optBoolean("include_system", true)
        val filter = args.optString("filter", "").trim().lowercase(Locale.US)
        val pm = context.packageManager
        val apps = JSONArray()
        var count = 0
        for (info in pm.getInstalledApplications(0)) {
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystem && isSystem) continue
            val pkg = info.packageName
            val label = try {
                pm.getApplicationLabel(info).toString()
            } catch (_: Throwable) {
                pkg
            }
            if (filter.isNotEmpty() &&
                !pkg.lowercase(Locale.US).contains(filter) &&
                !label.lowercase(Locale.US).contains(filter)
            ) {
                continue
            }
            apps.put(JSONObject().put("package", pkg).put("label", label).put("system", isSystem))
            count++
        }
        return textResult(JSONObject().put("count", count).put("apps", apps).toString())
    }

    private fun implAppLaunch(context: Context, args: JSONObject): McpToolResult {
        val pkg = requiredString(args, "package")
        try {
            context.packageManager.getPackageInfo(pkg, 0)
        } catch (_: Throwable) {
            return errorResult("package not installed: $pkg")
        }
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return errorResult("no launch intent exists for $pkg")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            textResult("launched: $pkg")
        } catch (t: Throwable) {
            errorResult("launch failed: ${t.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun implAppInfo(context: Context, args: JSONObject): McpToolResult {
        val pkg = requiredString(args, "package")
        val pm = context.packageManager
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (_: Throwable) {
            return errorResult("package not found: $pkg")
        }
        val appInfo = info.applicationInfo
        return textResult(
            JSONObject()
                .put("package", pkg)
                .put("version_name", info.versionName ?: JSONObject.NULL)
                .put("version_code", info.longVersionCode)
                .put("first_install_time", info.firstInstallTime)
                .put("last_update_time", info.lastUpdateTime)
                .put("target_sdk", appInfo?.targetSdkVersion ?: 0)
                .put("enabled", appInfo?.enabled ?: false)
                .put(
                    "system",
                    appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                )
                .put("uid", appInfo?.uid ?: -1)
                .put("requested_permissions", JSONArray(info.requestedPermissions ?: emptyArray<String>()))
                .toString()
        )
    }

    // ------------------------------------------------------------------ //
    // §5 notifications
    // ------------------------------------------------------------------ //

    private fun implNotificationsList(args: JSONObject): McpToolResult {
        if (!NotificationStreamService.connected()) {
            return errorResult("notification listener not connected — grant notification access to OmniCompanion")
        }
        val pkgFilter = args.optString("package", "").trim()
        val limit = args.optInt("limit", 50).coerceIn(1, 500)
        val items = NotificationStreamService.snapshot()
            .filter { pkgFilter.isEmpty() || it.packageName == pkgFilter }
            .take(limit)
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("key", it.key)
                    .put("package", it.packageName)
                    .put("title", it.title)
                    .put("text", it.text)
                    .put("big_text", it.bigText)
                    .put("post_time", it.postTime)
            )
        }
        return textResult(JSONObject().put("count", items.size).put("notifications", arr).toString())
    }

    private fun implNotificationsDismiss(args: JSONObject): McpToolResult {
        if (!NotificationStreamService.connected()) {
            return errorResult("notification listener not connected")
        }
        val key = requiredString(args, "key")
        val ok = try {
            NotificationStreamService.dismiss(key)
        } catch (t: Throwable) {
            return errorResult("dismiss failed: ${t.message}")
        }
        return if (ok) textResult("dismissed: $key")
        else errorResult("key not found among posted notifications: $key")
    }

    private fun implNotificationsClearAll(): McpToolResult {
        if (!NotificationStreamService.connected()) {
            return errorResult("notification listener not connected")
        }
        val count = try {
            NotificationStreamService.dismissAll()
        } catch (t: Throwable) {
            return errorResult("dismiss-all failed: ${t.message}")
        }
        return textResult("dismissed $count notifications")
    }

    // ------------------------------------------------------------------ //
    // §6 torch
    // ------------------------------------------------------------------ //

    private fun implTorch(context: Context, requested: Boolean?): McpToolResult {
        ensureTorch(context)
        val failure = TorchController.set(requested)
        return if (failure == null) {
            textResult("torch ${if (TorchController.torchOn) "on" else "off"}")
        } else {
            errorResult(failure)
        }
    }

    // ------------------------------------------------------------------ //
    // §7 screenshot
    // ------------------------------------------------------------------ //

    @Suppress("DEPRECATION")
    private fun implScreenshotCapture(context: Context, args: JSONObject): McpToolResult {
        val format = args.optString("format", "png").lowercase(Locale.US).ifBlank { "png" }
        val quality = args.optInt("quality", 90).coerceIn(1, 100)
        val includeImage = args.optBoolean("include_image", false)

        val shot = ScreenshotManager.captureBlocking(format)
            ?: return errorResult(
                "screenshot capture failed — screen off, secure policy, or no silent capture path " +
                        "(enable the Accessibility service or start Shizuku)"
            )

        var bytes = shot.bytes
        val mime = shot.mime
        if (format == "webp" && mime == "image/webp" && quality != 80) {
            reencodeWebp(bytes, quality)?.let { bytes = it }
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "OmniCompanion"
        )
        if (!dir.exists() && !dir.mkdirs()) {
            return errorResult("storage write failure — cannot create ${dir.absolutePath}")
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val ext = if (mime.endsWith("webp")) "webp" else "png"
        val file = File(dir, "shot_$stamp.$ext")
        try {
            file.writeBytes(bytes)
        } catch (t: Throwable) {
            return errorResult("storage write failure: ${t.message}")
        }

        val dims = if (shot.width > 0 && shot.height > 0) {
            "(${shot.width}x${shot.height}, ${bytes.size} bytes)"
        } else {
            "(${bytes.size} bytes)"
        }
        val content = JSONArray().put(
            JSONObject().put("type", "text").put("text", "saved: ${file.absolutePath} $dims")
        )
        if (includeImage) {
            content.put(
                JSONObject()
                    .put("type", "image")
                    .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    .put("mimeType", mime)
            )
        }
        return McpToolResult(content, false)
    }

    @Suppress("DEPRECATION")
    private fun reencodeWebp(bytes: ByteArray, quality: Int): ByteArray? = try {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val out = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        src.compress(format, quality, out)
        src.recycle()
        out.toByteArray()
    } catch (_: Throwable) {
        null
    }

    // ------------------------------------------------------------------ //
    // §8 files
    // ------------------------------------------------------------------ //

    private fun implFilesList(args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        val dir = absFile(path)
        if (!dir.exists()) return errorResult("not found: $path")
        if (!dir.isDirectory) return errorResult("not a directory: $path")
        val rawEntries = dir.listFiles()
        val entries = (rawEntries?.toList() ?: emptyList()).sortedBy { it.name }
        val shown = entries.take(FILES_LIST_MAX)
        val sb = StringBuilder()
        for (entry in shown) {
            sb.append(entry.name)
                .append(" | ").append(if (entry.isDirectory) "d" else "f")
                .append(" | ").append(entry.length())
                .append(" | ").append(entry.lastModified())
                .append('\n')
        }
        if (entries.size > FILES_LIST_MAX) {
            sb.append("(+${entries.size - FILES_LIST_MAX} more entries truncated)\n")
        }
        return textResult(if (sb.isEmpty()) "(empty directory)" else sb.toString().trimEnd())
    }

    private fun implFilesRead(args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        val maxBytes = args.optInt("max_bytes", 8192).coerceIn(64, 262144)
        val file = absFile(path)
        if (!file.exists()) return errorResult("not found: $path")
        if (!file.isFile) return errorResult("not a regular file: $path")
        val total = file.length()
        val buffer = ByteArray(maxBytes)
        val read = FileInputStream(file).use { fis ->
            var offset = 0
            while (offset < buffer.size) {
                val r = fis.read(buffer, offset, buffer.size - offset)
                if (r < 0) break
                offset += r
            }
            offset
        }
        val text = try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer, 0, read)).toString()
        } catch (_: Throwable) {
            return errorResult("invalid UTF-8 (binary file detected): $path")
        }
        if (text.contains('\u0000')) return errorResult("invalid UTF-8 (binary file detected): $path")
        return if (total > read) textResult("$text\n(truncated)") else textResult(text)
    }

    private fun implFilesWrite(args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        if (!args.has("content")) return errorResult("missing required argument 'content'")
        val content = args.optString("content")
        val append = args.optBoolean("append", false)
        val file = absFile(path)
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return errorResult("parent directory creation failed: ${parent.absolutePath}")
        }
        return try {
            if (append) file.appendText(content, Charsets.UTF_8)
            else file.writeText(content, Charsets.UTF_8)
            textResult("wrote ${content.toByteArray(Charsets.UTF_8).size} bytes to $path${if (append) " (appended)" else ""}")
        } catch (t: Throwable) {
            errorResult("IO error: ${t.message}")
        }
    }

    private fun implFilesDelete(args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        val file = absFile(path)
        if (!file.exists()) return errorResult("not found: $path")
        if (file.isDirectory && file.listFiles()?.isNotEmpty() == true) {
            return errorResult("non-empty directory: $path (only empty directories can be deleted)")
        }
        val ok = try {
            file.delete()
        } catch (t: Throwable) {
            return errorResult("IO error: ${t.message}")
        }
        return if (ok) textResult("deleted: $path")
        else errorResult("IO error: delete refused by filesystem for $path")
    }

    private fun implFilesReadBytes(args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        val maxBytes = args.optInt("max_bytes", 262144).coerceIn(64, MEDIA_BLOB_MAX_BYTES)
        val file = absFile(path)
        if (!file.exists()) return errorResult("not found: $path")
        if (!file.isFile) return errorResult("not a regular file: $path")
        val total = file.length()
        val buffer = ByteArray(maxBytes)
        val read = try {
            FileInputStream(file).use { fis ->
                var offset = 0
                while (offset < buffer.size) {
                    val r = fis.read(buffer, offset, buffer.size - offset)
                    if (r < 0) break
                    offset += r
                }
                offset
            }
        } catch (t: Throwable) {
            return errorResult("IO error: ${t.message}")
        }
        val bytes = buffer.copyOf(read)
        return textResult(
            JSONObject()
                .put("path", path)
                .put("size", read)
                .put("total", total)
                .put("truncated", total > read)
                .put("data_base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .toString()
        )
    }

    private fun implFilesUpload(args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        if (!args.has("data_base64")) return errorResult("missing required argument 'data_base64'")
        val encoded = args.optString("data_base64")
        if (encoded.length > 2796204) {
            return errorResult("data_base64 too large: ${encoded.length} chars (max 2796204)")
        }
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return errorResult("invalid base64 in 'data_base64'")
        }
        if (bytes.size > MEDIA_BLOB_MAX_BYTES) {
            return errorResult("decoded payload too large: ${bytes.size} bytes (max $MEDIA_BLOB_MAX_BYTES)")
        }
        val append = args.optBoolean("append", false)
        val file = absFile(path)
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return errorResult("parent directory creation failed: ${parent.absolutePath}")
        }
        return try {
            if (append) file.appendBytes(bytes) else file.writeBytes(bytes)
            textResult("wrote ${bytes.size} bytes to $path${if (append) " (appended)" else ""}")
        } catch (t: Throwable) {
            errorResult("IO error: ${t.message}")
        }
    }

    private fun implMediaList(context: Context, args: JSONObject): McpToolResult {
        val type = args.optString("type", "image").lowercase(Locale.US).ifBlank { "image" }
        val collection = when (type) {
            "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> return errorResult("invalid media type '$type' (expected image, video or audio)")
        }
        val limit = args.optInt("limit", 50).coerceIn(1, FILES_LIST_MAX)
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC LIMIT $limit OFFSET $offset"
        val items = JSONArray()
        try {
            context.contentResolver.query(collection, projection, null, null, sort)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    items.put(
                        JSONObject()
                            .put("uri", ContentUris.withAppendedId(collection, id).toString())
                            .put("id", id)
                            .put("name", cursor.getString(1))
                            .put("mime", cursor.getString(2))
                            .put("size", cursor.getLong(3))
                            .put("date_added", cursor.getLong(4))
                            .put("relative_path", cursor.getString(5))
                    )
                }
            }
        } catch (_: SecurityException) {
            return errorResult("media permission denied — grant media/storage permission to list $type items")
        } catch (_: IllegalArgumentException) {
            return errorResult("media list unsupported on this Android version")
        }
        return textResult(
            JSONObject()
                .put("type", type)
                .put("count", items.length())
                .put("offset", offset)
                .put("items", items)
                .toString()
        )
    }

    private fun implMediaRead(context: Context, args: JSONObject): McpToolResult {
        val uriText = requiredString(args, "uri")
        if (!uriText.startsWith("content://")) return errorResult("uri must be a content:// URI: $uriText")
        val maxBytes = args.optInt("max_bytes", MEDIA_BLOB_MAX_BYTES).coerceIn(64, MEDIA_BLOB_MAX_BYTES)
        val uri = Uri.parse(uriText)
        val mime = try {
            context.contentResolver.getType(uri)
        } catch (_: Throwable) {
            null
        } ?: "application/octet-stream"
        val out = ByteArrayOutputStream()
        var truncated = false
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val r = input.read(chunk)
                    if (r < 0) break
                    val room = maxBytes - out.size()
                    if (r > room) {
                        if (room > 0) out.write(chunk, 0, room)
                        truncated = true
                        break
                    }
                    out.write(chunk, 0, r)
                }
            } ?: return errorResult("cannot open content URI: $uriText")
        } catch (_: SecurityException) {
            return errorResult("media permission denied for $uriText — grant media/storage permission")
        } catch (t: Throwable) {
            return errorResult("read failure for $uriText: ${t.message}")
        }
        val bytes = out.toByteArray()
        val size = bytes.size
        if (mime.startsWith("image/")) {
            val content = JSONArray().put(
                JSONObject()
                    .put("type", "text")
                    .put(
                        "text",
                        JSONObject()
                            .put("uri", uriText)
                            .put("mime", mime)
                            .put("size", size)
                            .put("truncated", truncated)
                            .toString()
                    )
            )
            content.put(
                JSONObject()
                    .put("type", "image")
                    .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    .put("mimeType", mime)
            )
            return McpToolResult(content, false)
        }
        return textResult(
            JSONObject()
                .put("uri", uriText)
                .put("mime", mime)
                .put("size", size)
                .put("truncated", truncated)
                .put("data_base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .toString()
        )
    }

    private fun implMediaWrite(context: Context, args: JSONObject): McpToolResult {
        if (Build.VERSION.SDK_INT < 29) {
            return errorResult("media_write requires API 29+ (scoped storage MediaStore insert)")
        }
        val name = File(requiredString(args, "name")).name.ifBlank {
            return errorResult("invalid 'name': must be a non-blank file name")
        }
        val mime = requiredString(args, "mime")
        if (!args.has("data_base64")) return errorResult("missing required argument 'data_base64'")
        val encoded = args.optString("data_base64")
        if (encoded.length > 2796204) {
            return errorResult("data_base64 too large: ${encoded.length} chars (max 2796204)")
        }
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return errorResult("invalid base64 in 'data_base64'")
        }
        if (bytes.size > MEDIA_BLOB_MAX_BYTES) {
            return errorResult("decoded payload too large: ${bytes.size} bytes (max $MEDIA_BLOB_MAX_BYTES)")
        }
        val defaultRelativePath = when {
            mime.startsWith("image/") -> Environment.DIRECTORY_PICTURES
            mime.startsWith("video/") -> Environment.DIRECTORY_MOVIES
            mime.startsWith("audio/") -> Environment.DIRECTORY_MUSIC
            else -> Environment.DIRECTORY_DOWNLOADS
        }
        val relativePath = args.optString("relative_path", "")
            .trim().trim('/')
            .ifBlank { defaultRelativePath }
        if (relativePath.contains("..")) {
            return errorResult("invalid 'relative_path': must not contain '..'")
        }
        val collection = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            mime.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val insertedUri = try {
            resolver.insert(collection, values)
        } catch (t: Throwable) {
            return errorResult("media insert failed: ${t.message}")
        } ?: return errorResult("media insert failed: resolver returned no URI")
        val uri: Uri = insertedUri
        try {
            resolver.openOutputStream(uri)?.use { stream -> stream.write(bytes) }
                ?: throw IllegalStateException("cannot open output stream for $uri")
            val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, publish, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            return errorResult("media write failed: ${t.message}")
        }
        return textResult(
            JSONObject()
                .put("uri", uri.toString())
                .put("name", name)
                .put("mime", mime)
                .put("size", bytes.size)
                .put("relative_path", relativePath)
                .toString()
        )
    }

    private fun implMediaRename(context: Context, args: JSONObject): McpToolResult {
        val uriText = requiredString(args, "uri")
        if (!uriText.startsWith("content://")) return errorResult("uri must be a content:// URI: $uriText")
        val name = File(requiredString(args, "name")).name.ifBlank {
            return errorResult("invalid 'name': must be a non-blank file name")
        }
        val uri = Uri.parse(uriText)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        }
        val rows = try {
            context.contentResolver.update(uri, values, null, null)
        } catch (_: RecoverableSecurityException) {
            return errorResult(
                "consent required to rename $uriText — the system media-recovery consent dialog must be " +
                    "confirmed first (grant MANAGE_MEDIA); retry after consent"
            )
        } catch (t: Throwable) {
            return errorResult("rename failed for $uriText: ${t.message}")
        }
        return if (rows == 1) textResult("renamed $uriText to $name")
        else errorResult("rename failed: no media item updated for $uriText")
    }

    private fun implMediaDelete(context: Context, args: JSONObject): McpToolResult {
        val uriText = requiredString(args, "uri")
        if (!uriText.startsWith("content://")) return errorResult("uri must be a content:// URI: $uriText")
        val uri = Uri.parse(uriText)
        val rows = try {
            context.contentResolver.delete(uri, null, null)
        } catch (_: RecoverableSecurityException) {
            return errorResult(
                "consent required to delete $uriText — the system media-recovery consent dialog must be " +
                    "confirmed first (grant MANAGE_MEDIA); retry after consent"
            )
        } catch (t: Throwable) {
            return errorResult("delete failed for $uriText: ${t.message}")
        }
        return if (rows == 1) textResult("deleted: $uriText")
        else errorResult("delete failed: no media item deleted for $uriText")
    }

    // ------------------------------------------------------------------ //
    // §9 clipboard
    // ------------------------------------------------------------------ //

    private fun implClipboardGet(context: Context): McpToolResult {
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<String>(1)
        // Clipboard reads are only honored on the app's main thread (Android 10+).
        Handler(Looper.getMainLooper()).post {
            out[0] = try {
                val cm = context.getSystemService(ClipboardManager::class.java)
                val clip = cm?.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0)?.coerceToText(context)?.toString()
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            latch.countDown()
        }
        try {
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val text = out[0]
        return if (text.isNullOrEmpty()) textResult("(clipboard empty)")
        else textResult(text)
    }

    private fun implClipboardSet(context: Context, args: JSONObject): McpToolResult {
        if (!args.has("text")) return errorResult("missing required argument 'text'")
        val text = args.optString("text")
        val cm = context.getSystemService(ClipboardManager::class.java)
            ?: return errorResult("clipboard service unavailable")
        return try {
            cm.setPrimaryClip(ClipData.newPlainText("omnicompanion", text))
            textResult("clipboard set (${text.length} chars)")
        } catch (t: Throwable) {
            errorResult("remote clipboard service failure: ${t.message}")
        }
    }

    // ------------------------------------------------------------------ //
    // §10 IME & input
    // ------------------------------------------------------------------ //

    private fun implImeEnable(context: Context, args: JSONObject): McpToolResult {
        val show = args.optBoolean("show", true)
        if (!CompanionInputMethodService.enabled(context)) {
            return errorResult(
                "IME not enabled in system settings — open Settings > System > Languages & input > " +
                        "On-screen keyboard, enable 'OmniCompanion IME', then select it as the default input method"
            )
        }
        if (show) {
            try {
                CompanionInputMethodService.instance?.requestShowSelf(0)
            } catch (_: Throwable) {
                // best-effort; showing requires a focused field
            }
        }
        return textResult(
            "companion IME is enabled (selected in system settings)" +
                    (if (show) "; soft-keyboard show requested" else "")
        )
    }

    private fun implImeType(args: JSONObject): McpToolResult {
        if (!args.has("text")) return errorResult("missing required argument 'text'")
        val text = args.optString("text")
        val ime = CompanionInputMethodService.instance
        if (ime != null) {
            return try {
                ime.typeText(text)
                textResult("typed ${text.length} chars via companion IME")
            } catch (t: Throwable) {
                errorResult("IME commit failed: ${t.message}")
            }
        }
        // IME not selected/shown — Shizuku `input text` fallback (shell-escaped).
        val r = try {
            shizukuExec("input text ${shellQuote(text)}")
        } catch (t: Throwable) {
            return errorResult(
                "companion IME not selected (instance null) and Shizuku fallback unavailable: ${t.message}"
            )
        }
        return if (r.exitCode == 0) {
            textResult("typed ${text.length} chars via Shizuku input text")
        } else {
            errorResult(
                "companion IME not selected (instance null); Shizuku input text failed (exit ${r.exitCode})"
            )
        }
    }

    private fun implInputTap(args: JSONObject): McpToolResult {
        val x = args.optInt("x", -1)
        val y = args.optInt("y", -1)
        if (x < 0 || y < 0) return errorResult("missing or invalid required arguments 'x' and 'y'")
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected")
        val dispatched = a11y.tap(x.toFloat(), y.toFloat())
        return textResult(
            JSONObject().put("dispatched", dispatched).put("x", x).put("y", y).toString()
        )
    }

    private fun implInputLongPress(args: JSONObject): McpToolResult {
        val x = args.optInt("x", -1)
        val y = args.optInt("y", -1)
        if (x < 0 || y < 0) return errorResult("missing or invalid required arguments 'x' and 'y'")
        val durationMs = args.optInt("duration_ms", 800).coerceIn(100, 10_000)
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected")
        val dispatched = a11y.longPress(x.toFloat(), y.toFloat(), durationMs.toLong())
        return textResult(
            JSONObject()
                .put("dispatched", dispatched)
                .put("x", x)
                .put("y", y)
                .put("duration_ms", durationMs)
                .toString()
        )
    }

    private fun implInputSwipe(args: JSONObject): McpToolResult {
        val x1 = args.optInt("x1", -1)
        val y1 = args.optInt("y1", -1)
        val x2 = args.optInt("x2", -1)
        val y2 = args.optInt("y2", -1)
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) {
            return errorResult("missing or invalid required arguments 'x1'/'y1'/'x2'/'y2'")
        }
        val durationMs = args.optInt("duration_ms", 300).coerceIn(50, 10_000)
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected")
        val dispatched = a11y.swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs.toLong())
        return textResult(
            JSONObject()
                .put("dispatched", dispatched)
                .put("from", JSONArray().put(x1).put(y1))
                .put("to", JSONArray().put(x2).put(y2))
                .put("duration_ms", durationMs)
                .toString()
        )
    }

    private fun implInputKey(args: JSONObject): McpToolResult {
        val key = requiredString(args, "key").lowercase(Locale.US)
        val allowed = setOf("home", "back", "recents", "notifications", "quick_settings")
        if (key !in allowed) return errorResult("invalid key '$key' — expected one of $allowed")
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected")
        return if (a11y.pressKey(key)) {
            textResult(JSONObject().put("key", key).put("performed", true).toString())
        } else {
            errorResult("global key '$key' failed")
        }
    }

    private fun implInputText(args: JSONObject): McpToolResult {
        if (!args.has("text")) return errorResult("missing required argument 'text'")
        val text = args.optString("text")
        val a11y = AutomationAccessibilityService.instance

        // Primary (doc): ACTION_SET_TEXT on the focused editable node.
        if (a11y != null) {
            val focused = try {
                a11y.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (_: Throwable) {
                null
            }
            if (focused != null && focused.isEditable) {
                val ok = try {
                    a11y.inputText(text)
                } catch (_: Throwable) {
                    false
                }
                if (ok) return textResult("focused field text replaced (${text.length} chars)")
                return errorResult("ACTION_SET_TEXT failed on the focused editable node")
            }
        }

        // Fallback 1: companion IME typeText.
        val ime = CompanionInputMethodService.instance
        if (ime != null) {
            try {
                ime.typeText(text)
                return textResult("typed ${text.length} chars via companion IME")
            } catch (_: Throwable) {
                // fall through
            }
        }

        // Fallback 2: Shizuku `input text` (shell-escaped).
        val r = try {
            shizukuExec("input text ${shellQuote(text)}")
        } catch (_: Throwable) {
            null
        }
        if (r != null && r.exitCode == 0) {
            return textResult("typed ${text.length} chars via Shizuku input text")
        }
        if (a11y == null) return errorResult("automation accessibility service not connected")
        return errorResult("no focused editable node (IME and Shizuku fallbacks unavailable)")
    }

    private fun implInputScroll(args: JSONObject): McpToolResult {
        val direction = requiredString(args, "direction").lowercase(Locale.US)
        if (direction !in setOf("up", "down", "left", "right")) {
            return errorResult("invalid direction '$direction'")
        }
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected")
        val dispatched = when (direction) {
            "up", "down" -> a11y.scroll(direction)
            else -> {
                val metrics = a11y.resources.displayMetrics
                val cy = metrics.heightPixels / 2f
                if (direction == "left") {
                    a11y.swipe(metrics.widthPixels * 0.80f, cy, metrics.widthPixels * 0.20f, cy, 350L)
                } else {
                    a11y.swipe(metrics.widthPixels * 0.20f, cy, metrics.widthPixels * 0.80f, cy, 350L)
                }
            }
        }
        return textResult(
            JSONObject().put("dispatched", dispatched).put("direction", direction).toString()
        )
    }

    // ------------------------------------------------------------------ //
    // §11 media
    // ------------------------------------------------------------------ //

    private fun audioStream(name: String): Int? = when (name) {
        "music" -> AudioManager.STREAM_MUSIC
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification" -> AudioManager.STREAM_NOTIFICATION
        "system" -> AudioManager.STREAM_SYSTEM
        "voice_call" -> AudioManager.STREAM_VOICE_CALL
        else -> null
    }

    private fun implVolumeSet(context: Context, args: JSONObject): McpToolResult {
        val streamName = args.optString("stream", "music").lowercase(Locale.US)
        val stream = audioStream(streamName)
            ?: return errorResult("invalid stream '$streamName'")
        if (!args.has("volume")) return errorResult("missing required argument 'volume'")
        val volume = args.optInt("volume", 0)
        val showUi = args.optBoolean("show_ui", false)
        val am = context.getSystemService(AudioManager::class.java)
            ?: return errorResult("AudioManager unavailable")
        val max = am.getStreamMaxVolume(stream)
        if (volume > max) {
            return errorResult("volume $volume above stream '$streamName' maximum $max")
        }
        return try {
            am.setStreamVolume(stream, volume.coerceAtLeast(0), if (showUi) AudioManager.FLAG_SHOW_UI else 0)
            textResult("volume set: $volume/$max on stream $streamName")
        } catch (t: Throwable) {
            errorResult("setStreamVolume failed: ${t.message}")
        }
    }

    private fun implVolumeGet(context: Context, args: JSONObject): McpToolResult {
        val streamName = args.optString("stream", "music").lowercase(Locale.US)
        val stream = audioStream(streamName)
            ?: return errorResult("invalid stream '$streamName'")
        val am = context.getSystemService(AudioManager::class.java)
            ?: return errorResult("AudioManager unavailable")
        return textResult(
            JSONObject()
                .put("stream", streamName)
                .put("volume", am.getStreamVolume(stream))
                .put("max", am.getStreamMaxVolume(stream))
                .toString()
        )
    }

    private fun implMediaKey(context: Context, args: JSONObject): McpToolResult {
        val key = requiredString(args, "key").lowercase(Locale.US)
        val keyCode = when (key) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return errorResult("invalid media key '$key'")
        }
        if (dispatchMediaKeyEvent(context, keyCode)) {
            return textResult("media key sent: $key")
        }
        // Fallback per registry mapping: privileged keyevent via Shizuku.
        val r = try {
            shizukuExec("input keyevent $keyCode")
        } catch (_: Throwable) {
            null
        }
        if (r != null && r.exitCode == 0) return textResult("media key sent: $key")
        return errorResult("media key dispatch failed (AudioManager route unavailable and Shizuku not connected)")
    }

    /** AudioManager.dispatchMediaKeyEvent via reflection (hidden-but-public route). */
    private fun dispatchMediaKeyEvent(context: Context, keyCode: Int): Boolean = try {
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        val method = AudioManager::class.java.getMethod("dispatchMediaKeyEvent", KeyEvent::class.java)
        method.invoke(am, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        method.invoke(am, KeyEvent(KeyEvent.ACTION_UP, keyCode))
        true
    } catch (_: Throwable) {
        false
    }

    private fun implTtsSpeak(args: JSONObject): McpToolResult {
        val text = requiredString(args, "text")
        LocalEdgeLlmBridge.speak(text)
        return textResult("speaking ${text.length} chars aloud via TTS")
    }

    private fun implVibrate(context: Context, args: JSONObject): McpToolResult {
        val durationMs = args.optInt("duration_ms", 300).coerceIn(10, 5000)
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }
        if (vibrator == null || !vibrator.hasVibrator()) {
            return errorResult("no vibrator hardware on this device")
        }
        return try {
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
            textResult("vibrating for $durationMs ms")
        } catch (t: Throwable) {
            errorResult("vibration failed: ${t.message}")
        }
    }

    // ------------------------------------------------------------------ //
    // §12 shell
    // ------------------------------------------------------------------ //

    private fun implRootStatus(context: Context): McpToolResult {
        val st = RootBridge.detect(context, probeGranted = true)
        val idu = try { RootBridge.exec("id -u").stdout.trim() } catch (_: Throwable) { "" }
        return textResult(JSONObject()
            .put("su_path", st.suPath)
            .put("magisk_app", st.magiskApp)
            .put("magisk_binary", java.io.File("/data/adb/magisk").exists())
            .put("granted", st.granted)
            .put("id_u", idu)
            .put("auto_enable", try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false })
            .toString())
    }
    private fun implRootExec(context: Context, args: JSONObject): McpToolResult {
        val auto = try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }
        if (!auto || !RootBridge.granted()) return errorResult("Root not enabled/granted. Enable Root in app and grant su in Magisk.")
        val command = requiredString(args, "command")
        val timeoutMs = args.optInt("timeout_ms", 10_000).coerceIn(1_000, 60_000)
        val r = RootBridge.exec(command, timeoutMs)
        return textResult("stdout:\n${r.stdout}\nstderr:\n${if (r.stderr.isBlank()) "(empty)" else r.stderr}\nexit: ${r.exitCode}")
    }
    private fun implRootAppopsSet(context: Context, args: JSONObject): McpToolResult {
        val auto = try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }
        if (!auto || !RootBridge.granted()) return errorResult("Root not enabled/granted. Enable Root in app and grant su in Magisk.")
        val op = requiredString(args, "op")
        val value = requiredString(args, "value")
        val pkg = context.packageName
        val r = RootBridge.exec("appops set $pkg $op $value")
        return textResult("stdout:\n${r.stdout}\nstderr:\n${if (r.stderr.isBlank()) "(empty)" else r.stderr}\nexit: ${r.exitCode}")
    }
    private fun implRootAppopsGet(context: Context, args: JSONObject): McpToolResult {
        val auto = try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }
        if (!auto || !RootBridge.granted()) return errorResult("Root not enabled/granted. Enable Root in app and grant su in Magisk.")
        val op = requiredString(args, "op")
        val pkg = args.optString("package", context.packageName).ifBlank { context.packageName }
        val r = RootBridge.exec("appops get $pkg $op")
        return textResult("stdout:\n${r.stdout}\nstderr:\n${if (r.stderr.isBlank()) "(empty)" else r.stderr}\nexit: ${r.exitCode}")
    }
    private fun implRootPmInstall(context: Context, args: JSONObject): McpToolResult {
        val auto = try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }
        if (!auto || !RootBridge.granted()) return errorResult("Root not enabled/granted. Enable Root in app and grant su in Magisk.")
        val path = requiredString(args, "path")
        val flags = args.optString("flags", "").trim()
        val cmd = if (flags.isBlank()) "test -f $path && pm install $path"
            else "test -f $path && pm install $flags $path"
        val r = RootBridge.exec(cmd)
        return textResult("stdout:\n${r.stdout}\nstderr:\n${if (r.stderr.isBlank()) "(empty)" else r.stderr}\nexit: ${r.exitCode}")
    }
    private fun implRootReboot(context: Context, args: JSONObject): McpToolResult {
        val auto = try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }
        if (!auto || !RootBridge.granted()) return errorResult("Root not enabled/granted. Enable Root in app and grant su in Magisk.")
        val mode = requiredString(args, "mode").lowercase(Locale.US)
        val cmd = when (mode) {
            "system" -> "reboot"
            "recovery" -> "reboot recovery"
            "bootloader" -> "reboot bootloader"
            else -> return errorResult("invalid mode '$mode' — expected system|recovery|bootloader")
        }
        val r = RootBridge.exec(cmd)
        return textResult("stdout:\n${r.stdout}\nstderr:\n${if (r.stderr.isBlank()) "(empty)" else r.stderr}\nexit: ${r.exitCode}")
    }
    private fun implRootSelinux(context: Context, args: JSONObject): McpToolResult {
        val auto = try { Prefs.rootAutoEnable(context) } catch (_: Throwable) { false }
        if (!auto || !RootBridge.granted()) return errorResult("Root not enabled/granted. Enable Root in app and grant su in Magisk.")
        val action = requiredString(args, "action").lowercase(Locale.US)
        val cmd = when (action) {
            "get" -> "getenforce"
            "enforce" -> "setenforce 1"
            "permissive" -> "setenforce 0"
            else -> return errorResult("invalid action '$action' — expected get|enforce|permissive")
        }
        val r = RootBridge.exec(cmd)
        return textResult("stdout:\n${r.stdout}\nstderr:\n${if (r.stderr.isBlank()) "(empty)" else r.stderr}\nexit: ${r.exitCode}")
    }
    private fun implShellExec(context: Context, args: JSONObject): McpToolResult {
        val command = requiredString(args, "command")
        val timeoutMs = args.optInt("timeout_ms", 10_000).coerceIn(1_000, 60_000)

        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<Any>(1)
        Thread(
            {
                try {
                    val useRoot = try { Prefs.rootAutoEnable(context) && RootBridge.granted() } catch (_: Throwable) { false }
                    holder[0] = if (useRoot) RootBridge.exec(command) else shizukuExec(command)
                } catch (t: Throwable) {
                    holder[0] = t
                } finally {
                    latch.countDown()
                }
            },
            "mcp-shell-exec"
        ).apply { isDaemon = true }.start()

        val finished = try {
            latch.await(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) {
            return textResult("stdout:\n(timeout)\nstderr:\n(empty)\nexit: -2", isError = true)
        }
        return when (val res = holder[0]) {
            is ShizukuBridge.ExecResult -> textResult(
                "stdout:\n${res.stdout}\nstderr:\n${if (res.stderr.isBlank()) "(empty)" else res.stderr}\nexit: ${res.exitCode}"
            )
            is Throwable -> errorResult(res.message ?: res.javaClass.simpleName)
            else -> errorResult("shell exec produced no result")
        }
    }

    private fun implTermuxRun(context: Context, args: JSONObject): McpToolResult {
        val path = requiredString(args, "path")
        val argList: Array<String> = args.optJSONArray("args")?.let { ja ->
            (0 until ja.length()).map { ja.optString(it) }.toTypedArray()
        } ?: emptyArray()
        val workdir = args.optString("workdir", "")

        try {
            context.packageManager.getPackageInfo(Constants.TERMUX_PACKAGE, 0)
        } catch (_: Throwable) {
            return errorResult("Termux not installed (${Constants.TERMUX_PACKAGE})")
        }
        if (context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            return errorResult("RUN_COMMAND permission not granted — grant '$TERMUX_RUN_COMMAND_PERMISSION' to OmniCompanion")
        }
        val probe = Intent(Constants.TERMUX_RUN_COMMAND)
        val resolvable = try {
            context.packageManager.resolveService(probe, 0) != null
        } catch (_: Throwable) {
            false
        }
        if (!resolvable) {
            return errorResult("RUN_COMMAND service not resolvable — install/update the Termux app")
        }

        val intent = Intent(Constants.TERMUX_RUN_COMMAND)
            .setComponent(ComponentName(Constants.TERMUX_PACKAGE, Constants.TERMUX_RUN_COMMAND_SERVICE))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.putExtra(Constants.EXTRA_PATH, path)
        intent.putExtra(Constants.EXTRA_ARGUMENTS, argList)
        intent.putExtra(Constants.EXTRA_BACKGROUND, true)
        if (workdir.isNotBlank()) intent.putExtra(Constants.EXTRA_WORKDIR, workdir)

        return try {
            context.startForegroundService(intent)
            textResult("termux run dispatched: $path ${argList.joinToString(" ")}".trim())
        } catch (t: Throwable) {
            try {
                context.startService(intent)
                textResult("termux run dispatched: $path ${argList.joinToString(" ")}".trim())
            } catch (t2: Throwable) {
                errorResult("RUN_COMMAND dispatch failed: ${t2.message}")
            }
        }
    }

    private fun implSettingsGet(context: Context, args: JSONObject): McpToolResult {
        val key = requiredString(args, "key")
        val domain = settingsDomain(args)
            ?: return errorResult("invalid domain — expected secure|global|system")
        val r = try {
            privilegedExec(context, "settings get $domain ${shellQuote(key)}")
        } catch (t: Throwable) {
            return errorResult(t.message ?: "Shizuku not connected")
        }
        return if (r.exitCode == 0) {
            val value = r.stdout.trim()
            textResult(value.ifEmpty { "null" })
        } else {
            errorResult("settings get failed (exit ${r.exitCode}): ${r.stderr.trim()}")
        }
    }

    private fun implSettingsPut(context: Context, args: JSONObject): McpToolResult {
        val key = requiredString(args, "key")
        if (!args.has("value")) return errorResult("missing required argument 'value'")
        val value = args.optString("value")
        val domain = settingsDomain(args)
            ?: return errorResult("invalid domain — expected secure|global|system")
        val rootPath = try {
            Prefs.rootAutoEnable(context) && RootBridge.granted()
        } catch (_: Throwable) {
            false
        }
        if (rootPath) {
            // Trust boundary: root path gets key validation + listener deny-list
            // (the accessibility lists are written only via accessibility_enable).
            if (!Regex("^[a-z][a-z0-9_.]+$").matches(key)) {
                return errorResult("invalid settings key: '$key'")
            }
            if (key in setOf(
                    "enabled_accessibility_services",
                    "enabled_notification_listeners",
                    "enabled_vr_listeners"
                )
            ) {
                return errorResult("key '$key' is managed via accessibility_enable — direct put denied on root path")
            }
        }
        val r = try {
            privilegedExec(context, "settings put $domain ${shellQuote(key)} ${shellQuote(value)}")
        } catch (t: Throwable) {
            return errorResult(t.message ?: "Shizuku not connected")
        }
        return if (r.exitCode == 0) textResult("settings put $domain.$key = $value")
        else errorResult("settings put rejected (exit ${r.exitCode}): ${r.stderr.trim()}")
    }

    private fun settingsDomain(args: JSONObject): String? {
        val domain = args.optString("domain", "secure").lowercase(Locale.US)
        return if (domain in setOf("secure", "global", "system")) domain else null
    }

    private fun implLogcatTail(args: JSONObject): McpToolResult {
        val lines = args.optInt("lines", 200).coerceIn(10, 2000)
        val filter = args.optString("filter", "")
        val r = try {
            shizukuExec("logcat -d -t $lines -v time")
        } catch (t: Throwable) {
            return errorResult(t.message ?: "Shizuku not connected")
        }
        val out = if (filter.isBlank()) {
            r.stdout
        } else {
            r.stdout.lines().filter { it.contains(filter, ignoreCase = true) }.joinToString("\n")
        }
        return textResult(out)
    }

    // ------------------------------------------------------------------ //
    // §13 security
    // ------------------------------------------------------------------ //

    private fun implPermissionsStatus(context: Context): McpToolResult {
        val runtime = try {
            RuntimePermissions.snapshot(context)
        } catch (_: Throwable) {
            emptyMap<String, Boolean>()
        }
        val runtimeArr = JSONArray()
        runtime.forEach { (perm, granted) ->
            runtimeArr.put(JSONObject().put("permission", perm).put("granted", granted))
        }
        val specialArr = JSONArray()
        try {
            PermissionRegistry.specialAccessItems(context).forEach { item ->
                specialArr.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("label", item.label)
                        .put("granted", item.granted)
                )
            }
        } catch (_: Throwable) {
            // registry not populated yet — empty list
        }
        return textResult(
            JSONObject()
                .put("granted", runtime.count { it.value })
                .put("total", runtime.size)
                .put("runtime_permissions", runtimeArr)
                .put("special_access", specialArr)
                .put("supergrant", "not run")
                .toString()
        )
    }

    private fun implPermissionsGrantAll(context: Context, args: JSONObject): McpToolResult {
        val dryRun = args.optBoolean("dry_run", false)
        if (dryRun) {
            val missing = try {
                RuntimePermissions.snapshot(context).filter { !it.value }.keys.toList()
            } catch (_: Throwable) {
                emptyList()
            }
            val plan = try {
                PermissionRegistry.runtimeBatch
            } catch (_: Throwable) {
                emptyList()
            }
            return textResult(
                JSONObject()
                    .put("dry_run", true)
                    .put("missing_runtime", JSONArray(missing))
                    .put("supergrant_plan", JSONArray(plan))
                    .put("planned_grants", plan.size)
                    .toString()
            )
        }
        val rootReady = try {
            com.personal.omnicompanion.core.Prefs.rootAutoEnable(context) &&
                com.personal.omnicompanion.core.RootBridge.granted()
        } catch (_: Throwable) { false }
        if (!rootReady && !ShizukuBridge.permissionGranted()) {
            return errorResult("Neither root (su) nor Shizuku is available — enable root in the app or grant Shizuku, then retry")
        }
        return try {
            val summary = PermissionManager.superGrant(context) { }
            textResult("SuperGrant batch run: $summary (per-permission events visible via logs_recent)")
        } catch (t: Throwable) {
            errorResult("SuperGrant failed: ${t.message}")
        }
    }

    private fun implDeviceAdminStatus(context: Context): McpToolResult =
        textResult(JSONObject().put("active", CompanionDeviceAdminReceiver.isAdminActive(context)).toString())

    private fun implDeviceAdminActivate(context: Context): McpToolResult {
        val admin = ComponentName(context, CompanionDeviceAdminReceiver::class.java)
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "OmniCompanion device automation bridge (screen lock + policy)"
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            textResult("device-admin activation dialog launched")
        } catch (t: Throwable) {
            errorResult("activation dialog launch failed: ${t.message}")
        }
    }

    // ------------------------------------------------------------------ //
    // §14 services
    // ------------------------------------------------------------------ //

    private fun implTermuxBridgeStatus(context: Context): McpToolResult {
        val installed = try {
            context.packageManager.getPackageInfo(Constants.TERMUX_PACKAGE, 0)
            true
        } catch (_: Throwable) {
            false
        }
        val permission = context.checkSelfPermission(TERMUX_RUN_COMMAND_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        val resolvable = if (installed) {
            try {
                context.packageManager.resolveService(Intent(Constants.TERMUX_RUN_COMMAND), 0) != null
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val status = when {
            !installed -> "Not installed"
            !resolvable -> "Installed — RUN_COMMAND service not resolvable"
            !permission -> "Installed — RUN_COMMAND permission not granted"
            else -> "Ready"
        }
        return textResult(
            JSONObject()
                .put("termux_installed", installed)
                .put("run_command_permission", permission)
                .put("run_command_service_resolvable", resolvable)
                .put("status", status)
                .toString()
        )
    }

    private fun implGatewayStatus(): McpToolResult {
        val snapshot = try {
            TransportFailoverManager.instance?.stateSnapshot()
        } catch (_: Throwable) {
            null
        }
        return textResult(
            snapshot?.toString()
                ?: JSONObject()
                    .put("server_live", true)
                    .put("state", "DISCONNECTED")
                    .put("active_tier", "NONE")
                    .put("error", "transport engine not running")
                    .toString()
        )
    }

    private fun implLocalLlmStatus(): McpToolResult {
        val snapshot = try {
            LocalEdgeLlmBridge.stateSnapshot()
        } catch (t: Throwable) {
            JSONObject()
                .put("state", LocalEdgeLlmBridge.cachedState.name)
                .put("error", t.message)
        }
        return textResult(snapshot.toString())
    }

    private fun implLocalLlmPrompt(args: JSONObject): McpToolResult {
        val prompt = requiredString(args, "prompt")
        var state = LocalEdgeLlmBridge.cachedState
        if (state != LocalEdgeLlmBridge.EngineState.RUNNING) {
            // stale cache — re-probe once (blocking, on this worker thread)
            state = try {
                LocalEdgeLlmBridge.probeAndUpdate()
            } catch (_: Throwable) {
                state
            }
        }
        if (state != LocalEdgeLlmBridge.EngineState.RUNNING) {
            return errorResult("engine not running (state=${state.name})")
        }
        return try {
            textResult(LocalEdgeLlmBridge.processQuerySync(prompt))
        } catch (t: Throwable) {
            errorResult("inference failed: ${t.message}")
        }
    }

    private fun implNeedleInfo(context: Context): McpToolResult {
        return try {
            val info = LocalEdgeLlmBridge.needle3InfoJson()
            info.put("engine_state", LocalEdgeLlmBridge.cachedState.name)
            textResult(info.toString())
        } catch (t: Throwable) {
            errorResult("needle_info failed: ${t.message}")
        }
    }

    private fun implNeedleEnsure(context: Context): McpToolResult {
        return try {
            val r = LocalEdgeLlmBridge.ensureNeedle3Extracted()
            if (r.has("error")) errorResult(r.optString("error"))
            else textResult(r.toString())
        } catch (t: Throwable) {
            errorResult("needle_ensure failed: ${t.message}")
        }
    }

    private fun implNeedleJniStatus(context: Context): McpToolResult {
        return try {
            val s = LocalEdgeLlmBridge.needleJniStatusJson()
            s.put("engine_state", LocalEdgeLlmBridge.cachedState.name)
            s.put("needle3_verified", LocalEdgeLlmBridge.needle3Verified())
            textResult(s.toString())
        } catch (t: Throwable) {
            errorResult("needle_jni_status failed: ${t.message}")
        }
    }

    private fun implNeedleCompleteJni(context: Context, args: JSONObject): McpToolResult {
        val prompt = try { requiredString(args, "prompt") } catch (t: Throwable) { return errorResult(t.message ?: "missing prompt") }
        val maxTokens = args.optInt("max_new_tokens", 64).coerceIn(1, 512)
        return try {
            // JNI complete is blocking/CPU work - caller thread is MCP worker, acceptable here.
            val out = LocalEdgeLlmBridge.needleCompleteJni(prompt, maxTokens)
            if (out.isNullOrEmpty()) {
                val err = try { LocalEdgeLlmBridge.needleJniStatusJson().optString("jni_last_error", "") } catch (_: Throwable) { "" }
                errorResult("needle_jni unavailable or empty result" + if (err.isNotEmpty()) ": $err" else "")
            } else {
                textResult(out)
            }
        } catch (t: Throwable) {
            errorResult("needle_complete_jni failed: ${t.message}")
        }
    }

    private fun implUiNodesDump(context: Context): McpToolResult {
        val dump = AutomationAccessibilityService.instance?.dumpRoot()
            ?: return errorResult("automation accessibility service not connected")
        return textResult(dump.toString())
    }

    // ------------------------------------------------------------------
    // Verified phone-harness tools (observe / tap / type / scroll-until)
    // ------------------------------------------------------------------

    private val tapLoopGuard = ArrayDeque<String>()
    private val tapLoopLock = Any()

    private fun isKeyguardLocked(context: Context): Boolean = try {
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    } catch (_: Throwable) {
        false
    }

    private fun sawOf(a11y: AutomationAccessibilityService?): List<String> = try {
        a11y?.flatTexts()?.second?.take(30) ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    /** Every verified-tool refusal carries the currently visible texts (<=30). */
    private fun verifiedError(message: String, a11y: AutomationAccessibilityService?): McpToolResult =
        errorResult("$message saw=${JSONArray(sawOf(a11y))}")

    /** Cap a text list at 200 entries / ~8000 JSON chars; second = truncated. */
    private fun capTexts(texts: List<String>): Pair<JSONArray, Boolean> {
        val arr = JSONArray()
        var truncated = texts.size > 200
        for (t in texts.take(200)) {
            if (arr.length() > 0 && arr.toString().length + t.length + 3 > 8000) {
                truncated = true
                break
            }
            arr.put(t)
        }
        return arr to truncated
    }

    private fun implUiObserveVerified(context: Context, args: JSONObject): McpToolResult {
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected saw=[]")
        if (isKeyguardLocked(context)) {
            return verifiedError(
                "device locked (keyguard) — unlock the device; PIN entry is never attempted", a11y
            )
        }
        val timeoutMs = args.optInt("timeout_ms", 4000).coerceIn(500, 15_000).toLong()
        val q = args.optString("q", "").trim()
        val probe = try { a11y.dumpRoot() } catch (_: Throwable) { null }
        if (probe == null) {
            if (args.optBoolean("screenshot_fallback", false)) {
                val shot = ScreenshotManager.captureBlocking("png")
                    ?: return verifiedError("screenshot fallback failed — no capture path", a11y)
                val epochFb = try { a11y.flatTexts().first } catch (_: Throwable) { 0L }
                val head = JSONObject()
                    .put("epoch", epochFb)
                    .put("stable", false)
                    .put("fallback", "screenshot")
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", head.toString()))
                    .put(
                        JSONObject().put("type", "image")
                            .put("data", Base64.encodeToString(shot.bytes, Base64.NO_WRAP))
                            .put("mimeType", shot.mime)
                    )
                return McpToolResult(content, false)
            }
            return verifiedError("no accessibility root (dumpRoot null)", a11y)
        }
        val (epoch, texts, stable) = a11y.observeStable(timeoutMs)
        val filtered = if (q.isEmpty()) texts else texts.filter { it.contains(q, ignoreCase = true) }
        val (arr, truncated) = capTexts(filtered)
        val out = JSONObject().put("epoch", epoch).put("stable", stable)
        val pkg = try { JSONObject(probe.toString()).optString("package", "") } catch (_: Throwable) { "" }
        if (pkg.isNotEmpty()) out.put("package", pkg)
        out.put("truncated", truncated).put("texts", arr)
        return textResult(out.toString())
    }

    /** Fresh-dump substring search (text/desc/id, case-insensitive) -> node center. */
    private fun findInDump(node: JSONObject, q: String, clickableOnly: Boolean): Pair<Int, Int>? {
        if (!clickableOnly || node.optBoolean("clickable", false)) {
            val hit = listOf(node.optString("text"), node.optString("desc"), node.optString("id"))
                .any { it.contains(q, ignoreCase = true) }
            if (hit) {
                val p = node.optString("bounds").split(",").mapNotNull { it.trim().toIntOrNull() }
                if (p.size == 4) return ((p[0] + p[2]) / 2) to ((p[1] + p[3]) / 2)
            }
        }
        node.optJSONArray("children")?.let { kids ->
            for (i in 0 until kids.length()) {
                kids.optJSONObject(i)?.let { child ->
                    findInDump(child, q, clickableOnly)?.let { return it }
                }
            }
        }
        return null
    }

    private fun implTapVerified(context: Context, args: JSONObject): McpToolResult {
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected saw=[]")
        if (args.optBoolean("destructive", false)) {
            if (isKeyguardLocked(context)) {
                return verifiedError(
                    "device locked (keyguard) — unlock the device; PIN entry is never attempted", a11y
                )
            }
            if (!args.optBoolean("confirm", false)) {
                return verifiedError("destructive tap refused: pass confirm:true to proceed", a11y)
            }
        }
        val metrics0 = a11y.resources.displayMetrics
        val w0 = metrics0.widthPixels
        val h0 = metrics0.heightPixels
        val q = args.optString("q", "").trim()
        var tx = args.optInt("x", -1)
        var ty = args.optInt("y", -1)
        if (q.isNotEmpty()) {
            val dump = try { a11y.dumpRoot() } catch (_: Throwable) { null }
                ?: return verifiedError("no accessibility root (dumpRoot null) — cannot resolve q='$q'", a11y)
            val parsed = try { JSONObject(dump.toString()) } catch (_: Throwable) { null }
                ?: return verifiedError("dumpRoot unparseable — cannot resolve q='$q'", a11y)
            val tree = parsed.optJSONObject("node") ?: parsed
            val hit = findInDump(tree, q, args.optBoolean("clickable_only", false))
                ?: return verifiedError("q='$q' not found in current dump", a11y)
            tx = hit.first
            ty = hit.second
        }
        if (tx < 0 || ty < 0) return verifiedError("missing target: provide x/y or q", a11y)
        val metricsNow = a11y.resources.displayMetrics
        if (metricsNow.widthPixels != w0 || metricsNow.heightPixels != h0) {
            return verifiedError(
                "display rotated (${w0}x$h0 -> ${metricsNow.widthPixels}x${metricsNow.heightPixels}) — tap aborted",
                a11y
            )
        }
        val (preEpoch, preTexts) = try { a11y.flatTexts() } catch (_: Throwable) { 0L to emptyList() }
        val loopKey = "tap:$tx,$ty:$q:${preTexts.hashCode()}"
        synchronized(tapLoopLock) {
            if (tapLoopGuard.count { it == loopKey } >= 3) {
                return errorResult(
                    "loop detected: same tap on unchanged screen 3x — refusing blind retry saw=${JSONArray(sawOf(a11y))}"
                )
            }
            tapLoopGuard.addLast(loopKey)
            while (tapLoopGuard.size > 8) tapLoopGuard.removeFirst()
        }
        val dispatched = a11y.tap(tx.toFloat(), ty.toFloat())
        val expectText = args.optString("expect_text", "").trim()
        val expectPkg = args.optString("expect_package", "").trim()
        val hasExpect = expectText.isNotEmpty() || expectPkg.isNotEmpty()
        val timeoutMs = args.optInt("timeout_ms", 4000).coerceIn(500, 15_000).toLong()
        val deadline = System.currentTimeMillis() + timeoutMs
        val preSet = preTexts.toSet()
        var verified = false
        var changed = false
        var lastEpoch = preEpoch
        var lastTexts = preTexts
        if (dispatched) {
            var polls = 0
            while (System.currentTimeMillis() < deadline) {
                val (epoch, texts, stable) = a11y.observeStable(600)
                polls++
                lastEpoch = epoch
                lastTexts = texts
                changed = texts.toSet() != preSet
                val met = if (hasExpect) {
                    var ok = true
                    if (expectText.isNotEmpty()) {
                        ok = ok && texts.any { it.contains(expectText, ignoreCase = true) }
                    }
                    if (expectPkg.isNotEmpty()) {
                        val nowPkg = try {
                            JSONObject(a11y.dumpRoot()?.toString() ?: "").optString("package", "")
                        } catch (_: Throwable) {
                            ""
                        }
                        ok = ok && nowPkg == expectPkg
                    }
                    ok
                } else {
                    changed
                }
                if (met) {
                    verified = true
                    break
                }
                if (stable && !changed && polls >= 2) break
            }
        }
        val out = JSONObject()
            .put("dispatched", dispatched)
            .put("verified", verified)
            .put("changed", changed)
            .put("epoch", lastEpoch)
            .put("state", if (verified) "ok" else "unknown")
            .put("x", tx)
            .put("y", ty)
        if (!verified) out.put("doNotRetryBlindly", true)
        out.put("saw", JSONArray(lastTexts.take(30)))
        return textResult(out.toString())
    }

    private fun implTypeVerified(context: Context, args: JSONObject): McpToolResult {
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected saw=[]")
        if (!args.has("text")) return verifiedError("missing required argument 'text'", a11y)
        val text = args.optString("text")
        val expect = args.optString("expect_text", text)
        val dispatched = try { a11y.inputText(text) } catch (_: Throwable) { false }
        val actual = try { a11y.focusedText() } catch (_: Throwable) { null }
        val verified = actual != null && (actual == expect || (expect.isNotEmpty() && actual.contains(expect)))
        val out = JSONObject()
            .put("dispatched", dispatched)
            .put("verified", verified)
            .put("actual", actual ?: JSONObject.NULL)
        if (!verified) out.put("saw", JSONArray(sawOf(a11y)))
        return textResult(out.toString())
    }

    private fun implScrollUntilVerified(context: Context, args: JSONObject): McpToolResult {
        val a11y = AutomationAccessibilityService.instance
            ?: return errorResult("automation accessibility service not connected saw=[]")
        val direction = args.optString("direction", "").trim().lowercase(Locale.US)
        if (direction.isEmpty()) {
            return verifiedError("missing required argument 'direction'", a11y)
        }
        if (direction !in setOf("up", "down", "left", "right")) {
            return verifiedError("invalid direction '$direction'", a11y)
        }
        val until = args.optString("until_text", "").trim()
        val maxScrolls = args.optInt("max_scrolls", 20).coerceIn(0, 60)
        val collect = args.optBoolean("collect", false)
        fun hit(ts: List<String>): Boolean =
            until.isNotEmpty() && ts.any { it.contains(until, ignoreCase = true) }
        val collected = LinkedHashSet<String>()
        var texts = a11y.observeStable().second
        if (collect) collected.addAll(texts)
        var stop = "max-scrolls"
        var stale = 0
        var scrolls = 0
        if (hit(texts)) stop = "found"
        while (stop == "max-scrolls" && scrolls < maxScrolls) {
            when (direction) {
                "up", "down" -> a11y.scroll(direction)
                "left" -> {
                    val m = a11y.resources.displayMetrics
                    val cy = m.heightPixels / 2f
                    a11y.swipe(m.widthPixels * 0.80f, cy, m.widthPixels * 0.20f, cy, 350L)
                }
                else -> {
                    val m = a11y.resources.displayMetrics
                    val cy = m.heightPixels / 2f
                    a11y.swipe(m.widthPixels * 0.20f, cy, m.widthPixels * 0.80f, cy, 350L)
                }
            }
            scrolls++
            val next = a11y.observeStable(2500).second
            if (collect) collected.addAll(next)
            if (hit(next)) {
                stop = "found"
                texts = next
                break
            }
            if (next.toSet() == texts.toSet()) stale++ else stale = 0
            texts = next
            if (stale >= 2) {
                stop = "end"
                break
            }
        }
        val (arr, truncated) = capTexts(if (collect) collected.toList() else texts)
        return textResult(
            JSONObject()
                .put("stop", stop)
                .put("scrolls", scrolls)
                .put("truncated", truncated)
                .put("texts", arr)
                .toString()
        )
    }

    private fun implLogsRecent(args: JSONObject): McpToolResult {
        val limit = args.optInt("limit", 50).coerceIn(1, 200)
        val events = AppLogEngine.snapshot().takeLast(limit)
        val arr = JSONArray()
        events.forEach { e ->
            arr.put(
                JSONObject()
                    .put("time_ms", e.timeMs)
                    .put("severity", e.severity.name)
                    .put("tag", e.tag)
                    .put("message", e.message)
            )
        }
        val crash = AppLogEngine.lastCrash()
        val crashText = when {
            crash == null -> JSONObject.NULL
            crash.length > 2000 -> crash.take(2000) + "\n…(truncated)"
            else -> crash
        }
        return textResult(
            JSONObject()
                .put("count", events.size)
                .put("events", arr)
                .put("last_crash", crashText)
                .toString()
        )
    }

    private fun implBridgeInfo(context: Context): McpToolResult {
        val port = HttpServerEngine.port(context)
        val iso = if (HttpServerEngine.running && HttpServerEngine.startedAtWallMs > 0) {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                .format(Date(HttpServerEngine.startedAtWallMs))
        } else {
            "not started"
        }
        val lan = DeviceState.lanIp()
        val ssid = DeviceState.wifiSsid(context) ?: "n/a"
        val text = buildString {
            appendLine("OmniCompanion MCP bridge")
            appendLine("server: running since $iso on port $port")
            appendLine("lan:    http://$lan:$port/mcp   (wifi: $ssid)")
            appendLine("usb:    adb forward tcp:$port tcp:$port → http://127.0.0.1:$port/mcp")
            appendLine("relay:  3-tier via TransportFailoverManager (see gateway_status)")
            appendLine("rest:   GET /health /api/status /api/location /api/apps /api/nodes /api/notifications /api/screenshot /api/logs /api/transport /api/ai/status; POST /api/action/{tap,swipe,key,app,lock} /api/shizuku/exec /api/ai/prompt /api/ai/boot /api/termux/run")
        }
        return textResult(text.trimEnd())
    }

    // ------------------------------------------------------------------ //
    // Task-mandated extra (not in the 53-descriptor catalog)
    // ------------------------------------------------------------------ //

    private fun implLocationGet(context: Context): McpToolResult {
        val lm = context.getSystemService(LocationManager::class.java)
            ?: return errorResult("LocationManager unavailable on this device")
        var best: Location? = null
        for (provider in listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )) {
            try {
                val loc = lm.getLastKnownLocation(provider)
                if (loc != null && (best == null || loc.time > best.time)) best = loc
            } catch (e: SecurityException) {
                return errorResult("location permission not granted — grant ACCESS_FINE/COARSE location to OmniCompanion")
            } catch (_: Throwable) {
                // provider missing on this device
            }
        }
        val fix = best
            ?: return errorResult("no location fix available (no last-known location from gps/network/passive providers)")
        return textResult(
            JSONObject()
                .put("provider", fix.provider ?: JSONObject.NULL)
                .put("latitude", fix.latitude)
                .put("longitude", fix.longitude)
                .put("accuracy_m", fix.accuracy.toDouble())
                .put("time_ms", fix.time)
                .toString()
        )
    }

    // ------------------------------------------------------------------ //
    // v6.5.0 impls — alarm / DND / notify / jobs / screen time
    // ------------------------------------------------------------------ //

    private fun implAlarmSet(context: Context, args: JSONObject): McpToolResult = textResult(
        AlarmScheduler.set(
            context,
            id = args.optString("id").takeIf { it.isNotEmpty() },
            label = args.optString("label", "Alarm"),
            atEpochMillis = if (args.has("at")) args.getLong("at") else null,
            inMinutes = if (args.has("in_minutes")) args.getLong("in_minutes") else null,
            sound = args.optString("sound", "alarm"),
            snoozeMinutes = args.optInt("snooze_minutes", 5),
            vibrate = args.optBoolean("vibrate", true),
            repeatDaily = args.optBoolean("repeat_daily", false),
            hour = if (args.has("hour")) args.getInt("hour") else null,
            minutes = if (args.has("minutes")) args.getInt("minutes") else null
        ).toString()
    )

    private fun implAlarmTimerSet(context: Context, args: JSONObject): McpToolResult = textResult(
        AlarmScheduler.setTimer(
            context,
            label = args.optString("label", "Timer"),
            minutes = requiredLong(args, "minutes"),
            sound = args.optString("sound", "alarm")
        ).toString()
    )

    private fun implAlarmRoutineSet(context: Context, args: JSONObject): McpToolResult = textResult(
        AlarmScheduler.setRoutine(
            context,
            routineId = args.optString("routine_id").takeIf { it.isNotEmpty() },
            label = args.optString("label", "Routine"),
            hour = args.getInt("hour"),
            minutes = args.getInt("minutes"),
            days = args.optJSONArray("days")?.let { d -> (0 until d.length()).map { d.getInt(it) } }
                ?: emptyList(),
            sound = args.optString("sound", "alarm"),
            snoozeMinutes = args.optInt("snooze_minutes", 5),
            vibrate = args.optBoolean("vibrate", true)
        ).toString()
    )

    private fun implAlarmClockApp(context: Context, args: JSONObject): McpToolResult = textResult(
        AlarmScheduler.setInClockApp(
            context,
            hour = args.getInt("hour"),
            minutes = args.getInt("minutes"),
            message = args.optString("message", "OmniCompanion"),
            skipUi = args.optBoolean("skip_ui", true)
        ).toString()
    )

    private fun implDndStatus(context: Context): McpToolResult = textResult(
        org.json.JSONObject()
            .put("mode", DndController.currentMode(context))
            .put("access_granted", DndController.isAccessGranted(context))
            .put("modes", "none=total silence, priority, alarms, all=DND off")
            .toString()
    )

    private fun implNotifySend(context: Context, args: JSONObject): McpToolResult = textResult(
        NotifySender.send(
            context,
            title = requiredString(args, "title"),
            text = requiredString(args, "text"),
            id = args.optInt("id", 0),
            style = args.optString("style", "text")
        ).toString()
    )

    private fun implNotifyCustom(context: Context, args: JSONObject): McpToolResult = textResult(
        NotifySender.send(
            context,
            title = requiredString(args, "title"),
            text = requiredString(args, "text"),
            id = args.optInt("id", 0),
            style = args.optString("style", "big_text"),
            color = if (!args.has("color") || args.isNull("color")) null else {
                val raw = args.opt("color")
                when (raw) {
                    is Number -> raw.toInt()
                    is String -> try { android.graphics.Color.parseColor(raw) } catch (_: Throwable) { null }
                    else -> null
                }
            },
            timeoutMs = args.optLong("timeout_ms", 0),
            importance = when (args.optString("importance", "high")) {
                "max" -> NotificationManager.IMPORTANCE_MAX
                else -> NotificationManager.IMPORTANCE_HIGH
            },
            vibrate = args.optBoolean("vibrate", true)
        ).toString()
    )

    private fun implFakeCallStart(context: Context, args: JSONObject): McpToolResult = textResult(
        FakeCall.start(
            context,
            callerName = requiredString(args, "caller_name"),
            callerNumber = requiredString(args, "caller_number"),
            audioPathRel = requiredString(args, "audio_path_rel"),
            durationMs = args.optLong("duration_ms", 30000)
        ).toString()
    )

    private fun implFakeCallEnd(): McpToolResult = textResult(FakeCall.end().toString())

    private fun implJobsSet(context: Context, args: JSONObject): McpToolResult = textResult(
        JobEngine.set(
            context,
            id = args.optString("id").takeIf { it.isNotEmpty() },
            label = args.optString("label", "job"),
            trigger = args.optJSONObject("trigger"),
            action = requiredString(args, "action"),
            payload = args.optJSONObject("payload")
        ).toString()
    )

    private fun requiredLong(args: JSONObject, key: String): Long {
        val v = args.optLong(key, -1)
        if (v <= 0) throw IllegalArgumentException("missing/invalid required argument '$key' (positive integer expected)")
        return v
    }

    // ------------------------------------------------------------------ //
    // Constants
    // ------------------------------------------------------------------ //

    private const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val FILES_LIST_MAX = 500
    private const val MEDIA_BLOB_MAX_BYTES = 2097152
}
