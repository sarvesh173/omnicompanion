package com.personal.omnicompanion.server

import android.content.Context
import com.personal.omnicompanion.core.Constants
import org.json.JSONArray
import org.json.JSONObject

/**
 * OmniCompanion MCP endpoint — stateless JSON-RPC 2.0 handler for `POST /mcp`
 * (MCP spec 2025-06-18, Streamable-HTTP stateless profile).
 *
 * ## Server profile
 * - **Stateless**: no `Mcp-Session-Id` is issued or required, no server-initiated
 *   messages, no SSE stream. Every POST is answered independently.
 * - **One JSON-RPC 2.0 object per POST**; responses are always `application/json`
 *   (Content-Type and the `MCP-Protocol-Version` response header are set by the
 *   HTTP layer — [HttpServerEngine]). `GET /mcp` → 405 is likewise handled by the
 *   HTTP layer, not here.
 * - **Notifications** — any request object without an `id` member (including
 *   `notifications/initialized`) → HTTP 202 with an empty body, no processing.
 *
 * ## Method table
 * - `initialize` → result `{protocolVersion, capabilities{tools{listChanged:false}},
 *   serverInfo{name,title,version}, instructions}`. The server supports exactly
 *   `Constants.PROTOCOL_VERSION`; a client requesting an unsupported/absent
 *   `params.protocolVersion` receives the supported version back (spec version
 *   negotiation — echoing a supported version yields the same string).
 * - `ping` → result `{}`.
 * - `tools/list` → `{"tools":[McpToolRegistry.listTools()],"nextCursor":null}`.
 * - `tools/call` → `params{name,arguments}`; missing `name` → -32602, unknown name →
 *   -32602 `Unknown tool: <name>`, otherwise the registry's [McpToolRegistry.McToolResult]
 *   is surfaced as `{"content":[...],"isError":bool}`.
 * - Any other method carrying an `id` → -32601 `Method not found`. Capabilities
 *   advertise only `tools`, so `resources` and `prompts` are unsupported by
 *   design and fall through to -32601.
 *
 * ## Error transport choice (documented)
 * Parse failures are answered with **HTTP 200** and a regular JSON-RPC error body
 * `{"jsonrpc":"2.0","id":null,"error":{"code":-32700,...}}` — *not* HTTP 400 — so
 * every reply on this endpoint stays a parseable JSON-RPC envelope (MCP over HTTP
 * permits either shape; the 200-with-body form is chosen for uniformity). A
 * top-level non-object JSON document (array / scalar / batch) is treated as a parse
 * error because the endpoint accepts exactly one JSON-RPC object per POST. The
 * `jsonrpc` member itself is not strictly validated (lenient envelope check:
 * only `method` presence is enforced → -32600).
 *
 * ## Robustness & thread-safety
 * [handle] **never throws**: malformed input, registry failures and internal
 * exceptions all collapse into JSON-RPC error responses (uncaught → -32603
 * `Internal error`, message scrubbed per MCP_TOOLS.md §2.5). The object holds no
 * mutable state; every call is a pure function of `(context, body)` — safe for
 * concurrent invocation from HTTP worker threads.
 */
object McpServer {

    private const val JSONRPC_VERSION = "2.0"
    private const val HTTP_OK = 200
    private const val HTTP_ACCEPTED = 202

    // JSON-RPC 2.0 error codes.
    private const val PARSE_ERROR = -32700
    private const val INVALID_REQUEST = -32600
    private const val METHOD_NOT_FOUND = -32601
    private const val INVALID_PARAMS = -32602
    private const val INTERNAL_ERROR = -32603

    private const val SERVER_TITLE = "OmniCompanion MCP"
    private const val INSTRUCTIONS =
        "Android device automation bridge: torch, gestures, IME typing, notifications, " +
            "files, shell. Exposes the full Companion API as MCP tools."

    /**
     * Handle one MCP JSON-RPC 2.0 POST body (mounted by HttpServerEngine's
     * `post("/mcp")`).
     *
     * @param context application context (only `tools/call` needs it).
     * @param body raw request body text.
     * @return `(HTTP status, JSON body)`; an empty body with status 202 means
     * "notification accepted, no response" — every other status carries a full
     * JSON-RPC response/error object (always HTTP 200 here, see class KDoc).
     */
    fun handle(context: Context, body: String): Pair<Int, String> = respond(context, body)

