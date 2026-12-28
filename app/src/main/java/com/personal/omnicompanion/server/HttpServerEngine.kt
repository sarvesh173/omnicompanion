package com.personal.omnicompanion.server

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import com.personal.omnicompanion.BuildConfig
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.CapabilityState
import com.personal.omnicompanion.core.Constants
import com.personal.omnicompanion.core.CryptoPrefs
import com.personal.omnicompanion.core.DeviceState
import com.personal.omnicompanion.core.LogBus
import com.personal.omnicompanion.core.RootBridge
import com.personal.omnicompanion.core.PermissionRegistry
import com.personal.omnicompanion.core.Prefs
import com.personal.omnicompanion.core.RuntimePermissions
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.core.TermuxBridge
import com.personal.omnicompanion.core.VivoHelper
import com.personal.omnicompanion.ai.LocalEdgeLlmBridge
import com.personal.omnicompanion.network.TransportFailoverManager
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver
import com.personal.omnicompanion.service.AutomationAccessibilityService
import com.personal.omnicompanion.service.CompanionForegroundService
import com.personal.omnicompanion.service.NotificationStreamService
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.*
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

/**
 * Embedded Ktor (CIO) HTTP + MCP server. Binds 0.0.0.0:<per-device port> (Prefs.serverPort) and serves the
 * REST automation API, the JSON-RPC 2.0 /mcp endpoint (Streamable HTTP) and a
 * WebSocket live log stream.
 */
object HttpServerEngine {

    /** Live bind port: per-device stored port, created once per install. */
    fun port(ctx: Context): Int {
        val stored = Prefs.serverPort(ctx)
        if (stored in 1024..65535) return stored
        val chosen = (20000..29999).random()
        Prefs.setServerPort(ctx, chosen)
        return chosen
    }

    /** Legacy name kept for internal call sites; prefer port(ctx). */
    const val PORT = Constants.SERVER_PORT

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    var startedAtWallMs: Long = 0L

