package com.personal.omnicompanion.ai

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.DeviceState
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.server.ScreenshotManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

/**
 * Local Edge LLM Bridge (v4.0 Pillar 2) — the on-device ~14MB intelligence.
 *
 * Bridges natural-language prompts to DIRECT Android actions, optionally
 * routing free-form reasoning through a compact model that lives on the
 * device (Termux / Needle / TinyEngine / GGUF).
 *
 * Fixes vs. the reference implementation (7 subbugs):
 *  1. "light" substring matching false-positived on "slightly", "highlight",
 *     "delight" — intent matching now uses word boundaries (\b).
 *  2. Hardcoded single endpoint — Mode A now probes ALL spec endpoints:
 *     :8080/v1, :5000/mcp and :5000/api/chat.
 *  3. Mode B (native .so / model-weights presence detection) was missing.
 *  4. Mode C (Shizuku daemon auto-spawn `nohup python app.py &`) was missing.
 *  5. Intent set covered torch only — now battery/status, app launch,
 *     screenshot, volume and TTS (PRD: CAMERA_TORCH, UI_TOUCH, APP_LAUNCH,
 *     SYSTEM_SETTING).
 *  6. torchMode camera selection skipped the FLASH_INFO_AVAILABLE check
 *     (delegated to TorchController).
 *  7. Completion callbacks fired on OkHttp worker threads — now always
 *     delivered on the main thread.
 */
object LocalEdgeLlmBridge {

    enum class EngineState { RUNNING, STOPPED, BRIDGED }

    private val main = Handler(Looper.getMainLooper())

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(3000, TimeUnit.MILLISECONDS)
        .build()