    /**
     * Offline self-test covering the registry-free paths of the dispatch table.
     * Builds six sample requests — initialize, ping, parse error, method not
     * found, invalid request, unknown notification — runs them through the same
     * code path as [handle] with a null context (none of these cases touch the
     * Android context or `McpToolRegistry`) and reports the pass count.
     *
     * @return `"6/6 OK"`, or `"N/6 OK — failed: <labels>"` on failure.
     */
    fun selfTest(): String {
        val failures = mutableListOf<String>()
        fun expect(label: String, assertion: () -> Boolean) {
            val ok = try {
                assertion()
            } catch (_: Throwable) {
                false
            }
            if (!ok) failures += label
        }

        expect("initialize") {
            val (status, json) = respond(
                null,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"," +
                    "\"params\":{\"protocolVersion\":\"2025-06-18\"}}"
            )
            status == HTTP_OK && run {
                val result = JSONObject(json).getJSONObject("result")
                result.getString("protocolVersion") == Constants.PROTOCOL_VERSION &&
                    !result.getJSONObject("capabilities").getJSONObject("tools")
                        .getBoolean("listChanged") &&
                    result.getJSONObject("serverInfo").getString("name") == Constants.SERVER_NAME &&
                    result.getJSONObject("serverInfo").getString("version") == Constants.APP_VERSION
            }
        }

        expect("ping") {
            val (status, json) = respond(null, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}")
            status == HTTP_OK && JSONObject(json).getJSONObject("result").length() == 0
        }

        expect("parse-error") {
            val (status, json) = respond(null, "{\"jsonrpc\":\"2.0\" ")
            val o = JSONObject(json)
            status == HTTP_OK &&
                o.getJSONObject("error").getInt("code") == PARSE_ERROR &&
                o.isNull("id")
        }

        expect("method-not-found") {
            val (status, json) =
                respond(null, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/read\"}")
            val o = JSONObject(json)
            status == HTTP_OK &&
                o.getJSONObject("error").getInt("code") == METHOD_NOT_FOUND &&
                o.opt("id") == 3
        }

        expect("invalid-request") {
            val (status, json) = respond(null, "{\"jsonrpc\":\"2.0\",\"id\":7,\"params\":{}}")
            val o = JSONObject(json)
            status == HTTP_OK &&
                o.getJSONObject("error").getInt("code") == INVALID_REQUEST &&
                o.opt("id") == 7
        }

        expect("unknown-notification") {
            val (status, body) =
                respond(null, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/roots/list_changed\"}")
            status == HTTP_ACCEPTED && body.isEmpty()
        }

        return if (failures.isEmpty()) {
            "6/6 OK"
        } else {
            "${6 - failures.size}/6 OK — failed: ${failures.joinToString()}"
        }
    }

    // ------------------------------------------------------------------ //
    // Dispatch — takes a nullable context so the offline self-test needs no
    // Android wiring (only tools/call consumes the context).
    // ------------------------------------------------------------------ //

    private fun respond(context: Context?, body: String): Pair<Int, String> {
        val request = try {
            JSONObject(body)
        } catch (_: Throwable) {
            return HTTP_OK to errorResponse(null, PARSE_ERROR, "Parse error")
        }
        val hasId = request.has("id")
        val id = request.opt("id") // Int/Long/Double/String/Boolean/NULL — echoed verbatim
        return try {
            dispatch(context, request, hasId, id)
        } catch (_: IllegalArgumentException) {
            // Registry rejects unknown tools with IAE -> surface as -32602.
            HTTP_OK to errorResponse(id, INVALID_PARAMS, "Invalid params / unknown tool")
        } catch (_: Throwable) {
            // handle() must never throw; scrub internal detail (MCP_TOOLS.md §2.5).
            HTTP_OK to errorResponse(id, INTERNAL_ERROR, "Internal error")
        }
    }

