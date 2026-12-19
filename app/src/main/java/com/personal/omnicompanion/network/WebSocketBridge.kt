package com.personal.omnicompanion.network

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.personal.omnicompanion.BuildConfig
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.CryptoPrefs
import com.personal.omnicompanion.core.DeviceState
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver
import com.personal.omnicompanion.service.AutomationAccessibilityService
import com.personal.omnicompanion.service.NotificationStreamService
import com.personal.omnicompanion.server.ScreenshotManager
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Outbound Encrypted WebSocket Bridge (v3.1 "Ultimate WebSocket Edition").
 *
 * The phone is a PERSISTENT OUTBOUND CLIENT that dials the Agent / Relay server
 * over ws:// or wss:// — this defeats carrier CGNAT (no inbound ports on 4G)
 * and DHCP IP churn (zero manual IP entry), working identically on Wi-Fi and
 * cellular data.
 *
 * Fixes applied vs. the reference implementation (subbugs):
 *  1. Exponential backoff 1s -> 2s -> 5s -> 10s (spec), not a flat 5s.
 *  2. ConnectivityManager.NetworkCallback: any newly-available network rebuilds
 *     the socket instantly, satisfying AC-01 (Wi-Fi <-> 4G switch reconnects
 *     within 5 seconds) instead of waiting minutes for a dead TCP timeout.
 *  3. Auth handshake is VERIFIED — the server's reply is checked; an invalid or
 *     missing token terminates the session immediately with no retry loop
 *     (AC-04) instead of silently proceeding unauthenticated.
 *  4. stop() cancels every pending reconnect + network callback — no zombie
 *     reconnects after shutdown.
 *  5. Full JSON-RPC 2.0 router (method/params) AND flat action protocol, with
 *     per-request error replies instead of swallowed exceptions.
 *  6. Handshake carries BuildConfig.VERSION_NAME and the real device model
 *     (not a hardcoded string); every command logs with request ids.
 *  7. 30s protocol-level Ping/Pong keeps NAT pinholes open through carrier
 *     firewalls (OkHttp pingInterval) plus an application-level ping handler.
 */