    private val chatClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)   // local inference can take a while
        .build()

    /** Mode A candidate endpoints, probed in order (spec + reference). */
    private val modeAEndpoints = listOf(
        "http://127.0.0.1:8080/complete",
        "http://127.0.0.1:8080/v1/chat/completions",
        "http://127.0.0.1:5000/mcp",
        "http://127.0.0.1:5000/api/chat"
    )

    const val NEEDLE_HOME = "/data/data/com.termux/files/home/Needle"
    const val NEEDLE_LIB = "$NEEDLE_HOME/libneedle_android.so"
    const val NEEDLE_APP = "$NEEDLE_HOME/app.py"
    const val NEEDLE_CACTUS = "$NEEDLE_HOME/cactus"
    const val NEEDLE_CACTUS_MODEL = "$NEEDLE_HOME/needle3.cact"

    @Volatile
    private var activeEndpoint: String? = null

    /** Non-blocking cached status for UI polling / /api/status. */
    @Volatile
    var cachedState: EngineState = EngineState.STOPPED
        private set

    @Volatile
    var cachedEndpoint: String? = null
        private set

    @Volatile
    var lastReply: String? = null
        private set

    /** Updates the cached status. Blocking — call off the main thread. */
    fun probeAndUpdate(): EngineState {
        val state = probe()
        cachedState = state
        cachedEndpoint = activeEndpoint
        return state
    }

    @Volatile
    private var tts: TextToSpeech? = null

    private var appContext: Context? = null

    private val needle3Extracting = AtomicBoolean(false)

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        if (needle3Extracting.compareAndSet(false, true)) {
            Thread {
                try { ensureNeedle3Extracted() } catch (_: Throwable) {}
                needle3Extracting.set(false)
            }.start()
        }
    }

    // ------------------------------------------------------------------ //
    // Engine status (Mode A / B / C evaluation)
    // ------------------------------------------------------------------ //

    /**
     * Probes the local model state. Blocking — call off the main thread.
     *  - RUNNING : a Mode A HTTP endpoint answers (fully usable).
     *  - BRIDGED : model files exist (Mode B) but no endpoint answers yet —
     *              spawnable via Mode C bootDaemon().
     *  - STOPPED : nothing local found.
     */
    fun probe(): EngineState {
        // Mode A — live HTTP daemon?
        for (endpoint in modeAEndpoints) {
            if (httpReachable(endpoint)) {
                activeEndpoint = endpoint
                AppLogEngine.info("EDGEAI", "Local model endpoint live: $endpoint")
                return EngineState.RUNNING
            }
        }
        activeEndpoint = null
        // Mode B — inbuilt Needle3 assets / native engine present?
        if (needle3Verified()) {
            AppLogEngine.info("EDGEAI", "Needle3 inbuilt engine detected (assets) — daemon not running")
            return EngineState.BRIDGED
        }
        if (nativeEnginePresent()) {
            AppLogEngine.info("EDGEAI", "Needle native engine detected (Mode B) — daemon not running")
            return EngineState.BRIDGED
        }
        return EngineState.STOPPED
    }

    private fun httpReachable(endpoint: String): Boolean = try {
        val request = Request.Builder()
            .url(endpoint)
            .head()
            .build()
        probeClient.newCall(request).execute().use { true }
    } catch (_: Throwable) {
        false
    }

    /**
     * Mode B: checks for the Termux-hosted native engine or model weights.
     * Direct file access to Termux private storage requires Shizuku; without
     * it we fall back to the app's own internal-files copy.
     */
    fun nativeEnginePresent(): Boolean {
        // Needle3 inbuilt assets count here via the filesDir/models/needle3 fallback below.
        if (ShizukuBridge.permissionGranted()) {
            try {
                val r = ShizukuBridge.exec("test -f '$NEEDLE_LIB' && echo yes || echo no")
                if (r.stdout.trim() == "yes") return true
            } catch (_: Throwable) {
            }
        }
        val ctx = appContext ?: return false
        if (File(ctx.filesDir, "models/needle3").exists()) return true
        val localModel = File(ctx.filesDir, "models/needle")
        return localModel.exists()
    }

    // ------------------------------------------------------------------
    // Needle3 inbuilt assets (v6.5.2): assets/needle3 -> filesDir/models/needle3
    // ------------------------------------------------------------------

    private fun needle3Dir(): File? = appContext?.let { File(it.filesDir, "models/needle3") }

    private fun needle3Manifest(): JSONObject? {
        val ctx = appContext ?: return null
        return try {
            val text = ctx.assets.open("needle3/manifest.json").bufferedReader().readText()
            JSONObject(text)
        } catch (_: Throwable) { null }
    }

    fun needle3Present(): Boolean {
        val dir = needle3Dir() ?: return false
        return File(dir, "needle3.cact").exists()
    }

    fun needle3Verified(): Boolean {
        val dir = needle3Dir() ?: return false
        val manifest = needle3Manifest() ?: return false
        val files = manifest.optJSONArray("files") ?: return false
        for (i in 0 until files.length()) {
            val e = files.optJSONObject(i) ?: continue
            val f = File(dir, e.optString("name"))
            if (!f.exists() || f.length() != e.optLong("size_bytes", -1L)) return false
            val expectHash = e.optString("sha256", "")
            if (expectHash.isNotEmpty() && !sha256Hex(f).equals(expectHash, ignoreCase = true)) return false
        }
        return needle3Present()
    }

    fun needle3InfoJson(): JSONObject {
        val dir = needle3Dir()
        val manifest = needle3Manifest()
        val arr = org.json.JSONArray()
        var total = 0L
        val files = manifest?.optJSONArray("files")
        if (files != null) {
            for (i in 0 until files.length()) {
                val e = files.optJSONObject(i) ?: continue
                val name = e.optString("name")
                val f = dir?.let { File(it, name) }
                val size = f?.takeIf { it.exists() }?.length() ?: 0L
                total += e.optLong("size_bytes", 0L)
                arr.put(JSONObject()
                    .put("name", name)
                    .put("size_bytes", e.optLong("size_bytes", 0L))
                    .put("sha256_expected", e.optString("sha256", ""))
                    .put("present", f?.exists() == true)
                    .put("actual_bytes", size))
            }
        }
        val source = when {
            needle3Verified() -> "inbuilt"
            nativeEnginePresent() -> "legacy"
            else -> "none"
        }
        return JSONObject()
            .put("version", manifest?.optString("version", "needle3") ?: "needle3")
            .put("engine_version", manifest?.optString("engine_version", "3.1.0") ?: "3.1.0")
            .put("model", manifest?.optString("model", "Cactus-Compute/needle3") ?: "Cactus-Compute/needle3")
            .put("present", needle3Present())
            .put("verified", needle3Verified())
            .put("source", source)
            .put("dir", dir?.absolutePath ?: JSONObject.NULL)
            .put("total_bytes", total)
            .put("files", arr)
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Idempotent first-run extraction. Blocking — call off main thread. */
    @Synchronized fun ensureNeedle3Extracted(): JSONObject {
        val ctx = appContext ?: return JSONObject().put("error", "no context")
        val manifest = needle3Manifest() ?: return JSONObject().put("error", "manifest missing")
        val version = manifest.optString("version", "needle3")
        val dir = File(ctx.filesDir, "models/needle3")
        dir.mkdirs()
        val marker = File(dir, ".extracted-$version")
        val files = manifest.optJSONArray("files") ?: org.json.JSONArray()
        var copied = 0
        var bytes = 0L
        val copiedNames = org.json.JSONArray()
        for (i in 0 until files.length()) {
            val e = files.optJSONObject(i) ?: continue
            val name = e.optString("name")
            if (name.isBlank() || name.contains("..")) continue
            val dest = File(dir, name)
            val wantSize = e.optLong("size_bytes", -1L)
            if (dest.exists() && dest.length() == wantSize && marker.exists()) continue
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, dest.name + ".tmp")
            ctx.assets.open("needle3/$name").use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            if (tmp.length() != wantSize) {
                tmp.delete()
                return JSONObject().put("error", "failed: size mismatch for $name").put("verified", false)
            }
            val hash = sha256Hex(tmp)
            val expect = e.optString("sha256", "")
            if (expect.isNotEmpty() && !hash.equals(expect, ignoreCase = true)) {
                tmp.delete()
                return JSONObject().put("error", "failed: sha256 mismatch for $name").put("verified", false)
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true); tmp.delete()
            }
            copied++; bytes += dest.length(); copiedNames.put(name)
        }
        if (!marker.exists()) marker.createNewFile()
        return JSONObject()
            .put("extracted_now", copied > 0)
            .put("already_present", copied == 0)
            .put("copied", copiedNames)
            .put("bytes", bytes)
            .put("verified", needle3Verified())
            .put("dir", dir.absolutePath)
    }

    /**
     * Mode C: boots the Termux background model daemon through Shizuku.
     * `nohup python app.py &` — returns a human-readable status line.
     */
    fun bootDaemon(): String {
        if (needle3Verified()) {
            val r = ensureNeedle3Extracted()
            return "Needle3 inbuilt assets ready (verified=${r.optBoolean("verified")}) — engine ${cachedState.name}"
        }
        if (!ShizukuBridge.permissionGranted()) {
            return "Shizuku is required to spawn the Termux daemon — start Shizuku and grant permission"
        }
        return try {
            val cactus = ShizukuBridge.exec("test -x '$NEEDLE_CACTUS' && echo yes || echo no")
            if (cactus.stdout.trim() == "yes") {
                ShizukuBridge.exec("nohup '$NEEDLE_CACTUS' --model '$NEEDLE_CACTUS_MODEL' --serve --port 8080 > '$NEEDLE_HOME/cactus.log' 2>&1 &")
                Thread.sleep(1200)
                val cactusState = probe()
                return "Cactus daemon launch signal sent (${cactus.exitCode}) — engine now $cactusState"
            }
            val r = ShizukuBridge.exec("test -f '$NEEDLE_APP' || echo missing")
            if (r.stdout.trim() == "missing") {
                return "app.py not found at $NEEDLE_APP — is the 14MB model installed in Termux?"
            }
            ShizukuBridge.exec("nohup python '$NEEDLE_APP' > /dev/null 2>&1 &")
            Thread.sleep(1200)
            val state = probe()
            "Daemon launch signal sent (${r.exitCode}) — engine now $state"
        } catch (t: Throwable) {
            "bootDaemon failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    // ------------------------------------------------------------------ //
    // Autonomous intent pipeline
    // ------------------------------------------------------------------ //

    /**
     * Processes a natural-language prompt:
     *  1. Word-boundary micro-rule intent classifier executes hardware /
     *     system actions DIRECTLY (offline, < 1 ms, AC-03).
     *  2. Otherwise the prompt is bridged to the local 14MB model (Mode A);
     *     if that is offline, a helpful fallback answer is returned.
     * The callback is always invoked on the main thread.
     */
    fun processQuery(prompt: String, callback: (String) -> Unit) {
        val ctx = appContext
        AppLogEngine.info("EDGEAI", "Dispatching to local edge intelligence: \"$prompt\"")

        val intent = classify(prompt)
        if (intent != null) {
            AppLogEngine.info("EDGEAI", "Intent matched locally: ${intent.first}")
            lastReply = intent.second
            main.post { callback(intent.second) }
            return
        }

        // Route through the local model daemon.
        val endpoint = activeEndpoint ?: modeAEndpoints.firstOrNull { httpReachable(it) }
        if (endpoint == null) {
            main.post {
                callback(
                    "Local 14MB model offline and prompt matched no built-in intent. " +
                            "Start the Termux daemon (Boot Local Model) or phrase a direct " +
                            "action: \"turn on torch\", \"battery status\", \"open telegram\", " +
                            "\"take screenshot\", \"volume up\"."
                )
            }
            return
        }
        activeEndpoint = endpoint

        val payload = if (endpoint.endsWith("/complete")) {
            JSONObject().put("input", prompt)
        } else {
            JSONObject()
                .put("prompt", prompt)
                .put("messages", org.json.JSONArray().put(
                    JSONObject().put("role", "user").put("content", prompt)))
                .put("max_tokens", 64)
        }
        val request = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        chatClient.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                AppLogEngine.warn("EDGEAI", "Local model call failed: ${e.message}")
                main.post { callback("Local model at $endpoint failed: ${e.message}") }
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use {
                    val body = try {
                        response.body?.string() ?: "{}"
                    } catch (_: Throwable) {
                        "{}"
                    }
                    val text = extractReply(body, endpoint)
                    AppLogEngine.info("EDGEAI", "Local model replied (${text.length} chars)")
                    main.post { callback(text) }
                }
            }
        })
    }

    /** Pulls the assistant text out of OpenAI-style / flat JSON replies. */
    private fun extractReply(body: String, endpoint: String): String = try {
        val json = JSONObject(body)
        when {
            json.has("choices") -> json.getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").optString("content", body)
            // Cactus /complete success schema unverified on device — raw body fallback below.
            json.has("output") -> json.optString("output", body)
            json.has("response") -> json.optString("response", body)
            json.has("reply") -> json.optString("reply", body)
            json.has("result") -> json.optString("result", body)
            json.has("text") -> json.optString("text", body)
            json.has("completion") -> json.optString("completion", body)
            else -> body.take(800)
        }
    } catch (_: Throwable) {
        body.take(800)
    }

    /**
     * Micro-rule intent classifier. Word-boundary matching so that
     * "slightly" never toggles the torch (reference subbug #1).
     * Returns (intentName, reply) or null when nothing matches.
     */
    fun classify(prompt: String): Pair<String, String>? {
        val lower = prompt.lowercase(Locale.US).trim()
        if (lower.isEmpty()) return null
        val words = Regex("[a-z0-9]+").findAll(lower).map { it.value }.toSet()

        // ---- Torch / flashlight (CAMERA_TORCH) ----
        if (words.intersect(setOf("torch", "flashlight")).isNotEmpty() ||
            Regex("\\blight\\b|\\blamp\\b|\\bflash\\b").containsMatchIn(lower)
        ) {
            val off = words.intersect(setOf("off", "disable", "kill", "stop", "close")).isNotEmpty()
            val err = TorchController.set(!off)
            return "torch" to if (err == null)
                "Torch ${if (off) "turned OFF" else "turned ON"} — executed locally by the edge engine (AC-03)."
            else "Torch intent received but hardware refused: $err"
        }

        // ---- Battery / device status ----
        if (words.intersect(setOf("battery", "status", "temperature", "ram", "state")).isNotEmpty()) {
            val ctx = appContext ?: return "status" to "engine not initialised"
            val tel = DeviceState.telemetryJson(ctx)
            val bat = tel.optJSONObject("battery")
            val net = tel.optJSONObject("network")
            return "status" to "Local device status: battery ${bat?.optInt("level", -1)}%" +
                    (if (bat?.optBoolean("charging") == true) " (charging)" else "") +
                    ", temp ${bat?.opt("temperature_c") ?: "n/a"}°C" +
                    ", RAM avail ${tel.optJSONObject("memory")?.optInt("avail_mb", -1)}MB" +
                    ", network ${net?.optString("type", "n/a")}."
        }

        // ---- App launch (APP_LAUNCH) ----
        if (words.intersect(setOf("open", "launch", "start", "run")).isNotEmpty()) {
            val pkg = resolvePackage(lower)
            if (pkg != null) {
                val ctx = appContext ?: return "app_launch" to "engine not initialised"
                return try {
                    val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
                        ?: return "app_launch" to "No launchable activity for $pkg"
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                    "app_launch" to "Launched $pkg via local intent classifier."
                } catch (t: Throwable) {
                    "app_launch" to "Launch of $pkg failed: ${t.message}"
                }
            }
        }

        // ---- Screenshot (UI capture) ----
        if (words.intersect(setOf("screenshot", "capture", "snap")).isNotEmpty()) {
            val shot = ScreenshotManager.captureBlocking("png", 1152)
            return "screenshot" to if (shot != null)
                "Silent screenshot captured locally: ${shot.width}x${shot.height}, ${shot.bytes.size} bytes."
            else "Screenshot unavailable — enable the Accessibility service (or Shizuku fallback)."
        }

        // ---- Volume (SYSTEM_SETTING) ----
        if (words.contains("volume") || words.contains("sound")) {
            val ctx = appContext ?: return "volume" to "engine not initialised"
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val newVol = when {
                words.intersect(setOf("up", "raise", "increase", "louder")).isNotEmpty() ->
                    (cur + 1).coerceAtMost(max)
                words.intersect(setOf("down", "lower", "decrease", "quieter")).isNotEmpty() ->
                    (cur - 1).coerceAtLeast(0)
                words.intersect(setOf("mute", "silence", "silent")).isNotEmpty() -> 0
                words.intersect(setOf("max", "full", "loudest")).isNotEmpty() -> max
                else -> cur
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
            return "volume" to "Volume set to $newVol/$max (was $cur) — executed locally."
        }

        // ---- TTS ----
        if (words.intersect(setOf("say", "speak", "announce")).isNotEmpty()) {
            val phrase = lower.substringAfter("say", "").substringAfter("speak", "")
                .substringAfter("announce", "").trim(' ', '"', '\'')
            if (phrase.isNotBlank()) {
                speak(phrase)
                return "tts" to "Speaking: \"$phrase\""
            }
        }

        return null
    }

    /** Maps friendly app names to package ids, with fuzzy label lookup. */
    private fun resolvePackage(lower: String): String? {
        val known = mapOf(
            "telegram" to "org.telegram.messenger",
            "whatsapp" to "com.whatsapp",
            "youtube" to "com.google.android.youtube",
            "chrome" to "com.android.chrome",
            "camera" to "com.android.camera",
            "settings" to "com.android.settings",
            "calculator" to "com.android.calculator2",
            "gallery" to "com.android.gallery3d",
            "phone" to "com.android.dialer",
            "messages" to "com.google.android.apps.messaging"
        )
        known.entries.firstOrNull { lower.contains(it.key) }?.let { return it.value }

        // Fuzzy: match against installed launchable labels ("open ny times").
        val ctx = appContext ?: return null
        return try {
            val pm = ctx.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcher, 0).firstOrNull { ri ->
                ri.loadLabel(pm).toString().lowercase(Locale.US).let { label ->
                    label.split(' ').any { it.length > 2 && lower.contains(it) }
                }
            }?.activityInfo?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    /** On-device TTS speech synthesis (Pillar 3). */
    fun speak(text: String) {
        val ctx = appContext ?: return
        if (tts == null) {
            tts = TextToSpeech(ctx) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.US
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "omni_${System.nanoTime()}")
                } else {
                    AppLogEngine.warn("EDGEAI", "TTS engine init failed ($status)")
                }
            }
        } else {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "omni_${System.nanoTime()}")
        }
    }

    /**
     * Synchronous variant for the WS command router (runs on OkHttp reader
     * threads): classify locally first, then bridge to the local model with
     * a blocking HTTP call. Never call from the main thread.
     */
    fun processQuerySync(prompt: String): String {
        val intent = classify(prompt)
        if (intent != null) {
            lastReply = intent.second
            return intent.second
        }

        val endpoint = activeEndpoint ?: modeAEndpoints.firstOrNull { httpReachable(it) }
        if (endpoint == null) {
            return "Local model offline and no built-in intent matched. " +
                    "Try: \"turn on torch\", \"battery status\", \"open telegram\", " +
                    "\"take screenshot\", \"volume up\" — or boot the Termux daemon."
        }
        activeEndpoint = endpoint
        return try {
            val payload = if (endpoint.endsWith("/complete")) {
                JSONObject().put("input", prompt)
            } else {
                JSONObject()
                    .put("prompt", prompt)
                    .put("max_tokens", 64)
            }
            val request = Request.Builder()
                .url(endpoint)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            chatClient.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: "{}"
                extractReply(body, endpoint)
            }
        } catch (t: Throwable) {
            "Local model call failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    @Volatile private var needleJniLoaded: Boolean = false

    fun needleJniAvailable(): Boolean = CactusNative.available

    @Synchronized fun needleCompleteJni(prompt: String, maxNewTokens: Int = 64): String? {
        if (!needle3Verified()) return null
        if (!CactusNative.available) return null
        if (!needleJniLoaded) {
            val dir = needle3Dir() ?: return null
            val file = File(dir, "needle3.cact")
            if (CactusNative.loadFromFile(file) != 0) return null
            val initRc = CactusNative.initDefault()
            // cactus_init returns prefix token count (>0) on success - see docs.rs cactus_init.
            if (initRc < 0) {
                AppLogEngine.warn("EDGEAI", "Cactus JNI init failed rc=$initRc: ${CactusNative.nativeLastError()}")
                return null
            }
            needleJniLoaded = true
        }
        return CactusNative.completeText(prompt, maxNewTokens)
    }

    fun needleJniStatusJson(): JSONObject {
        val loaded = needleJniLoaded
        val jniOk = try { CactusNative.available } catch (_: Throwable) { false }
        val ver = try { if (jniOk) CactusNative.nativeVersion() else "" } catch (_: Throwable) { "" }
        return JSONObject()
            .put("jni_available", jniOk)
            .put("jni_loaded", loaded)
            .put("jni_model_count", ver)
            .put("jni_last_error", try { if (jniOk) CactusNative.nativeLastError() else "" } catch (_: Throwable) { "" })
    }

    /** Live state snapshot for the dashboard / HTTP API (refreshes cache). */
    fun stateSnapshot(): JSONObject {
        val info = needle3InfoJson()
        val state = try { probeAndUpdate() } catch (_: Throwable) { cachedState }
        return JSONObject()
            .put("state", state.name)
            .put("endpoint", activeEndpoint ?: JSONObject.NULL)
            .put("native_engine", nativeEnginePresent())
            .put("needle3_present", needle3Present())
            .put("needle3_verified", needle3Verified())
            .put("needle_source", info.optString("source", "none"))
            .put("needle3_version", info.optString("version", "needle3"))
            .put("needle3_dir", needle3Dir()?.absolutePath ?: JSONObject.NULL)
            .put("model_bytes", info.optLong("total_bytes", 0L))
            .put("needle_jni_available", needle3InfoJson().optBoolean("verified", false) && needleJniAvailable())
            .put("needle_jni_loaded", needleJniLoaded)
            .put("mode_a_endpoints", org.json.JSONArray(modeAEndpoints))
            .put("torch_on", TorchController.torchOn)
            .put("last_reply", lastReply ?: JSONObject.NULL)
    }
}