    private fun dispatch(
        context: Context?,
        request: JSONObject,
        hasId: Boolean,
        id: Any?
    ): Pair<Int, String> {
        // Notification: ANY request without an "id" member (notifications/initialized
        // included) is accepted and dropped — 202, no response body.
        if (!hasId) return HTTP_ACCEPTED to ""

        if (!request.has("method")) {
            return HTTP_OK to errorResponse(id, INVALID_REQUEST, "Invalid Request")
        }
        return when (request.optString("method")) {
            "initialize" ->
                HTTP_OK to resultResponse(id, initializeResult(request.optJSONObject("params")))
            "ping" ->
                HTTP_OK to resultResponse(id, JSONObject())
            "tools/list" ->
                HTTP_OK to resultResponse(id, toolsListResult())
            "tools/call" ->
                callTool(context, id, request.optJSONObject("params"))
            else ->
                HTTP_OK to errorResponse(id, METHOD_NOT_FOUND, "Method not found")
        }
    }

    private fun initializeResult(params: JSONObject?): JSONObject {
        // MCP version negotiation: single supported version; echo the client's
        // version only when it is the supported one, else answer with ours.
        val requested = params?.optString("protocolVersion")
        val protocolVersion =
            if (requested == Constants.PROTOCOL_VERSION) requested else Constants.PROTOCOL_VERSION
        return JSONObject()
            .put("protocolVersion", protocolVersion)
            .put("capabilities", JSONObject()
                .put("tools", JSONObject()
                    .put("listChanged", false)))
            .put("serverInfo", JSONObject()
                .put("name", Constants.SERVER_NAME)
                .put("title", SERVER_TITLE)
                .put("version", Constants.APP_VERSION))
            .put("instructions", INSTRUCTIONS)
    }

    private fun toolsListResult(): JSONObject =
        // Single page (registry order is the MCP_TOOLS.md §3→§14 order);
        // nextCursor is an explicit JSON null.
        JSONObject()
            .put("tools", McpToolRegistry.listTools())
            .put("nextCursor", JSONObject.NULL)

    private fun callTool(context: Context?, id: Any?, params: JSONObject?): Pair<Int, String> {
        if (params == null || !params.has("name")) {
            return HTTP_OK to errorResponse(id, INVALID_PARAMS, "Missing tool name")
        }
        val name = params.optString("name")

        // Gate dispatch on the live catalog so unknown names get a JSON-RPC error
        // (not a tool-level isError envelope). Registry hiccups bubble up to the
        // catch-all (-32603) in respond().
        val catalog: JSONArray = McpToolRegistry.listTools()
        if (!isListed(catalog, name)) {
            return HTTP_OK to errorResponse(id, INVALID_PARAMS, "Unknown tool: $name")
        }

        val arguments = when {
            !params.has("arguments") || params.isNull("arguments") -> JSONObject()
            else -> params.optJSONObject("arguments")
                ?: return HTTP_OK to errorResponse(id, INVALID_PARAMS, "Invalid arguments")
        }

        // Only reachable with a null context from misuse of the internal path
        // (selfTest never dispatches tools/call); production always passes one.
        val ctx = context
            ?: return HTTP_OK to errorResponse(id, INTERNAL_ERROR, "Internal error")
        val result = McpToolRegistry.callTool(ctx, name, arguments)
        return HTTP_OK to resultResponse(
            id,
            JSONObject()
                .put("content", result.content)
                .put("isError", result.isError)
        )
    }

    private fun isListed(catalog: JSONArray, name: String): Boolean {
        for (i in 0 until catalog.length()) {
            if (catalog.optJSONObject(i)?.optString("name") == name) return true
        }
        return false
    }

    // ------------------------------------------------------------------ //
    // JSON-RPC 2.0 response builders (compact JSON; insertion order jsonrpc,
    // id, result|error). The id member is echoed preserving its original type.
    // ------------------------------------------------------------------ //

    private fun resultResponse(id: Any?, result: JSONObject): String =
        JSONObject()
            .put("jsonrpc", JSONRPC_VERSION)
            .put("id", id ?: JSONObject.NULL)
            .put("result", result)
            .toString()

    private fun errorResponse(id: Any?, code: Int, message: String): String =
        JSONObject()
            .put("jsonrpc", JSONRPC_VERSION)
            .put("id", id ?: JSONObject.NULL)
            .put("error", JSONObject()
                .put("code", code)
                .put("message", message))
            .toString()
}
