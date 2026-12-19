package com.personal.omnicompanion.network

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.personal.omnicompanion.BuildConfig
import com.personal.omnicompanion.ai.LocalEdgeLlmBridge
import com.personal.omnicompanion.ai.TorchController
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.CryptoPrefs
import com.personal.omnicompanion.core.DeviceState
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.receiver.CompanionDeviceAdminReceiver
import com.personal.omnicompanion.service.AutomationAccessibilityService
import com.personal.omnicompanion.service.NotificationStreamService
import com.personal.omnicompanion.server.ScreenshotManager
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Triple-Engine Universal Transport (v4.0 "Universal Hybrid & Local AI Edition").
 *
 * The phone NEVER requires manual URL re-entry: a prioritised failover stack
 * keeps the command channel alive while cloud tunnels cycle their addresses.
 *
 *   Tier 1 — Dynamic Discovery: an HTTP(S) endpoint (Gist / Worker / KV /
 *            Firebase) is polled for { relay_url, auth_token, updated_at }.
 *            Re-evaluated on boot, network switch and socket drop — the
 *            freshly published tunnel URL is dialled with ZERO user action
 *            (AC-01: adaptation within 10 seconds).
 *   Tier 2 — Static Ngrok / Cloudflare dedicated tunnel hostname.
 *   Tier 3 — Tailscale / WireGuard mesh IP or LAN fallback (ws://100.x / ws://192.168.x).
 *
 * Fixes vs. the v4.0 reference implementation (9 subbugs):
 *  1. No auth-reply verification — sessions could proceed silently
 *     unauthenticated. The handshake reply is now verified (auth_ok /
 *     auth_error) with a 10 s timeout, and a rejected token TERMINATES the
 *     session instead of free-wheeling (carried over from v3.1 AC-04).
 *  2. Tiers never cascaded — onFailure logged "Shifting to next tier…" but
 *     scheduleRetry() restarted from Tier 1, so a stale discovery payload
 *     starved Tiers 2/3 forever. Failed tiers now advance to the next tier
 *     within the SAME cycle; only a fully exhausted cycle backs off.
 *  3. stop() left handler callbacks alive — zombie reconnects after
 *     shutdown. Everything is now cancelled (retry runnables, auth timeout,
 *     network callback) and a generation counter ignores in-flight dials.
 *  4. Hardcoded device id "vivo_v2158" — replaced by Build.MANUFACTURER/
 *     Build.MODEL (the phone self-describes on any OEM).
 *  5. Discovery payload freshness ignored — updated_at older than 7 days
 *     now logs a staleness warning (operator hint, not a hard block).
 *  6. Thread-unsafe state — state/tier fields are @Volatile; OkHttp reader
 *     threads and the UI read consistent values.
 *  7. Concurrent dial interleaving on flapping networks — every dial and
 *     cycle carries a generation; stale socket events are dropped.
 *  8. readTimeout(10s) on the shared client KILLS WebSocket streams (OkHttp
 *     applies read timeout to idle WS connections) — the WS client now uses
 *     readTimeout(0) with a 20 s protocol-level pingInterval (spec: ping/
 *     pong every 20 s) so NAT pinholes stay open and the stream never
 *     times out. Discovery fetches use a separate short-timeout client.
 *  9. No transport status reporting — activeTier/tierLabel/snapshot are
 *     exposed for the dashboard, the FGS notification and /api/transport.
 */
class TransportFailoverManager(
    private val appContext: Context,
    private val onLog: (String) -> Unit = {}
) {

    enum class State { DISCONNECTED, CONNECTING, CONNECTED, AUTHENTICATED, AUTH_FAILED, RECONNECTING }

    enum class Tier { NONE, DISCOVERY, STATIC, MESH }

    // WS streams stay open indefinitely; 20s ping/pong per spec (Pillar 1.4).
    private val wsClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // Short-lived HTTP probes (discovery fetch + tier test button).
    private val httpProbe = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val handler = Handler(Looper.getMainLooper())

    private var webSocket: WebSocket? = null

    /** Spec backoff ladder: 1s, 2s, 5s, 10s (then holds at 10s). */
    private val backoffLadder = longArrayOf(1000L, 2000L, 5000L, 10_000L)
    private var backoffIndex = 0

    @Volatile private var stopped = true
    @Volatile private var state = State.DISCONNECTED
    @Volatile private var activeTier = Tier.NONE
    @Volatile private var connectedUrl = ""
    @Volatile private var authFailureReason: String? = null
    @Volatile private var connectedAtMs = 0L
    @Volatile private var lastCommandAtMs = 0L
    @Volatile private var lastDiscoveryRelay = ""
    @Volatile private var lastDiscoveryPollMs = 0L
    private val commandCount = AtomicLong(0)

    /** Generation guard: every cycle/dial bumps it; stale events are dropped. */
    private val dialGeneration = AtomicLong(0)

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
        log("Transport engine starting — evaluating 3-tier failover stack…")
        evaluateCycle()
    }

    fun stop() {
        stopped = true
        dialGeneration.incrementAndGet()          // invalidate all in-flight dials
        cancelReconnect()
        cancelAuthTimeout()
        unregisterNetworkCallback()
        try {
            webSocket?.close(1000, "Service stopped")
        } catch (_: Throwable) {
        }
        webSocket = null
        connectedAtMs = 0L
        activeTier = Tier.NONE
        connectedUrl = ""
        setState(State.DISCONNECTED)
        log("Transport engine stopped — no further reconnects will fire")
    }

    /** Immediate re-evaluation (config change, manual reconnect, network switch). */
    fun reconnectNow() {
        if (stopped) return
        cancelReconnect()
        cancelAuthTimeout()
        authFailureReason = null
        dialGeneration.incrementAndGet()
        evaluateCycle()
    }

    val currentState: State get() = state
    val currentTier: Tier get() = activeTier
    val currentConnectedUrl: String get() = connectedUrl
    val tierLabel: String
        get() = when (activeTier) {
            Tier.DISCOVERY -> "Tier 1 · Dynamic Discovery"
            Tier.STATIC -> "Tier 2 · Static Host"
            Tier.MESH -> "Tier 3 · Mesh / LAN"
            Tier.NONE -> "No active tier"
        }
    val failureReason: String? get() = authFailureReason
    val uptimeMs: Long
        get() = if (state == State.AUTHENTICATED && connectedAtMs > 0) System.currentTimeMillis() - connectedAtMs else 0L
    val commandsExecuted: Long get() = commandCount.get()
    val lastCommandAgeMs: Long
        get() = if (lastCommandAtMs > 0) SystemClock.elapsedRealtime() - lastCommandAtMs else -1L
    val isAnyTierConfigured: Boolean get() = CryptoPrefs.isAnyTierConfigured(appContext)

    // ------------------------------------------------------------------ //
    // 3-Tier evaluation engine (cascade within a cycle, backoff across cycles)
    // ------------------------------------------------------------------ //

    private fun evaluateCycle() {
        if (stopped) return
        dialGeneration.incrementAndGet()
        setState(if (backoffIndex == 0) State.CONNECTING else State.RECONNECTING)
        attemptTier(Tier.DISCOVERY)
    }

    private fun attemptTier(tier: Tier) {
        if (stopped) return
        when (tier) {

            Tier.DISCOVERY -> {
                val endpoint = CryptoPrefs.discoveryUrl(appContext)
                if (endpoint.isBlank()) {
                    log("Tier 1 not configured — skipping to Tier 2")
                    attemptTier(Tier.STATIC)
                    return
                }
                log("Tier 1: polling discovery endpoint: $endpoint")
                fetchDiscovery(endpoint) { relay, token, updatedAt ->
                    if (stopped) return@fetchDiscovery
                    if (relay.isNullOrBlank()) {
                        log("Tier 1: no relay_url in payload — cascading to Tier 2")
                        attemptTier(Tier.STATIC)
                    } else {
                        freshnessWarning(updatedAt)
                        lastDiscoveryRelay = relay
                        lastDiscoveryPollMs = System.currentTimeMillis()
                        log("Tier 1: discovery resolved relay -> $relay")
                        dial(
                            CryptoPrefs.normalizeUrl(relay),
                            token?.takeIf { it.isNotBlank() } ?: CryptoPrefs.relayToken(appContext),
                            Tier.DISCOVERY
                        )
                    }
                }
            }

            Tier.STATIC -> {
                val url = CryptoPrefs.staticDomainUrl(appContext).ifBlank { CryptoPrefs.relayUrl(appContext) }
                if (url.isBlank()) {
                    log("Tier 2 not configured — skipping to Tier 3")
                    attemptTier(Tier.MESH)
                    return
                }
                log("Tier 2: dialing static hostname: $url")
                dial(url, CryptoPrefs.relayToken(appContext), Tier.STATIC)
            }

            Tier.MESH -> {
                val url = CryptoPrefs.meshLanUrl(appContext)
                if (url.isBlank()) {
                    log("Tier 3 not configured")
                    cycleExhausted("all tiers unconfigured")
                    return
                }
                log("Tier 3: dialing mesh/LAN fallback: $url")
                dial(url, CryptoPrefs.relayToken(appContext), Tier.MESH)
            }

            Tier.NONE -> Unit
        }
    }

    /** A tier's dial failed — advance to the NEXT tier immediately (fix #2). */
    private fun advanceFrom(tier: Tier, why: String) {
        if (stopped) return
        if (state == State.AUTH_FAILED) return
        log("[${tier.name}] unavailable ($why) — failing over to the next tier")
        when (tier) {
            Tier.DISCOVERY -> attemptTier(Tier.STATIC)
            Tier.STATIC -> attemptTier(Tier.MESH)
            Tier.MESH -> cycleExhausted(why)
            Tier.NONE -> cycleExhausted(why)
        }
    }

    private fun cycleExhausted(why: String) {
        if (stopped) return
        if (state == State.AUTH_FAILED) return
        scheduleRetry(why)
    }

    private fun scheduleRetry(why: String) {
        if (stopped) return
        if (state == State.AUTH_FAILED) return   // auth failure terminates the session
        val delay = backoffLadder[backoffIndex.coerceAtMost(backoffLadder.size - 1)]
        backoffIndex++
        setState(State.RECONNECTING)
        log("Cycle exhausted ($why) — full 3-tier re-evaluation in ${delay / 1000}s (attempt $backoffIndex)")
        cancelReconnect()
        reconnectRunnable = Runnable { evaluateCycle() }.also { handler.postDelayed(it, delay) }
    }

    private fun cancelReconnect() {
        reconnectRunnable?.let { handler.removeCallbacks(it) }
        reconnectRunnable = null
    }

    private fun cancelAuthTimeout() {
        authTimeoutRunnable?.let { handler.removeCallbacks(it) }
        authTimeoutRunnable = null
    }

    // ------------------------------------------------------------------ //
    // Discovery fetch (Tier 1)
    // ------------------------------------------------------------------ //

    private fun fetchDiscovery(
        endpoint: String,
        callback: (relayUrl: String?, token: String?, updatedAt: Long) -> Unit
    ) {
        val request = Request.Builder().url(endpoint).build()
        httpProbe.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (stopped) return
                log("Tier 1: discovery fetch failed: ${e.message}")
                callback(null, null, 0L)
            }

            override fun onResponse(call: Call, response: Response) {
                if (stopped) return
                response.use {
                    if (!response.isSuccessful) {
                        log("Tier 1: discovery endpoint HTTP ${response.code}")
                        callback(null, null, 0L)
                        return
                    }
                    try {
                        val body = response.body?.string() ?: ""
                        val json = JSONObject(body)
                        callback(
                            json.optString("relay_url", "").takeIf { it.isNotBlank() },
                            json.optString("auth_token", "").takeIf { it.isNotBlank() },
                            json.optLong("updated_at", 0L)
                        )
                    } catch (e: Exception) {
                        log("Tier 1: discovery payload unparseable: ${e.message}")
                        callback(null, null, 0L)
                    }
                }
            }
        })
    }

    private fun freshnessWarning(updatedAt: Long) {
        if (updatedAt <= 0L) return
        val ageDays = (System.currentTimeMillis() - updatedAt) / 86_400_000L
        if (ageDays > 7) {
            AppLogEngine.warn("TRANSPORT", "Discovery payload is $ageDays days old — check the publisher")
        }
    }

    /** UI "Test fetch" button: probes an arbitrary discovery endpoint. */
    fun testDiscovery(endpoint: String, callback: (result: JSONObject) -> Unit) {
        val normalized = CryptoPrefs.normalizeDiscoveryUrl(endpoint)
        if (normalized.isBlank()) {
            callback(JSONObject().put("ok", false).put("error", "empty URL"))
            return
        }
        val request = Request.Builder().url(normalized).build()
        httpProbe.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(JSONObject().put("ok", false).put("error", "${e.javaClass.simpleName}: ${e.message}"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) {
                        callback(JSONObject().put("ok", false).put("http", response.code))
                        return
                    }
                    try {
                        val json = JSONObject(response.body?.string() ?: "")
                        val relay = json.optString("relay_url", "")
                        val token = json.optString("auth_token", "")
                        val updatedAt = json.optLong("updated_at", 0L)
                        freshnessWarning(updatedAt)
                        callback(
                            JSONObject()
                                .put("ok", true)
                                .put("relay_url", relay)
                                .put("auth_token",
                                    if (token.isBlank()) "" else "${token.take(3)}••••${token.takeLast(2)}")
                                .put("updated_at", updatedAt)
                                .put("age_days", if (updatedAt > 0)
                                    (System.currentTimeMillis() - updatedAt) / 86_400_000L else -1)
                        )
                    } catch (e: Exception) {
                        callback(JSONObject().put("ok", false).put("error", "unparseable JSON: ${e.message}"))
                    }
                }
            }
        })
    }

    // ------------------------------------------------------------------ //
    // WebSocket dial + verified auth handshake
    // ------------------------------------------------------------------ //

    private fun dial(url: String, token: String, tier: Tier) {
        if (stopped) return
        if (url.isBlank() || token.isBlank()) {
            log("Tier ${tier.name}: url/token blank — advancing")
            advanceFrom(tier, "missing url or token")
            return
        }
        val gen = dialGeneration.incrementAndGet()
        activeTier = tier
        connectedUrl = url

        try {
            webSocket?.close(1000, "superseded by ${tier.name} dial")
        } catch (_: Throwable) {
        }
        webSocket = null

        val request = try {
            Request.Builder().url(url).build()
        } catch (t: Throwable) {
            log("Tier ${tier.name}: invalid URL \"$url\" (${t.message}) — advancing")
            advanceFrom(tier, "invalid url")
            return
        }

        log("[${tier.name}] dialing $url …")
        webSocket = wsClient.newWebSocket(request, object : WebSocketListener() {

            override fun onOpen(ws: WebSocket, response: Response) {
                if (stopped || gen != dialGeneration.get()) {
                    try { ws.close(1000, "stale dial") } catch (_: Throwable) {}
                    return
                }
                setState(State.CONNECTED)
                connectedAtMs = 0L
                log("[${tier.name}] connected — sending auth handshake")

                val auth = JSONObject()
                    .put("type", "auth")
                    .put("token", token)
                    .put("device", deviceId())
                    .put("tier", tier.name.lowercase(Locale.US))
                    .put("version", BuildConfig.VERSION_NAME)
                ws.send(auth.toString())

                // Handshake must be acknowledged within 10 s or the session is dead.
                cancelAuthTimeout()
                authTimeoutRunnable = Runnable {
                    if (state == State.CONNECTED && gen == dialGeneration.get()) {
                        log("[${tier.name}] auth handshake not acknowledged in 10s — advancing tier")
                        try { ws.close(4001, "auth timeout") } catch (_: Throwable) {}
                        advanceFrom(tier, "auth timeout")
                    }
                }.also { handler.postDelayed(it, 10_000L) }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (stopped || gen != dialGeneration.get()) return
                handleIncoming(text, ws, tier)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (stopped || gen != dialGeneration.get()) return
                log("[${tier.name}] closed (code=$code${if (reason.isNotBlank()) ", $reason" else ""})")
                advanceFrom(tier, "closed $code")
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (stopped || gen != dialGeneration.get()) return
                log("[${tier.name}] failed: ${t.javaClass.simpleName}: ${t.message ?: "n/a"}")
                advanceFrom(tier, t.javaClass.simpleName)
            }
        })
    }

    // ------------------------------------------------------------------ //
    // Network change -> instant full re-evaluation (AC-01, 10 s adaptation)
    // ------------------------------------------------------------------ //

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
                        log("Network available (${DeviceState.networkType(appContext)}) — re-evaluating transport tiers")
                        backoffIndex = 0
                        reconnectNow()
                    }
                }

                override fun onLost(network: Network) {
                    if (stopped) return
                    log("Network lost — tiers re-evaluate when connectivity returns")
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
        AppLogEngine.info("TRANSPORT", msg)
        onLog(msg)
    }

    // ------------------------------------------------------------------ //
    // Transport status snapshot (dashboard / FGS notification / HTTP API)
    // ------------------------------------------------------------------ //

    fun stateSnapshot(): JSONObject {
        val tiers = JSONObject()
            .put("tier1_discovery", JSONObject()
                .put("configured", CryptoPrefs.discoveryUrl(appContext).isNotBlank())
                .put("endpoint", CryptoPrefs.discoveryUrl(appContext))
                .put("last_relay", lastDiscoveryRelay)
                .put("last_poll_age_ms", if (lastDiscoveryPollMs > 0)
                    System.currentTimeMillis() - lastDiscoveryPollMs else -1))
            .put("tier2_static", JSONObject()
                .put("configured", CryptoPrefs.staticDomainUrl(appContext).isNotBlank())
                .put("url", CryptoPrefs.staticDomainUrl(appContext).ifBlank { CryptoPrefs.relayUrl(appContext) }))
            .put("tier3_mesh", JSONObject()
                .put("configured", CryptoPrefs.meshLanUrl(appContext).isNotBlank())
                .put("url", CryptoPrefs.meshLanUrl(appContext)))
        return JSONObject()
            .put("ok", true)
            .put("state", state.name)
            .put("active_tier", activeTier.name)
            .put("tier_label", tierLabel)
            .put("connected_url", connectedUrl)
            .put("uptime_ms", uptimeMs)
            .put("commands", commandCount.get())
            .put("failure", authFailureReason ?: JSONObject.NULL)
            .put("tiers", tiers)
    }

    // ------------------------------------------------------------------ //
    // Command router — JSON-RPC 2.0 AND flat action protocol
    // (v3.1 proven machinery + v4.0 hardware / local-AI tools)
    // ------------------------------------------------------------------ //

    private fun handleIncoming(text: String, ws: WebSocket, tier: Tier) {
        val json = try {
            JSONObject(text)
        } catch (e: JSONException) {
            AppLogEngine.warn("TRANSPORT", "Malformed message dropped: ${text.take(120)}")
            ws.send(JSONObject().put("type", "error").put("error", "malformed JSON").toString())
            return
        }

        // ---- Authentication handshake result (verified, fix #1) ----
        val type = json.optString("type", "")
        if (type == "auth_ok" || (type == "auth" && json.optBoolean("ok", false))) {
            cancelAuthTimeout()
            connectedAtMs = System.currentTimeMillis()
            backoffIndex = 0
            setState(State.AUTHENTICATED)
            log("[${tier.name}] authenticated — bidirectional command channel live")
            return
        }
        if (type == "auth_error" || type == "error" ||
            (type == "auth" && json.has("ok") && !json.optBoolean("ok", true))
        ) {
            authFailureReason = json.optString("error", json.optString("message", "authentication rejected"))
            setState(State.AUTH_FAILED)
            AppLogEngine.error("TRANSPORT", "Relay rejected credentials: $authFailureReason — session terminated")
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
            ws.send(routeJsonRpc(msgId, method, params).toString())
            return
        }

        // ---- Format B: flat action ----
        val action = json.optString("action", "")
        if (action.isNotEmpty()) {
            ws.send(routeFlat(msgId, action, json).toString())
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
                            .put("transport", "triple-tier-failover-websocket")))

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
            AppLogEngine.error("TRANSPORT", "Router error on $method: ${t.javaClass.simpleName}: ${t.message}")
            rpcError(id, -32603, "Internal error: ${t.message}")
        }
    }

    /** {"id":"1","action":"tap","x":500,"y":1000} */
    private fun routeFlat(id: String, action: String, json: JSONObject): JSONObject {
        return try {
            executeCommand(id, action, json, jsonRpc = false)
        } catch (t: Throwable) {
            AppLogEngine.error("TRANSPORT", "Router error on $action: ${t.javaClass.simpleName}: ${t.message}")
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

            // ---------------- v4.0 hardware & local-AI tools ---------------- //

            "torch" -> {
                val enabled = if (args.has("enabled")) args.optBoolean("enabled", true) else null
                val err = TorchController.set(enabled)
                if (err == null) JSONObject().put("ok", true).put("torch_on", TorchController.torchOn)
                else return fail(err)
            }

            "volume" -> {
                val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val level: Int = when {
                    args.has("level") -> args.optDouble("level", cur.toDouble()).toInt().coerceIn(0, max)
                    else -> when (args.optString("action", "toggle").lowercase()) {
                        "up", "raise", "increase" -> (cur + 1).coerceAtMost(max)
                        "down", "lower", "decrease" -> (cur - 1).coerceAtLeast(0)
                        "mute", "silent" -> 0
                        "max", "full" -> max
                        else -> cur
                    }
                }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
                JSONObject().put("ok", true).put("level", level).put("max", max)
            }

            "speak" -> {
                val text = args.optString("text", args.optString("phrase", ""))
                if (text.isBlank()) return fail("speak requires 'text'")
                LocalEdgeLlmBridge.speak(text)
                JSONObject().put("ok", true).put("spoken_chars", text.length)
            }

            "local_ai" -> {
                val prompt = args.optString("prompt", args.optString("text", ""))
                if (prompt.isBlank()) return fail("local_ai requires 'prompt'")
                JSONObject().put("ok", true).put("reply", LocalEdgeLlmBridge.processQuerySync(prompt))
            }

            "ai_status" -> try {
                JSONObject().put("ok", true).put("engine", LocalEdgeLlmBridge.stateSnapshot())
            } catch (t: Throwable) {
                return fail("ai probe failed: ${t.message}")
            }

            "boot_local_ai" -> {
                val result = LocalEdgeLlmBridge.bootDaemon()
                JSONObject().put("ok", !result.contains("failed") && !result.contains("required")).put("result", result)
            }

            else -> return fail("unknown command: $name — see tools/list")
        }

        val isError = payload.has("ok") && !payload.optBoolean("ok", true)
        AppLogEngine.info(
            "TRANSPORT",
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
        val numericParams = setOf("x", "y", "x1", "y1", "x2", "y2", "duration", "level")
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
            .put(tool("torch", "Hardware flashlight toggle via CameraManager — instant, no camera UI (AC-02). Omit 'enabled' to invert.", "enabled" to false))
            .put(tool("volume", "Media volume control: action up/down/mute/max or absolute level.", "action" to false, "level" to false))
            .put(tool("speak", "On-device TTS speech synthesis.", "text" to true))
            .put(tool("local_ai", "Route a natural-language prompt through the on-device 14MB edge LLM — works fully offline (AC-03).", "prompt" to true))
            .put(tool("ai_status", "Local edge LLM engine state: RUNNING / STOPPED / BRIDGED + endpoint + torch state."))
            .put(tool("boot_local_ai", "Spawn the Termux background model daemon via Shizuku (Mode C)."))
    }

    companion object {
        /** Current live engine instance — owned by CompanionForegroundService. */
        @Volatile
        var instance: TransportFailoverManager? = null
            public set
    }
}