    private var engine: ApplicationEngine? = null

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun start(context: Context) {
        if (running) return
        val appCtx = context.applicationContext
        try {
            val bindPort = port(appCtx)
            engine = embeddedServer(CIO, host = "0.0.0.0", port = bindPort) {
                install(WebSockets)
                install(CORS) {
                    anyHost()
                    allowMethod(HttpMethod.Get)
                    allowMethod(HttpMethod.Post)
                    allowMethod(HttpMethod.Delete)
                    allowMethod(HttpMethod.Options)
                    allowHeader(io.ktor.http.HttpHeaders.ContentType)
                    allowHeader("MCP-Protocol-Version")
                    allowHeader("MCP-Session-Id")
                    allowNonSimpleContentTypes = true
                }
                install(ContentNegotiation) { json(json) }

                // v2 spec: capture every incoming HTTP request in the log engine.
                intercept(io.ktor.server.application.ApplicationCallPipeline.Monitoring) {
                    val c = this.context as io.ktor.server.application.ApplicationCall
                    AppLogEngine.info("HTTP", "${c.request.httpMethod.value} ${c.request.uri}")
                }

                routing {
                    get("/") { call.respondText(landingPage(appCtx), ContentType.Text.Html) }
                    get("/health") {
                        call.respond(buildJsonObject { put("ok", true) })
                    }

                    get("/api/status") { call.respond(statusJson(appCtx)) }
                    get("/api/location") { call.respond(locationJson(appCtx)) }
                    get("/api/apps") { call.respond(appsJson(appCtx)) }
                    get("/api/nodes") {
                        val dump = AutomationAccessibilityService.instance?.dumpRoot()
                        call.respond(dump ?: errJson("Accessibility service not connected — enable it in dashboard first"))
                    }
                    get("/api/notifications") { call.respond(notificationsJson()) }
                    get("/api/screenshot") {
                        val format = call.request.queryParameters["format"] ?: "png"
                        val shot = ScreenshotManager.captureBlocking(format)
                        if (shot == null) call.respond(
                            HttpStatusCode.Conflict,
                            errJson("Silent capture unavailable — enable the Accessibility service (primary) or start Shizuku (fallback)")
                        ) else {
                            call.response.header("Cache-Control", "no-store")
                            call.respondBytes(shot.bytes, ContentType.parse(shot.mime))
                        }
                    }

                    post("/api/action/tap") {
                        val req = call.receive<TapRequest>()
                        call.respond(tapJson(req.x, req.y))
                    }
                    post("/api/action/swipe") {
                        val req = call.receive<SwipeRequest>()
                        call.respond(swipeJson(req.x1, req.y1, req.x2, req.y2, req.duration))
                    }
                    post("/api/action/key") {
                        val req = call.receive<KeyRequest>()
                        call.respond(keyJson(appCtx, req.key))
                    }
                    post("/api/action/app") {
                        val req = call.receive<AppRequest>()
                        call.respond(appJson(appCtx, req.pkg))
                    }
                    post("/api/action/lock") { call.respond(lockJson(appCtx)) }

                    get("/api/shizuku/status") { call.respond(shizukuStatusJson(appCtx)) }
                    post("/api/shizuku/exec") {
                        val req = call.receive<ShizukuExecRequest>()
                        call.respond(shizukuExecJson(req.command))
                    }

                    // ---- v4.0 triple-tier transport & local edge AI ----
                    get("/api/transport") {
                        val engine = TransportFailoverManager.instance
                        call.respondText(
                            (engine?.stateSnapshot()
                                ?: org.json.JSONObject()
                                    .put("ok", false)
                                    .put("state", "DISCONNECTED")
                                    .put("active_tier", "NONE")
                                    .put("error", "transport engine not running"))
                                .toString(),
                            ContentType.Application.Json
                        )
                    }
                    get("/api/ai/status") {
                        call.respondText(
                            LocalEdgeLlmBridge.stateSnapshot().toString(),
                            ContentType.Application.Json
                        )
                    }
                    post("/api/ai/prompt") {
                        val req = call.receive<AiPromptRequest>()
                        val reply = withContext(Dispatchers.IO) {
                            LocalEdgeLlmBridge.processQuerySync(req.prompt)
                        }
                        call.respond(
                            buildJsonObject {
                                put("ok", true)
                                put("prompt", req.prompt)
                                put("reply", reply)
                            }
                        )
                    }
                    post("/api/ai/boot") {
                        val result = withContext(Dispatchers.IO) { LocalEdgeLlmBridge.bootDaemon() }
                        call.respond(
                            buildJsonObject {
                                put("ok", !result.contains("failed") && !result.contains("required"))
                                put("result", result)
                            }
                        )
                    }

                    // ---- v2/v3.1 diagnostics & log endpoints ----
                    get("/api/logs") {
                        val level = call.request.queryParameters["level"]
                        val events = AppLogEngine.snapshot().filter {
                            level.isNullOrBlank() || it.severity.name.equals(level, ignoreCase = true)
                        }
                        call.respond(buildJsonObject {
                            put("ok", true)
                            put("count", events.size)
                            put("capacity", AppLogEngine.CAPACITY)
                            put("events", buildJsonArray {
                                events.forEach { e ->
                                    add(buildJsonObject {
                                        put("time_ms", e.timeMs)
                                        put("severity", e.severity.name)
                                        put("tag", e.tag)
                                        put("message", e.message)
                                    })
                                }
                            })
                        })
                    }
                    get("/api/logs/crash") {
                        val last = AppLogEngine.lastCrash()
                        if (last == null) call.respondText("No crash recorded.", ContentType.Text.Plain)
                        else call.respondText(last, ContentType.Text.Plain)
                    }
                    get("/api/logcat") {
                        val tail = call.request.queryParameters["tail"]?.toIntOrNull() ?: 200
                        if (!ShizukuBridge.permissionGranted()) {
                            call.respond(
                                HttpStatusCode.Conflict,
                                errJson("logcat requires Shizuku running + permission granted")
                            )
                        } else {
                            val r = try {
                                ShizukuBridge.exec("logcat -d -t ${tail.coerceIn(10, 2000)}")
                            } catch (t: Throwable) {
                                null
                            }
                            if (r == null) call.respond(
                                HttpStatusCode.InternalServerError,
                                errJson("logcat execution failed")
                            ) else call.respondText(r.stdout, ContentType.Text.Plain)
                        }
                    }

                    // ---- MCP Streamable HTTP transport ----
                    post("/mcp") {
                        val body = call.receiveText()
                        val (status, json) = withContext(Dispatchers.IO) {
                            McpServer.handle(appCtx, body)
                        }
                        if (json.isEmpty()) {
                            call.respondText("", ContentType.Application.Json, HttpStatusCode.Accepted)
                        } else {
                            call.respondText(json, ContentType.Application.Json, HttpStatusCode.fromValue(status))
                        }
                    }
                    get("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }

                    // ---- v6.0 MCP metadata + Termux bridge ----
                    get("/api/mcp-info") {
                        call.respondText(
                            org.json.JSONObject()
                                .put("transport", "streamable-http")
                                .put("endpoint", "http://127.0.0.1:${port(appCtx)}/mcp")
                                .put("protocolVersion", Constants.PROTOCOL_VERSION)
                                .put("toolCount", McpToolRegistry.listTools().length())
                                .put("adbForward", "adb forward tcp:${port(appCtx)} tcp:${port(appCtx)}")
                                .put("tailscaleEndpoint", DeviceState.tailscaleIp()?.let { "http://$it:${port(appCtx)}" })
                                .toString(),
                            ContentType.Application.Json
                        )
                    }
                    post("/api/termux/run") {
                        val req = call.receive<TermuxRunRequest>()
                        val resp = if (!TermuxBridge.isTermuxInstalled(appCtx)) {
                            errJson("Termux not installed")
                        } else if (req.scriptPath.isBlank()) {
                            errJson("Missing 'script' field")
                        } else {
                            try {
                                TermuxBridge.runCommand(appCtx, req.scriptPath, req.arguments)
                                okJson { put("dispatched", true) }
                            } catch (t: Throwable) {
                                errJson("Termux dispatch failed: ${t.message}")
                            }
                        }
                        call.respond(resp)
                    }

                    webSocket("/ws/logs") {
                        AppLogEngine.info("WS", "WS log client connected")
                        val job = launch { AppLogEngine.flow.collect { send(Frame.Text(it)) } }
                        try {
                            for (frame in incoming) {
                                if (frame is Frame.Text && frame.readText().equals("ping", ignoreCase = true)) {
                                    send(Frame.Text("pong"))
                                }
                            }
                        } catch (_: kotlinx.coroutines.channels.ClosedReceiveChannelException) {
                            // client gone
                        }
                        job.cancel()
                    }
                }
            }
            engine?.start(wait = false)
            running = true
            startedAtWallMs = System.currentTimeMillis()
            LogBus.log("HTTP+MCP server listening on 0.0.0.0:$bindPort")
        } catch (t: Throwable) {
            running = false
            LogBus.log("Server start failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    fun stop() {
        try {
            engine?.stop(500, 2000)
        } catch (_: Throwable) {
        }
        engine = null
        running = false
        LogBus.log("HTTP+MCP server stopped")
    }

    // ------------------------------------------------------------------ //
    // REST / action helpers
    // ------------------------------------------------------------------ //

    private fun errJson(message: String): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", message)
    }

    private fun okJson(extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put("ok", true)
        extra()
    }

    private fun tapJson(x: Float, y: Float): JsonObject {
        val a11y = AutomationAccessibilityService.instance
            ?: return errJson("Accessibility service not connected — enable it in dashboard first")
        return buildJsonObject {
            put("ok", true)
            put("dispatched", a11y.tap(x, y))
            put("x", x)
            put("y", y)
        }
    }

    private fun swipeJson(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long): JsonObject {
        val a11y = AutomationAccessibilityService.instance
            ?: return errJson("Accessibility service not connected — enable it in dashboard first")
        return buildJsonObject {
            put("ok", true)
            put("dispatched", a11y.swipe(x1, y1, x2, y2, duration))
            put("from", buildJsonArray { add(x1); add(y1) })
            put("to", buildJsonArray { add(x2); add(y2) })
            put("duration_ms", duration)
        }
    }

    private fun longPressJson(x: Float, y: Float, duration: Long): JsonObject {
        val a11y = AutomationAccessibilityService.instance
            ?: return errJson("Accessibility service not connected — enable it in dashboard first")
        return buildJsonObject {
            put("ok", true)
            put("dispatched", a11y.longPress(x, y, duration))
            put("x", x)
            put("y", y)
            put("duration_ms", duration)
        }
    }

    private fun scrollJson(direction: String): JsonObject {
        val a11y = AutomationAccessibilityService.instance
            ?: return errJson("Accessibility service not connected — enable it in dashboard first")
        return buildJsonObject {
            put("ok", true)
            put("dispatched", a11y.scroll(direction))
            put("direction", direction)
        }
    }

    private fun logsJson(level: String?): JsonObject {
        val events = AppLogEngine.snapshot().filter {
            level.isNullOrBlank() || it.severity.name.equals(level, ignoreCase = true)
        }
        return buildJsonObject {
            put("ok", true)
            put("count", events.size)
            put("events", buildJsonArray {
                events.forEach { e ->
                    add(buildJsonObject {
                        put("time_ms", e.timeMs)
                        put("severity", e.severity.name)
                        put("tag", e.tag)
                        put("message", e.message)
                    })
                }
            })
        }
    }

    private fun logcatJson(tail: Int): JsonObject {
        if (!ShizukuBridge.permissionGranted())
            return errJson("logcat requires Shizuku running + permission granted")
        return try {
            val r = ShizukuBridge.exec("logcat -d -t ${tail.coerceIn(10, 2000)}")
            buildJsonObject {
                put("ok", true)
                put("tail", tail)
                put("output", r.stdout)
            }
        } catch (t: Throwable) {
            errJson("logcat failed: ${t.message}")
        }
    }

    private fun keyJson(ctx: Context, key: String): JsonObject {
        if (key.lowercase() == "lock") return lockJson(ctx)
        val a11y = AutomationAccessibilityService.instance
            ?: return errJson("Accessibility service not connected — enable it in dashboard first")
        val ok = a11y.pressKey(key)
        return if (ok) okJson { put("key", key) }
        else errJson("Unknown or failed key: $key")
    }

    private fun lockJson(ctx: Context): JsonObject {
        val ok = CompanionDeviceAdminReceiver.lockNow(ctx)
        return if (ok) okJson { put("action", "lock_screen") }
        else errJson("Device admin not enabled — enable 'OmniCompanion Admin Policy' in device admin settings, or use Shizuku: input keyevent 26")
    }

    private fun appJson(ctx: Context, pkg: String): JsonObject {
        if (pkg.isBlank()) return errJson("Missing 'package' field")
        return try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
            if (intent == null) errJson("No launchable activity found for $pkg")
            else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                okJson { put("launched", pkg) }
            }
        } catch (t: Throwable) {
            errJson("Launch failed: ${t.message}")
        }
    }