class WebSocketBridge(
    private val appContext: Context,
    private val onLog: (String) -> Unit = {}
) {

    enum class State { DISCONNECTED, CONNECTING, CONNECTED, AUTHENTICATED, AUTH_FAILED, RECONNECTING }

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)          // WS streams stay open indefinitely
        .pingInterval(30, TimeUnit.SECONDS)             // NAT keepalive heartbeat (PRD)
        .connectTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val handler = Handler(Looper.getMainLooper())

    private var webSocket: WebSocket? = null

    /** Spec backoff ladder: 1s, 2s, 5s, 10s (then holds at 10s). */
    private val backoffLadder = longArrayOf(1000L, 2000L, 5000L, 10_000L)
    private var backoffIndex = 0

    @Volatile private var stopped = true
    @Volatile private var state = State.DISCONNECTED
    @Volatile private var authFailureReason: String? = null
    @Volatile private var connectedAtMs = 0L
    @Volatile private var lastCommandAtMs = 0L
    private val commandCount = AtomicLong(0)

    private var reconnectRunnable: Runnable? = null
    private var authTimeoutRunnable: Runnable? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    var onStateChange: ((State) -> Unit)? = null

    // ------------------------------------------------------------------ //
    // Lifecycle
    // ------------------------------------------------------------------ //

    fun start() {
        if (!stopped) return
        stopped = false
        backoffIndex = 0
        authFailureReason = null
        setState(State.CONNECTING)
        registerNetworkCallback()
        log("Bridge starting — dialing relay…")
        connect()
    }

    fun stop() {
        stopped = true
        cancelReconnect()
        cancelAuthTimeout()
        unregisterNetworkCallback()
        try {
            webSocket?.close(1000, "Bridge stopped")
        } catch (_: Throwable) {
        }
        webSocket = null
        connectedAtMs = 0L
        setState(State.DISCONNECTED)
        log("Bridge stopped — no further reconnects will fire")
    }

    /** Immediate re-dial (after config change or network switch). */
    fun reconnectNow() {
        if (stopped) return
        cancelReconnect()
        cancelAuthTimeout()
        connect()
    }

    val currentState: State get() = state
    val isConfigured: Boolean get() = CryptoPrefs.isConfigured(appContext)
    val failureReason: String? get() = authFailureReason
    val uptimeMs: Long
        get() = if (state == State.AUTHENTICATED && connectedAtMs > 0) System.currentTimeMillis() - connectedAtMs else 0L
    val commandsExecuted: Long get() = commandCount.get()
    val lastCommandAgeMs: Long
        get() = if (lastCommandAtMs > 0) SystemClock.elapsedRealtime() - lastCommandAtMs else -1L

    // ------------------------------------------------------------------ //
    // Connection
    // ------------------------------------------------------------------ //

    private fun connect() {
        if (stopped) return
        val url = CryptoPrefs.relayUrl(appContext)
        val token = CryptoPrefs.relayToken(appContext)
        if (url.isBlank() || token.isBlank()) {
            setState(State.DISCONNECTED)
            log("Relay URL/token not configured — open the dashboard and save them first")
            return
        }

        setState(if (backoffIndex == 0) State.CONNECTING else State.RECONNECTING)
        try {
            webSocket?.close(1000, "superseded by new dial")
        } catch (_: Throwable) {
        }
        webSocket = null

        val request = Request.Builder().url(url).build()
        log("Dialing $url …")
        webSocket = client.newWebSocket(request, listener)
    }

    private val listener = object : WebSocketListener() {

        override fun onOpen(ws: WebSocket, response: Response) {
            if (stopped) {
                try { ws.close(1000, "stopped") } catch (_: Throwable) {}
                return
            }
            setState(State.CONNECTED)
            connectedAtMs = 0L
            log("Connected to relay — sending auth handshake")

            val auth = JSONObject()
                .put("type", "auth")
                .put("token", CryptoPrefs.relayToken(appContext))
                .put("device", deviceId())
                .put("version", BuildConfig.VERSION_NAME)
            ws.send(auth.toString())

            // AC-04 guard: if the relay never answers the handshake, the
            // session is dead — tear it down and re-dial on the backoff ladder.
            cancelAuthTimeout()
            authTimeoutRunnable = Runnable {
                if (state == State.CONNECTED) {
                    log("Auth handshake not acknowledged within 10s — terminating session")
                    try { ws.close(4001, "auth timeout") } catch (_: Throwable) {}
                    scheduleReconnect("auth timeout")
                }
            }.also { handler.postDelayed(it, 10_000L) }
        }

        override fun onMessage(ws: WebSocket, text: String) {
            if (stopped) return
            handleIncoming(text, ws)
        }

        override fun onClosed(ws: WebSocket, code: Int, reason: String) {
            if (stopped) return
            log("WebSocket closed (code=$code${if (reason.isNotBlank()) ", $reason" else ""})")
            scheduleReconnect("closed")
        }

        override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
            if (stopped) return
            log("Connection error: ${t.javaClass.simpleName}: ${t.message ?: "n/a"}")
            scheduleReconnect("failure")
        }
    }

    // ------------------------------------------------------------------ //
    // Reconnect engine (fixed)
    // ------------------------------------------------------------------ //

    private fun scheduleReconnect(why: String) {
        if (stopped) return                      // FIX: no zombie reconnects after stop()
        if (state == State.AUTH_FAILED) return   // FIX: AC-04 — auth failure terminates session
        val delay = backoffLadder[backoffIndex.coerceAtMost(backoffLadder.size - 1)]
        backoffIndex++
        setState(State.RECONNECTING)
        log("Reconnecting in ${delay / 1000}s ($why, attempt $backoffIndex)…")
        cancelReconnect()
        reconnectRunnable = Runnable { connect() }.also { handler.postDelayed(it, delay) }
    }

    private fun cancelReconnect() {
        reconnectRunnable?.let { handler.removeCallbacks(it) }
        reconnectRunnable = null
    }

    private fun cancelAuthTimeout() {
        authTimeoutRunnable?.let { handler.removeCallbacks(it) }
        authTimeoutRunnable = null
    }

    /**
     * AC-01: any freshly-available network (Wi-Fi <-> 4G switch) rebuilds the
     * socket immediately instead of waiting for a dead TCP connection to time
     * out — reconnect lands within 5 seconds, hands-off.
     */
    @SuppressLint("MissingPermission")
    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        try {
            val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (stopped) return
                    handler.post {
                        if (stopped) return@post
                        log("Network available (${DeviceState.networkType(appContext)}) — rebuilding relay socket")
                        backoffIndex = 0
                        reconnectNow()
                    }
                }

                override fun onLost(network: Network) {
                    if (stopped) return
                    log("Network lost — relay will re-dial when connectivity returns")
                }
            }
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        } catch (t: Throwable) {
            log("NetworkCallback registration failed: ${t.message}")
        }
    }

    private fun unregisterNetworkCallback() {
        networkCallback?.let {
            try {
                appContext.getSystemService(ConnectivityManager::class.java)
                    ?.unregisterNetworkCallback(it)
            } catch (_: Throwable) {
            }
        }
        networkCallback = null
    }

    private fun deviceId(): String =
        (Build.MANUFACTURER + "_" + Build.MODEL)
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')

    private fun setState(next: State) {
        state = next
        if (next == State.AUTHENTICATED) backoffIndex = 0
        onStateChange?.invoke(next)
    }

    private fun log(msg: String) {
        AppLogEngine.info("WS", msg)
        onLog(msg)
    }

    // ------------------------------------------------------------------ //
    // Command router — JSON-RPC 2.0 AND flat action protocol
    // ------------------------------------------------------------------ //

    private fun handleIncoming(text: String, ws: WebSocket) {
        val json = try {
            JSONObject(text)
        } catch (e: JSONException) {
            AppLogEngine.warn("WS", "Malformed message dropped: ${text.take(120)}")
            ws.send(JSONObject().put("type", "error").put("error", "malformed JSON").toString())
            return
        }

        // ---- Authentication handshake result ----
        val type = json.optString("type", "")
        if (type == "auth_ok" || (type == "auth" && json.optBoolean("ok", false))) {
            cancelAuthTimeout()
            connectedAtMs = System.currentTimeMillis()
            backoffIndex = 0
            setState(State.AUTHENTICATED)
            log("Authenticated with relay — bidirectional command channel live")
            return
        }
        if (type == "auth_error" || type == "error" ||
            (type == "auth" && json.has("ok") && !json.optBoolean("ok", true))
        ) {
            // AC-04: invalid/missing token -> immediate termination, no retry storm.
            authFailureReason = json.optString("error", json.optString("message", "authentication rejected"))
            setState(State.AUTH_FAILED)
            AppLogEngine.error("WS", "Relay rejected credentials: $authFailureReason — session terminated")
            try { ws.close(4003, "auth rejected") } catch (_: Throwable) {}
            return
        }

        // ---- Application-level heartbeat ----
        if (type == "ping" || (json.has("action") && json.optString("action") == "ping")) {
            ws.send(JSONObject().put("type", "pong").put("device", deviceId()).toString())
            return
        }

        val msgId = json.opt("id")?.toString() ?: ""

        // ---- Format A: JSON-RPC 2.0 ----
        val method = json.optString("method", "")
        if (method.isNotEmpty()) {
            val params = json.optJSONObject("params") ?: JSONObject()
            val reply = routeJsonRpc(msgId, method, params)
            ws.send(reply.toString())
            return
        }

        // ---- Format B: flat action ----
        val action = json.optString("action", "")
        if (action.isNotEmpty()) {
            val reply = routeFlat(msgId, action, json)
            ws.send(reply.toString())
            return
        }

        ws.send(JSONObject().put("id", msgId).put("type", "error")
            .put("error", "unrecognized message — need method (JSON-RPC) or action (flat)").toString())
    }

    /** {"id":"1","method":"tools/call","params":{"name":"tap","arguments":{...}}} */
    private fun routeJsonRpc(id: String, method: String, params: JSONObject): JSONObject {
        return try {
            when (method) {
                "initialize" -> JSONObject()
                    .put("id", id)
                    .put("result", JSONObject()
                        .put("protocolVersion", "2024-11-05")
                        .put("capabilities", JSONObject().put("tools", JSONObject()))
                        .put("serverInfo", JSONObject()
                            .put("name", "omnicompanion")
                            .put("version", BuildConfig.VERSION_NAME)
                            .put("transport", "outbound-websocket")))

                "ping" -> JSONObject().put("id", id).put("result", JSONObject())

                "tools/list" -> JSONObject().put("id", id).put("result", JSONObject().put("tools", toolsCatalog()))

                "tools/call" -> {
                    val name = params.optString("name", "")
                    val args = params.optJSONObject("arguments") ?: JSONObject()
                    executeCommand(id, name, args, jsonRpc = true)
                }

                else -> rpcError(id, -32601, "Method not found: $method")
            }
        } catch (t: Throwable) {
            AppLogEngine.error("WS", "Router error on $method: ${t.javaClass.simpleName}: ${t.message}")
            rpcError(id, -32603, "Internal error: ${t.message}")
        }
    }

    /** {"id":"1","action":"tap","x":500,"y":1000} */
    private fun routeFlat(id: String, action: String, json: JSONObject): JSONObject {
        return try {
            executeCommand(id, action, json, jsonRpc = false)
        } catch (t: Throwable) {
            AppLogEngine.error("WS", "Router error on $action: ${t.javaClass.simpleName}: ${t.message}")
            JSONObject().put("id", id).put("success", false)
                .put("error", "internal error: ${t.message}")
        }
    }

    /** Single execution path shared by both protocols. */
    private fun executeCommand(id: String, name: String, args: JSONObject, jsonRpc: Boolean): JSONObject {
        val started = SystemClock.elapsedRealtime()
        commandCount.incrementAndGet()
        lastCommandAtMs = started

        fun wrap(payload: JSONObject, isError: Boolean): JSONObject {
            val elapsed = SystemClock.elapsedRealtime() - started
            payload.put("elapsed_ms", elapsed)
            return if (jsonRpc) {
                val envelope = JSONObject().put("id", id)
                if (isError) envelope.put("error", JSONObject()
                    .put("code", -32000)
                    .put("message", payload.optString("error", "command failed")))
                else envelope.put("result", payload)
                envelope
            } else {
                payload.put("id", id)
                payload.put("success", !isError)
                payload
            }
        }

        fun fail(message: String): JSONObject =
            wrap(JSONObject().put("error", message), isError = true)

        val payload: JSONObject = when (name) {

            "tap" -> {
                val x = args.optDouble("x", Double.NaN).toFloat()
                val y = args.optDouble("y", Double.NaN).toFloat()
                if (x.isNaN() || y.isNaN()) return fail("tap requires numeric x and y")
                val a11y = AutomationAccessibilityService.instance
                    ?: return fail("Accessibility service not connected — enable it in the dashboard")
                JSONObject().put("ok", a11y.tap(x, y)).put("x", x.toDouble()).put("y", y.toDouble())
            }

            "swipe" -> {
                val x1 = args.optDouble("x1", Double.NaN).toFloat()
                val y1 = args.optDouble("y1", Double.NaN).toFloat()
                val x2 = args.optDouble("x2", Double.NaN).toFloat()
                val y2 = args.optDouble("y2", Double.NaN).toFloat()
                if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN())
                    return fail("swipe requires numeric x1, y1, x2, y2")
                val duration = args.optDouble("duration", 300.0).toLong().coerceIn(50L, 60_000L)
                val a11y = AutomationAccessibilityService.instance
                    ?: return fail("Accessibility service not connected — enable it in the dashboard")
                JSONObject().put("ok", a11y.swipe(x1, y1, x2, y2, duration))
                    .put("duration_ms", duration)
            }

            "long_press" -> {
                val x = args.optDouble("x", Double.NaN).toFloat()
                val y = args.optDouble("y", Double.NaN).toFloat()
                if (x.isNaN() || y.isNaN()) return fail("long_press requires numeric x and y")
                val duration = args.optDouble("duration", 800.0).toLong().coerceIn(200L, 60_000L)
                val a11y = AutomationAccessibilityService.instance
                    ?: return fail("Accessibility service not connected — enable it in the dashboard")
                JSONObject().put("ok", a11y.longPress(x, y, duration)).put("duration_ms", duration)
            }

            "scroll" -> {
                val direction = args.optString("direction", "down")
                val a11y = AutomationAccessibilityService.instance
                    ?: return fail("Accessibility service not connected — enable it in the dashboard")
                JSONObject().put("ok", a11y.scroll(direction)).put("direction", direction)
            }

            "key" -> {
                val key = args.optString("key", "home")
                if (key.lowercase() == "lock") {
                    val ok = CompanionDeviceAdminReceiver.lockNow(appContext) ||
                            shizukuKeyeventLock()
                    return if (ok) wrap(JSONObject().put("ok", true).put("key", "lock"), false)
                    else fail("lock failed — enable Device Admin or Shizuku")
                }
                val a11y = AutomationAccessibilityService.instance
                    ?: return fail("Accessibility service not connected — enable it in the dashboard")
                JSONObject().put("ok", a11y.pressKey(key)).put("key", key)
            }

            "open_app" -> {
                val pkg = args.optString("package", args.optString("pkg", ""))
                if (pkg.isBlank()) return fail("open_app requires 'package'")
                try {
                    val intent = appContext.packageManager.getLaunchIntentForPackage(pkg)
                        ?: return fail("No launchable activity for $pkg")
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(intent)
                    JSONObject().put("ok", true).put("launched", pkg)
                } catch (t: Throwable) {
                    return fail("launch failed: ${t.message}")
                }
            }

            "nodes" -> {
                val dump = AutomationAccessibilityService.instance?.dumpRoot()
                    ?: return fail("Accessibility service not connected — enable it in the dashboard")
                JSONObject(dump.toString())
            }

            "apps" -> {
                val pm = appContext.packageManager
                val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                val apps = JSONArray()
                pm.queryIntentActivities(launcher, 0)
                    .sortedBy { it.loadLabel(pm).toString().lowercase() }
                    .forEach { ri ->
                        apps.put(JSONObject()
                            .put("package", ri.activityInfo.packageName)
                            .put("label", ri.loadLabel(pm).toString()))
                    }
                JSONObject().put("ok", true).put("count", apps.length()).put("apps", apps)
            }

            "screenshot" -> {
                val format = args.optString("format", "png").lowercase()
                val maxDim = args.optDouble("max_dimension", 1152.0).toInt()
                val shot = ScreenshotManager.captureBlocking(format, maxDim)
                    ?: return fail(
                        "silent screenshot unavailable — enable the Accessibility service " +
                                "(primary) or start Shizuku (fallback)"
                    )
                if (jsonRpc) {
                    // MCP image content block
                    JSONObject()
                        .put("content", JSONArray().put(JSONObject()
                            .put("type", "image")
                            .put("data", android.util.Base64.encodeToString(
                                shot.bytes, android.util.Base64.NO_WRAP))
                            .put("mimeType", shot.mime)))
                        .put("isError", false)
                        .put("width", shot.width)
                        .put("height", shot.height)
                        .put("bytes", shot.bytes.size)
                } else {
                    JSONObject()
                        .put("ok", true)
                        .put("image_base64", android.util.Base64.encodeToString(
                            shot.bytes, android.util.Base64.NO_WRAP))
                        .put("mime_type", shot.mime)
                        .put("width", shot.width)
                        .put("height", shot.height)
                        .put("bytes", shot.bytes.size)
                }
            }

            "status" -> DeviceState.telemetryJson(appContext)

            "notifications" -> {
                val items = NotificationStreamService.snapshot()
                val arr = JSONArray()
                items.forEach {
                    arr.put(JSONObject()
                        .put("package", it.packageName)
                        .put("title", it.title)
                        .put("text", it.text)
                        .put("big_text", it.bigText)
                        .put("post_time", it.postTime))
                }
                JSONObject().put("ok", true).put("count", arr.length()).put("notifications", arr)
            }

            "location" -> {
                val loc = bestLastKnown()
                    ?: return fail("no location available — grant location permission / enable providers")
                JSONObject()
                    .put("ok", true)
                    .put("latitude", loc.latitude)
                    .put("longitude", loc.longitude)
                    .put("accuracy_m", if (loc.hasAccuracy()) loc.accuracy.toDouble() else JSONObject.NULL)
                    .put("provider", loc.provider ?: "")
                    .put("fix_age_ms", System.currentTimeMillis() - loc.time)
            }

            "shizuku_exec" -> {
                val command = args.optString("command", "")
                if (command.isBlank()) return fail("shizuku_exec requires 'command'")
                if (!ShizukuBridge.permissionGranted())
                    return fail("Shizuku not ready — install & start Shizuku, grant permission")
                AppLogEngine.info("SHIZUKU", "exec: $command")
                try {
                    val r = ShizukuBridge.exec(command)
                    JSONObject().put("ok", true)
                        .put("exit_code", r.exitCode)
                        .put("stdout", r.stdout)
                        .put("stderr", r.stderr)
                } catch (t: Throwable) {
                    return fail("shizuku exec failed: ${t.message}")
                }
            }

            "logcat" -> {
                if (!ShizukuBridge.permissionGranted())
                    return fail("logcat requires Shizuku running + permission granted")
                val tail = args.optDouble("tail", 200.0).toInt().coerceIn(10, 2000)
                try {
                    val r = ShizukuBridge.exec("logcat -d -t $tail")
                    JSONObject().put("ok", true).put("tail", tail).put("output", r.stdout)
                } catch (t: Throwable) {
                    return fail("logcat failed: ${t.message}")
                }
            }

            "logs" -> {
                val events = AppLogEngine.snapshot()
                val arr = JSONArray()
                events.forEach { e ->
                    arr.put(JSONObject()
                        .put("time_ms", e.timeMs)
                        .put("severity", e.severity.name)
                        .put("tag", e.tag)
                        .put("message", e.message))
                }
                JSONObject().put("ok", true).put("count", arr.length()).put("logs", arr)
            }

            "crash" -> {
                val last = AppLogEngine.lastCrash()
                    ?: return wrap(JSONObject().put("ok", true).put("crash", JSONObject.NULL), false)
                JSONObject().put("ok", true).put("crash", last)
            }

            else -> return fail("unknown command: $name — see tools/list")
        }

        val isError = payload.has("ok") && !payload.optBoolean("ok", true)
        AppLogEngine.info(
            "WS",
            "cmd '$name' id=$id -> ${if (isError) "ERROR" else "ok"} (${SystemClock.elapsedRealtime() - started}ms)"
        )
        return wrap(payload, isError)
    }

    private fun rpcError(id: String, code: Int, message: String): JSONObject =
        JSONObject().put("id", id).put("error", JSONObject().put("code", code).put("message", message))

    private fun shizukuKeyeventLock(): Boolean = try {
        ShizukuBridge.permissionGranted() &&
                ShizukuBridge.exec("input keyevent 26").exitCode == 0
    } catch (_: Throwable) {
        false
    }

    @SuppressLint("MissingPermission")
    private fun bestLastKnown(): Location? {
        val lm = appContext.getSystemService(LocationManager::class.java) ?: return null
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
    // Tool catalog (tools/list over the WebSocket)
    // ------------------------------------------------------------------ //

    private fun toolsCatalog(): JSONArray {
        val numericParams = setOf("x", "y", "x1", "y1", "x2", "y2", "duration")
        fun tool(name: String, description: String, vararg params: Pair<String, Boolean>): JSONObject {
            val props = JSONObject()
            params.forEach { (p, _) ->
                props.put(p, JSONObject().put("type", if (p in numericParams) "number" else "string"))
            }
            val t = JSONObject()
                .put("name", name)
                .put("description", description)
                .put("inputSchema", JSONObject().put("type", "object").put("properties", props))
            if (params.any { it.second }) {
                val req = JSONArray()
                params.filter { it.second }.forEach { req.put(it.first) }
                t.put("required", req)
            }
            return t
        }

        return JSONArray()
            .put(tool("status", "Live telemetry: battery level & temperature, RAM, storage, network type (Wi-Fi/4G/5G), capability flags."))
            .put(tool("tap", "Tap the screen at pixel coordinates.", "x" to true, "y" to true))
            .put(tool("swipe", "Swipe/drag from (x1,y1) to (x2,y2) over duration ms.", "x1" to true, "y1" to true, "x2" to true, "y2" to true, "duration" to false))
            .put(tool("long_press", "Press and hold at (x,y) for duration ms (default 800).", "x" to true, "y" to true, "duration" to false))
            .put(tool("scroll", "Scroll the active view up or down.", "direction" to false))
            .put(tool("key", "Global key: home, back, recents, notifications, quick_settings, power_dialog, lock.", "key" to true))
            .put(tool("open_app", "Launch an installed app by package name.", "package" to true))
            .put(tool("nodes", "Dump the active window accessibility UI tree (text, ids, bounds, clickability)."))
            .put(tool("apps", "List installed launchable apps (label + package)."))
            .put(tool("screenshot", "100% silent screen capture — zero dialogs. Returns base64 image (png or webp).", "format" to false, "max_dimension" to false))
            .put(tool("notifications", "Recent device notifications (requires notification listener access)."))
            .put(tool("location", "Last-known device location (lat/lng/accuracy)."))
            .put(tool("shizuku_exec", "Run a privileged shell command via Shizuku.", "command" to true))
            .put(tool("logcat", "Privileged system logcat tail via Shizuku (default 200 lines).", "tail" to false))
            .put(tool("logs", "OmniCompanion's own buffered log events (500-event ring)."))
            .put(tool("crash", "Raw stacktrace of the app's last crash, if any."))
    }

    companion object {
        /** Current live bridge instance — owned by CompanionForegroundService. */
        @Volatile
        var instance: WebSocketBridge? = null
            public set
    }
}