    private fun appsJson(ctx: Context): JsonArray {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val items = pm.queryIntentActivities(launcher, 0).map { ri ->
            buildJsonObject {
                put("package", ri.activityInfo.packageName)
                put("label", ri.loadLabel(pm).toString())
                put("activity", ri.activityInfo.name)
            }
        }
        return buildJsonArray {
            items.sortedBy { it["label"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "" }.forEach { add(it) }
        }
    }

    private fun notificationsJson(): JsonArray {
        val items = NotificationStreamService.snapshot().map {
            buildJsonObject {
                put("package", it.packageName)
                put("title", it.title)
                put("text", it.text)
                put("big_text", it.bigText)
                put("post_time", it.postTime)
            }
        }
        return buildJsonArray { items.forEach { add(it) } }
    }

    private fun shizukuStatusJson(ctx: Context): JsonObject = buildJsonObject {
        put("ok", true)
        put("installed", CapabilityState.shizukuInstalled(ctx))
        put("binder_alive", ShizukuBridge.binderAlive())
        put("permission_granted", ShizukuBridge.permissionGranted())
        put("privileged_shell_available", ShizukuBridge.permissionGranted())
    }

    private fun shizukuExecJson(command: String): JsonObject {
        if (command.isBlank()) return errJson("Missing 'command' field")
        if (!ShizukuBridge.permissionGranted())
            return errJson("Shizuku not ready — install/start Shizuku manager and grant permission")
        return try {
            val r = ShizukuBridge.exec(command)
            buildJsonObject {
                put("ok", true)
                put("exit_code", r.exitCode)
                put("stdout", r.stdout)
                put("stderr", r.stderr)
            }
        } catch (t: Throwable) {
            errJson("Shizuku exec failed: ${t.message}")
        }
    }

    private fun statusJson(ctx: Context): JsonObject {
        val (batteryPct, charging) = DeviceState.battery(ctx)
        val (ramTotal, ramAvail) = DeviceState.ram(ctx)
        val (intTotal, intAvail, intOk) = DeviceState.internalStorage()
        val (extTotal, extAvail, extOk) = DeviceState.externalStorage()
        val lanIp = DeviceState.lanIp()
        val tsIp = DeviceState.tailscaleIp()
        val perms = RuntimePermissions.snapshot(ctx)
        val (permGranted, permTotal) = PermissionRegistry.grantedCount(ctx)
        return buildJsonObject {
            put("ok", true)
            put("service", "OmniCompanion")
            put("version", BuildConfig.VERSION_NAME)
            put("server_uptime_ms", if (running) System.currentTimeMillis() - startedAtWallMs else 0)
            put("device_uptime_ms", SystemClock.elapsedRealtime())
            put("endpoint", "http://$lanIp:${port(ctx)}")
            put("tailscale_endpoint", if (tsIp != null) "http://$tsIp:${port(ctx)}" else null)
            put("device", buildJsonObject {
                put("manufacturer", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("android_version", Build.VERSION.RELEASE)
                put("sdk_int", Build.VERSION.SDK_INT)
            })
            put("battery", buildJsonObject {
                put("level", batteryPct)
                put("charging", charging)
                put("temperature_c", DeviceState.batteryTemperature(ctx))
            })
            put("network", buildJsonObject {
                put("type", DeviceState.networkType(ctx))
                put("wifi_ssid", DeviceState.wifiSsid(ctx))
                put("lan_ip", lanIp)
                put("port", port(ctx))
                put("tailscale_ip", tsIp)
                put("tailscale_port", if (tsIp != null) port(ctx) else null)
            })
            put("memory", buildJsonObject {
                put("total_mb", ramTotal / 1048576)
                put("avail_mb", ramAvail / 1048576)
            })
            put("storage", buildJsonObject {
                put("internal", buildJsonObject {
                    put("total_gb", if (intOk) intTotal / 1073741824.0 else 0.0)
                    put("avail_gb", if (intOk) intAvail / 1073741824.0 else 0.0)
                    put("mounted", intOk)
                })
                put("external", buildJsonObject {
                    put("total_gb", if (extOk) extTotal / 1073741824.0 else 0.0)
                    put("avail_gb", if (extOk) extAvail / 1073741824.0 else 0.0)
                    put("mounted", extOk)
                })
            })
            put("capabilities", buildJsonObject {
                put("accessibility_connected", AutomationAccessibilityService.connected())
                put("notification_listener_connected", NotificationStreamService.connected())
                put("silent_screenshot_available", ScreenshotManager.available())
                put("device_admin_active", CompanionDeviceAdminReceiver.isAdminActive(ctx))
                put("shizuku", shizukuStatusJson(ctx))
                // Cached detect (probeGranted=false): zero su prompts on status polls.
                val rootStatus = RootBridge.detect(ctx, probeGranted = false)
                put("root_available", rootStatus.suPath != null)
                put("magisk_app", rootStatus.magiskApp)
                put("magisk_binary", rootStatus.magiskBinary)
            })
            put("transport", buildJsonObject {
                val engine = TransportFailoverManager.instance
                put("server_live", true) // HTTP answering = LAN server live (relay may still be down)
                if (engine == null) put("note", "LAN server live; relay transport not running")
                put("state", engine?.currentState?.name ?: "DISCONNECTED")
                put("active_tier", engine?.currentTier?.name ?: "NONE")
                put("tier_label", engine?.tierLabel ?: "No active tier")
                put("uptime_ms", engine?.uptimeMs ?: 0L)
                put("commands_executed", engine?.commandsExecuted ?: 0L)
                put("auth_failure", engine?.failureReason)
            })
            put("local_ai", buildJsonObject {
                put("state", LocalEdgeLlmBridge.cachedState.name)
                put("endpoint", LocalEdgeLlmBridge.cachedEndpoint)
            })
            put("permissions", buildJsonObject {
                put("granted_count", permGranted)
                put("total", permTotal)
                put("detail", buildJsonObject { perms.forEach { (k, v) -> put(k, v) } })
            })
            put("special_access", buildJsonObject {
                put("battery_optimization_exempt", CapabilityState.isBatteryExempt(ctx))
                put("all_files_access", CapabilityState.allFilesAccess())
                put("display_over_apps", CapabilityState.canDrawOverlays(ctx))
                put("write_system_settings", CapabilityState.canWriteSettings(ctx))
            })
        }
    }

    private suspend fun locationJson(ctx: Context): JsonObject {
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return errJson("Location permission not granted")
        val loc = currentLocation(ctx) ?: bestLastKnown(ctx)
        return if (loc == null) errJson("No location available (providers off or timeout)")
        else buildJsonObject {
            put("ok", true)
            put("provider", loc.provider ?: "")
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            put("accuracy_m", if (loc.hasAccuracy()) loc.accuracy.toDouble() else null)
            put("altitude_m", if (loc.hasAltitude()) loc.altitude else null)
            put("speed_mps", if (loc.hasSpeed()) loc.speed.toDouble() else null)
            put("bearing_deg", if (loc.hasBearing()) loc.bearing.toDouble() else null)
            put("time_ms", loc.time)
            put("elapsed_realtime_ns", loc.elapsedRealtimeNanos)
        }
    }

    private suspend fun currentLocation(ctx: Context): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        return withTimeoutOrNull(8000L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (cont.isActive) {
                            runCatching { cont.resume(location) }
                        }
                    }
                }
                cont.invokeOnCancellation {
                    try { lm.removeUpdates(listener) } catch (_: Throwable) {}
                }
                var anyRequested = false
                for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused")) {
                    try {
                        lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                        anyRequested = true
                    } catch (_: Throwable) {
                        // provider absent
                    }
                }
                if (!anyRequested) {
                    if (cont.isActive) runCatching { cont.resume(null) }
                }
            }
        }
    }

    private fun bestLastKnown(ctx: Context): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        var best: Location? = null
        for (provider in lm.allProviders) {
            try {
                val loc = lm.getLastKnownLocation(provider)
                if (loc != null && (best == null || loc.time > best.time)) best = loc
            } catch (_: SecurityException) {
            } catch (_: Throwable) {
            }
        }
        return best
    }

    // ------------------------------------------------------------------ //
    // Landing page
    // ------------------------------------------------------------------ //

    private fun landingPage(ctx: Context): String {
        val PORT = port(ctx)
        val ip = DeviceState.lanIp()
        return """
        <!DOCTYPE html>
        <html><head><meta charset="utf-8"><title>OmniCompanion Bridge</title>
        <style>
          body{font-family:system-ui,-apple-system,sans-serif;max-width:720px;margin:40px auto;padding:0 16px;color:#1a1a1a}
          h1{font-size:1.6rem} h2{font-size:1.05rem;margin-top:1.6em;color:#00695C}
          pre{background:#f4f6f8;border-radius:10px;padding:14px;overflow-x:auto;font-size:.85rem}
          code{color:#00695C}
          .badge{display:inline-block;background:#00695C;color:#fff;border-radius:99px;padding:2px 10px;font-size:.75rem}
        </style></head><body>
        <h1>&#129302; OmniCompanion Bridge <span class="badge">live</span></h1>
        <p>Self-hosted Android automation bridge. REST + MCP on port <b>$PORT</b> &middot; WS logs at <code>/ws/logs</code>.</p>
        <h2>Status</h2>
        <pre>curl http://$ip:$PORT/api/status</pre>
        <h2>Tap the screen</h2>
        <pre>curl -X POST http://$ip:$PORT/api/action/tap \
  -H 'Content-Type: application/json' \
  -d '{"x": 500, "y": 1200}'</pre>
        <h2>Inspect the UI tree</h2>
        <pre>curl http://$ip:$PORT/api/nodes</pre>
        <h2>MCP &mdash; list tools (JSON-RPC 2.0)</h2>
        <pre>curl -X POST http://$ip:$PORT/mcp \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'</pre>
        <h2>Screenshot</h2>
        <pre>curl http://$ip:$PORT/api/screenshot -o screen.png</pre>
        <h2>Privileged shell (Shizuku)</h2>
        <pre>curl -X POST http://$ip:$PORT/api/shizuku/exec \
  -H 'Content-Type: application/json' \
  -d '{"command": "dumpsys battery"}'</pre>
        </body></html>
        """.trimIndent()
    }
}

// ---------------- request DTOs ---------------- //

@Serializable
data class TapRequest(val x: Float = 0f, val y: Float = 0f)

@Serializable
data class SwipeRequest(
    val x1: Float = 0f,
    val y1: Float = 0f,
    val x2: Float = 0f,
    val y2: Float = 0f,
    val duration: Long = 300L
)

@Serializable
data class KeyRequest(val key: String = "home")

@Serializable
data class AppRequest(@SerialName("package") val pkg: String = "")

@Serializable
data class ShizukuExecRequest(val command: String = "")

@Serializable
data class AiPromptRequest(val prompt: String = "")

@Serializable
data class TermuxRunRequest(
    @SerialName("script") val scriptPath: String = "",
    @SerialName("args") val arguments: List<String> = emptyList()
)
