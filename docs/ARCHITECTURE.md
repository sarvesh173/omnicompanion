# OmniCompanion v6.0 — Architecture Contracts (BINDING)

> **Historical document** — this is the binding contract for the v6.0 build
> (versionCode 12 / versionName "6.0.0"). The current release is **v6.2.0**
> (versionCode 17, OmniMotion design language); see `../README.md` and
> `DESIGN_SYSTEM.md` v3. The file-map/signature contracts below still hold.

Audience: v6.0 implementation agents. Base: v4.0 tree at `/home/z/my-project/OmniCompanion`
(signatures verified). Stack (frozen): Kotlin 2.0.21, Compose BOM 2024.10.01/M3, AGP 8.7.3,
compileSdk 35 / minSdk 28 / targetSdk 35, package `com.personal.omnicompanion`; Kotlin paths
relative to `app/src/main/java/com/personal/omnicompanion/`. Version bump: `versionCode = 12`,
`versionName = "6.0.0"`. Server port: **8788** (was 5000).

## 1. File Map

**KEEP unchanged (verified v4.0 sources — do not edit):** `core/DeviceState.kt` (incl.
`RuntimePermissions`, `CapabilityState`), `core/CryptoPrefs.kt`, `core/VivoHelper.kt`,
`core/AppLogEngine.kt` (incl. trailing `object LogBus` facade), `core/ShizukuBridge.kt`,
`server/ScreenshotManager.kt`, `network/TransportFailoverManager.kt`, `ai/LocalEdgeLlmBridge.kt`,
`ai/TorchController.kt`, `receiver/BootReceiver.kt`, `receiver/CompanionDeviceAdminReceiver.kt`, `OmniApp.kt`.

**DELETE:** `core/LogBus.kt` (the live facade `object LogBus` already lives at the bottom of
`core/AppLogEngine.kt`; deleting also resolves the v4.0 duplicate-object clash — existing
`LogBus.log(...)` call-sites keep compiling) and `network/WebSocketBridge.kt` (dead code,
superseded by `TransportFailoverManager`).

**NEW:** `core/Constants.kt`, `core/Prefs.kt`, `core/PermissionRegistry.kt`,
`core/PermissionManager.kt`, `core/TermuxBridge.kt`, `admin/DeviceAdminManager.kt`,
`service/CompanionInputMethodService.kt`, `server/McpServer.kt`, `server/McpToolRegistry.kt`,
`ui/Common.kt`, `ui/DashboardTab.kt`, `ui/PermissionsTab.kt`, `ui/AdvancedTab.kt`, `ui/LogsTab.kt`.

**MODIFIED:**
- `ui/MainActivity.kt` — full rewrite: 4-tab `Scaffold` + `NavigationBar`
  (Dashboard/Permissions/Advanced/Logs); ON_RESUME state refresh; SuperGrant gate (§2.8).
  Old composables (`Dashboard`, `HeroConnectionCard`, `TripleTierConfigCard`, `LocalAiCard`,
  `PermissionCard`, `LogConsoleCard`, `ShizukuCard`, `VivoCard`, `QuickStartCard`, `StatusRow`,
  `OmniTheme`, `DashboardSnapshot`, old `DashboardActions`) are REPLACED — none survive.
- `server/HttpServerEngine.kt` — `PORT = Constants.SERVER_PORT` (8788); MCP internals
  (`handleRpc/mcpTools/mcpCallTool/mcpText/mcpScreenshot/mcpSuspend`, `MCP_PROTOCOL_VERSION`)
  move OUT into `McpServer.kt` + `McpToolRegistry.kt`; add `GET /api/mcp-info` + `POST
  /api/termux/run`; all other routes byte-identical (§3).
- `AndroidManifest.xml` — IME service + `res/xml/method.xml` + any permissions from PERMISSIONS_MATRIX.md not already declared (notification listener, device admin, a11y ARE).
- `app/build.gradle.kts` — only `versionCode 12`, `versionName "6.0.0"`.
- `service/AutomationAccessibilityService.kt` — ADD `inputText(...)` (§2.6); keep all else.
- `service/NotificationStreamService.kt` — ADD `dismissAll()` + `dismiss(key)` (§2.6).
- `service/CompanionForegroundService.kt` — no logic change; `HttpServerEngine.start(this)`
  already launches the server, log copy shows `:8788` via `PORT`.

## 2. Binding API signatures
### 2.1 `core/Constants.kt`
```kotlin
object Constants {
    const val APP_VERSION = "6.0.0"
    const val SERVER_PORT = 8788
    const val PACKAGE = "com.personal.omnicompanion"
    const val PROTOCOL_VERSION = "2025-06-18"      // MCP protocolVersion
    const val SERVER_NAME = "omnicompanion"
    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_RUN_COMMAND = "com.termux.RUN_COMMAND"
    const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    // Termux intent extras: com.termux.RUN_COMMAND_{PATH,ARGUMENTS,WORKDIR,BACKGROUND}
    const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    const val TERMUX_PREFIX_BIN = "/data/data/com.termux/files/usr/bin"
}
```
### 2.2 `core/Prefs.kt`
```kotlin
object Prefs {
    const val PREFS = "omni_prefs"
    private const val KEY_BATCH_PROMPTED = "batch_permissions_prompted"
    fun batchPermissionsPrompted(ctx: Context): Boolean
    fun setBatchPermissionsPrompted(ctx: Context)   // commits true synchronously
}
```
### 2.3 `core/PermissionRegistry.kt` — source of truth: PERMISSIONS_MATRIX.md
```kotlin
object PermissionRegistry {
    val runtimeBatch: List<String>        // dangerous runtime permissions — union of
                                          // RuntimePermissions.required()+background() per PERMISSIONS_MATRIX.md
    data class SpecialAccessItem(
        val id: String,                   // "battery"|"storage"|"overlay"|"settings"|...
        val label: String,
        val granted: Boolean,
        val action: Intent                // launchable settings intent for this item
    )
    fun specialAccessItems(ctx: Context): List<SpecialAccessItem>
}
```
### 2.4 `core/PermissionManager.kt`
```kotlin
object PermissionManager {
    object PermissionStateGate {          // process-wide one-shot guard
        @Volatile var hasRunInitialCheck: Boolean = false
        @Volatile var isRequestInProgress: Boolean = false
    }
    fun canAutoRequest(ctx: Context): Boolean   // true exactly once per install (never prompted && !request in progress)
    fun requestRuntimeBatch(ctx: Context,
                            launcher: ActivityResultLauncher<Array<String>>)
    fun superGrant(ctx: Context, onProgress: (String) -> Unit): String
}
```
`requestRuntimeBatch` fires the runtime batch (main + background split exactly as v4.0
MainActivity does). `superGrant`: Shizuku SuperGrant — pm-grant loop over
`PermissionRegistry.runtimeBatch` + special access via appops / settings put / ime enable /
dpm set-active-admin (DeviceAdminReceiver component), all via `ShizukuBridge.exec`; returns
`"X/Y granted"`. **BLOCKING — caller MUST run on Dispatchers.IO, surface `onProgress` on
main.** Each step logs `AppLogEngine.info("PERM", step)` + calls `onProgress(step)`.
### 2.5 `core/TermuxBridge.kt` + `admin/DeviceAdminManager.kt`
```kotlin
object TermuxBridge {
    fun isTermuxInstalled(ctx: Context): Boolean          // packageManager lookup
    fun runCommand(ctx: Context, scriptPath: String, args: List<String>)
    fun statusLabel(ctx: Context): String                 // "Ready" | "Not installed"
}
```
`runCommand`: `Intent(Constants.TERMUX_RUN_COMMAND)` with component
`ComponentName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)`, extras `EXTRA_PATH=scriptPath`,
`EXTRA_ARGUMENTS=args`, `EXTRA_WORKDIR` (Termux home), launched via `startForegroundService`
(Termux requires FGS launch); try/catch logs `AppLogEngine.warn("TERMUX", ...)` on `SecurityException`.
```kotlin
object DeviceAdminManager {
    fun isActive(ctx: Context): Boolean    // == CapabilityState.deviceAdminActive(ctx)
    fun activateIntent(ctx: Context): Intent
    fun manageIntent(ctx: Context): Intent
}
```
`activateIntent` = `Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)` + `EXTRA_DEVICE_ADMIN = ComponentName(ctx, CompanionDeviceAdminReceiver::class.java)` +
`EXTRA_ADD_EXPLANATION`; `manageIntent` = `Intent(Settings.ACTION_SECURITY_SETTINGS)`.
### 2.6 Services (new + modified)
```kotlin
// service/CompanionInputMethodService.kt — NEW (v5.0 reference IME)
class CompanionInputMethodService : InputMethodService() {
    companion object {
        @Volatile private var instance: CompanionInputMethodService? = null
        fun connected(): Boolean
        fun enabled(ctx: Context): Boolean  // Settings.Secure.DEFAULT_INPUT_METHOD startsWith packageName
    }
    override fun onCreate()               // instance = this; AppLogEngine.info("IME", ...)
    override fun onDestroy()              // instance = null
    fun typeText(text: String)            // currentInputConnection.commitText(text, 1)
    fun sendKeyCode(keyCode: Int)          // sendKeyEvent ACTION_DOWN + ACTION_UP
    fun performEditorAction(actionCode: Int): Boolean   // IME_ACTION_* mapping
}

// service/AutomationAccessibilityService.kt — ADD (keep every existing member):
fun inputText(node: AccessibilityNodeInfo?, text: String): Boolean
//   Bundle.putCharSequence(ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
//   → node.performAction(ACTION_SET_TEXT, bundle); logs + returns result

// service/NotificationStreamService.kt — ADD in companion (keep all existing):
fun dismissAll(): Int                      // cancelAll(); refreshCache(activeNotifications); return count
fun dismiss(key: String): Boolean         // find sbn by key → cancelNotification(key)
```
### 2.7 UI contracts (`ui/`)
Every tab is a public top-level `@Composable fun <X>Tab(state, actions)`. MainActivity owns all state
(`mutableStateOf` + `compute*()` helpers), collects `AppLogEngine.flow`, and recompute-stamps
on ON_RESUME via `LifecycleEventObserver`.
```kotlin
// ui/DashboardTab.kt
data class DashboardUiState(
    val serverRunning: Boolean, val port: Int,   // HttpServerEngine.running, Constants.SERVER_PORT
    val permissionsGranted: Int, val permissionsTotal: Int,
    val adminActive: Boolean,                    // DeviceAdminManager.isActive
    val a11yConnected: Boolean,                  // AutomationAccessibilityService.connected()
    val imeEnabled: Boolean,                     // CompanionInputMethodService.enabled(ctx)
    val shizukuReady: Boolean,                   // ShizukuBridge.permissionGranted()
    val termuxReady: Boolean,                    // TermuxBridge.isTermuxInstalled(ctx)
    val torchOn: Boolean                        // TorchController.torchOn
)
data class DashboardActions(
    val copyAdbForward: () -> Unit,      // clipboard "adb forward tcp:8788 tcp:8788"
    val runSuperGrant: () -> Unit,
    val openAdmin: () -> Unit, val manageAdmin: () -> Unit,
    val openAccessibility: () -> Unit, val openIme: () -> Unit,
    val openShizuku: () -> Unit,
    val toggleTorch: () -> Unit,        // TorchController.set(null)
    val takeScreenshot: () -> Unit,     // ScreenshotManager.captureBlocking("png")
    val lockScreen: () -> Unit,         // DevicePolicyManager.lockNow / a11y global key
    val refresh: () -> Unit
)
@Composable fun DashboardTab(state: DashboardUiState, actions: DashboardActions)
```
Dashboard layout (SPEC-056): ① Hero "OmniCompanion Active :8788" + pulsing emerald dot +
copyable adb-forward line; ② Permissions card, badge `X/Y Ready` + `⚡ Run SuperGrant` when
missing; ③ Device Admin card, ACTIVE/INACTIVE badge + ACTIVATE/MANAGE; ④ Automation Services
card (Accessibility/IME/Shizuku/Termux `ServiceRow`s) + `TermuxBridgeChip` +
`FloatingActionDock` (torch/screenshot/lock/refresh).
```kotlin
// ui/PermissionsTab.kt
data class PermEntry(val name: String, val granted: Boolean)
data class PermGroup(val label: String, val items: List<PermEntry>)
data class PermissionsUiState(
    val grantedCount: Int, val totalCount: Int,       // from PermissionRegistry.runtimeBatch
    val groups: List<PermGroup>,                      // categorized per PERMISSIONS_MATRIX.md
    val specialAccess: List<PermissionRegistry.SpecialAccessItem>,
    val shizukuInstalled: Boolean, val shizukuGranted: Boolean,
    val superGrantRunning: Boolean,                  // disables Run SuperGrant button
    val superGrantLog: List<String>                  // onProgress lines
)
data class PermissionsActions(
    val runSuperGrant: () -> Unit,
    val requestRuntimeBatch: () -> Unit,             // PermissionManager.requestRuntimeBatch
    val requestShizukuPermission: () -> Unit,        // ShizukuBridge.requestPermission()
    val openShizukuApp: () -> Unit, val refresh: () -> Unit
)
@Composable fun PermissionsTab(state: PermissionsUiState, actions: PermissionsActions)
```
PermissionsTab layout: categorized permission groups (granted check/cross per entry) +
special-access grid (`SpecialAccessItem` badge + launches its `action` intent) + Run
SuperGrant button + Shizuku card (status + request/open).
```kotlin
// ui/AdvancedTab.kt
data class AdvancedUiState(
    val llmState: String, val llmEndpoint: String,  // LocalEdgeLlmBridge.cachedState/.cachedEndpoint
    val transportState: String, val transportTier: String, val transportUptimeMs: Long,
    val termuxReady: Boolean,                        // TermuxBridge.statusLabel
    val shizukuReady: Boolean, val shizukuInstalled: Boolean,
    val consoleLines: List<String>, val consoleBusy: Boolean
)
data class AdvancedActions(
    val refresh: () -> Unit,
    val bootLlm: () -> Unit,                         // LocalEdgeLlmBridge.bootDaemon() on IO
    val connectTransport: () -> Unit, val disconnectTransport: () -> Unit,
    val runShell: (String) -> Unit                   // ShizukuBridge.exec on IO → console lines
)
@Composable fun AdvancedTab(state: AdvancedUiState, actions: AdvancedActions)
```
AdvancedTab layout: Local LLM card + Transport/Gateway card + Termux card (moved OFF the v4
dashboard per SPEC-056 P0) + Shizuku shell console — real `OutlinedTextField` + RUN
`GhostButton`, streamed output, busy gate (IME-testable text input).
```kotlin
// ui/LogsTab.kt
data class LogsUiState(val lines: List<String>)     // AppLogEngine.flow emissions, newest last
data class LogsActions(
    val refresh: () -> Unit,                         // AppLogEngine.snapshot() re-render
    val clear: () -> Unit,                           // AppLogEngine.clear()
    val setFilter: (AppLogEngine.Severity?) -> Unit // severity filter chips ALL/INFO/WARN/ERROR
)
@Composable fun LogsTab(state: LogsUiState, actions: LogsActions)

// ui/Common.kt — M3-Expressive tokens (SPEC-056 P1) + shared components
object M3x {
    val SurfaceHighest = Color(0xFF1D1E22)
    val BorderSubtle = Color(0x14FFFFFF)            // rgba(255,255,255,0.08)
    val Emerald = Color(0xFF10B981)                 // pulsing status dot
    val HeroRadius = 24.dp; val CardRadius = 16.dp
    val HeaderFont = 20.sp; val SubtextFont = 13.sp; val BadgeFont = 11.sp
}
enum class BadgeState { OK, WARN, OFF }
data class DockAction(val icon: ImageVector, val label: String, val onClick: () -> Unit)
@Composable fun StatusBadge(text: String, state: BadgeState)
@Composable fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)
@Composable fun MonoChip(text: String, copyable: Boolean = false, modifier: Modifier = Modifier)
@Composable fun ServiceRow(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit = {})
@Composable fun SectionHeader(title: String)
@Composable fun TermuxBridgeChip(ready: Boolean, onClick: () -> Unit)
@Composable fun FloatingActionDock(actions: List<DockAction>)
```
Token names above are binding; visual specs (radii/colors/borders/typography) follow docs/DESIGN_SYSTEM.md where it diverges.
### 2.8 MainActivity (rewrite contract)
```kotlin
class MainActivity : ComponentActivity() {
    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>> // RequestMultiplePermissions
    // onCreate: enableEdgeToEdge; register permissionLauncher (chain background batch like
    //   v4.0); setContent { OmniTheme { AppScaffold() } } — OmniTheme lives in ONE home
    //   (ui/Common.kt OR MainActivity), not both.
    // AppScaffold: Scaffold(bottomBar = NavigationBar + 4 NavigationBarItems) rendering
    //   DashboardTab / PermissionsTab / AdvancedTab / LogsTab with §2.7 states/actions.
    // ON_RESUME (LifecycleEventObserver): recompute ALL UiStates (admin/a11y/ime/shizuku/
    //   termux/permissions) + start CompanionForegroundService once.
    // SUPERGRANT GATE (binding): on ON_RESUME —
    //   if (!Prefs.batchPermissionsPrompted(this) && PermissionManager.canAutoRequest(this)) {
    //       Prefs.setBatchPermissionsPrompted(this)
    //       PermissionManager.requestRuntimeBatch(this, permissionLauncher) }
    // runSuperGrant: scope.launch(Dispatchers.IO) { PermissionManager.superGrant(ctx,
    //   onProgress = ::appendSuperGrantLog) } → Toast the "X/Y granted" summary.
}
```
## 3. MCP mounting contract (HttpServerEngine + McpServer)
```kotlin
// server/McpServer.kt
object McpServer {
    /**
     * Stateless JSON-RPC 2.0 / MCP handler. Returns (HTTP status, JSON body); empty body
     * means "no response" (notification → HTTP 202). Methods: initialize, ping,
     * tools/list, tools/call, notifications/* (any id-less request → 202 empty).
     * Unknown method with id → 200 + error -32601; parse failure → 200 + error -32700.
     * initialize echoes client protocolVersion if present else Constants.PROTOCOL_VERSION;
     * capabilities { tools {} }; serverInfo { name: Constants.SERVER_NAME, version:
     * Constants.APP_VERSION }. Tool data comes from McpToolRegistry.
     */
    fun handle(ctx: Context, body: String): Pair<Int, String>
}

// server/McpToolRegistry.kt
object McpToolRegistry {
    fun listTools(): JsonArray        // name/description/inputSchema per MCP_TOOLS.md
    fun callTool(ctx: Context, name: String, args: JsonObject): McpToolResult
    data class McpToolResult(val content: JsonArray, val isError: Boolean)
}
```
Tool dispatch targets (all verified v4.0 backends, KEEP files): `status` → statusJson
(public-ize in HttpServerEngine or relocate into the registry); `tap/swipe/long_press/
scroll/key/open_app/nodes/apps` → `AutomationAccessibilityService.instance`; `screenshot`
→ `ScreenshotManager.captureBlocking` (base64 image content block); `notifications` →
`NotificationStreamService.snapshot()`; `location` → runBlocking locationJson; `lock_screen`;
`shizuku_exec` → `ShizukuBridge.exec`; `logs/logcat/crash` → `AppLogEngine`. v6 additions
per MCP_TOOLS.md: `input_text` (IME `typeText` / a11y `inputText`), `dismiss_all_notifications`
(`NotificationStreamService.dismissAll`), `termux_run` (`TermuxBridge.runCommand`). Text results
embed the JSON payload string.

Route mounting (replace the current inline post/get("/mcp") block verbatim with):
```kotlin
post("/mcp") {
    val body = call.receiveText()
    val (status, json) = McpServer.handle(appContext, body)
    if (json.isEmpty()) {
        call.respondText("", ContentType.Application.Json, HttpStatusCode.Accepted)
    } else {
        call.respondText(json, ContentType.Application.Json, HttpStatusCode.fromValue(status))
    }
}
get("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
```
Binding properties: POST always answers `application/json` (no SSE, no session id, no
`MCP-Session-Id` header — stateless Streamable-HTTP subset, spec-legal); ALL id-less
notifications (incl. notifications/initialized) → HTTP 202 + empty JSON body.
New routes:
```kotlin
get("/api/mcp-info")    // {ok, protocol_version, port: 8788, server: "omnicompanion",
                        //  version: "6.0.0", tools_count: McpToolRegistry.listTools().size}
post("/api/termux/run")  // body {"script": "...", "args": [...]} → TermuxBridge.runCommand
                         // + {ok: true, dispatched: true}
```
Unchanged routes (byte-identical behavior): `/`, `/health`, `/api/status`, `/api/location`,
`/api/apps`, `/api/nodes`, `/api/notifications`, `/api/screenshot`, POST `/api/action/{tap,swipe,key,app,lock}`,
`/api/shizuku/status`, POST `/api/shizuku/exec`, `/api/transport`, `/api/ai/status`, POST
`/api/ai/prompt`, POST `/api/ai/boot`, `/api/logs`, `/api/logs/crash`, `/api/logcat`, WS
`/ws/logs`. Existing CORS block keeps `MCP-Protocol-Version`/`MCP-Session-Id` allowed headers.
## 4. Build & integration order
Compile-critical DAG (UI compiles last):
1. `core/Constants.kt` (no deps)
2. `core/Prefs.kt`, `core/PermissionRegistry.kt`, `core/TermuxBridge.kt`,
   `admin/DeviceAdminManager.kt` (Constants + KEEP files)
3. `core/PermissionManager.kt` (Prefs + Registry + ShizukuBridge)
4. `service/CompanionInputMethodService.kt`; MODIFY `AutomationAccessibilityService.kt` (+inputText)
   and `NotificationStreamService.kt` (+dismissAll/dismiss)
5. `server/McpToolRegistry.kt`, `server/McpServer.kt` (services + Constants)
6. MODIFY `server/HttpServerEngine.kt` (port 8788, /mcp → McpServer, /api/mcp-info,
   /api/termux/run; delete now-duplicated MCP internals) + `CompanionForegroundService.kt`
7. `ui/Common.kt` → `DashboardTab.kt` / `PermissionsTab.kt` / `AdvancedTab.kt` / `LogsTab.kt`
   → REWRITE `ui/MainActivity.kt`
8. DELETE `core/LogBus.kt` + `network/WebSocketBridge.kt`; manifest + gradle bumps; build.

Hard notes (binding): no new gradle dependencies — keep every version from v4.0
`app/build.gradle.kts` (Compose BOM 2024.10.01, Ktor 2.3.13, Shizuku 13.1.5, OkHttp 4.12.0; AGP/Kotlin frozen).
- UI icons ONLY from `material-icons-core` → use `Icons.Rounded.*` / core `Icons.Default.*`
  (no `material-icons-extended`). All new files live in existing package dirs
  (`core/`, `admin/`, `service/`, `server/`, `ui/`).
- Manifest IME service declaration (verbatim):
```xml
<service
    android:name=".service.CompanionInputMethodService"
    android:exported="true"
    android:label="OmniCompanion IME"
    android:permission="android.permission.BIND_INPUT_METHOD">
    <intent-filter>
        <action android:name="android.view.InputMethod" />
    </intent-filter>
    <meta-data
        android:name="android.view.im"
        android:resource="@xml/method" />
</service>
```
- `res/xml/method.xml` (verbatim):
```xml
<?xml version="1.0" encoding="utf-8"?>
<input-method xmlns:android="http://schemas.android.com/apk/res/android"
    android:settingsActivity="com.personal.omnicompanion.ui.MainActivity">
    <subtype
        android:label="OmniCompanion"
        android:imeSubtypeLocale="en_US"
        android:imeSubtypeMode="keyboard" />
</input-method>
```
- `versionCode 12` / `versionName "6.0.0"` are the ONLY `app/build.gradle.kts` changes.
## 5. Cleanup checklist
1. Delete `core/LogBus.kt` and `network/WebSocketBridge.kt`.
2. `rg "LogBus\." app/src/main/java` — every remaining hit (ShizukuBridge, AutomationAccessibilityService,
   NotificationStreamService, HttpServerEngine, …) keeps compiling: the facade
   `object LogBus { fun log(msg: String) }` sits at the bottom of `core/AppLogEngine.kt` with identical API.
3. `rg "5000" app/src/main` — after migration: ZERO hits in `server/HttpServerEngine.kt` (PORT now
   `Constants.SERVER_PORT` = 8788) and ZERO in `ui/` (dashboard copy shows `:8788`, adb-forward line
   `tcp:8788 tcp:8788`). Exception: `ai/LocalEdgeLlmBridge.kt` lines 63–64 probe remote Termux daemon
   candidates on :5000 — that file is KEEP-unchanged; leave them.
4. New `ui/MainActivity.kt` references only KEEP core objects, §2.1–2.5 objects, the four tab
   composables + `ui/Common.kt` — never `WebSocketBridge`, never deleted v4 composables
   (`TripleTierConfigCard`, `LocalAiCard`, `LogConsoleCard`, …).
5. Manifest declares every permission in PERMISSIONS_MATRIX.md and contains the §4 IME service
   block; `res/xml/method.xml` exists exactly as specified.
6. Final gate: `./gradlew assembleRelease` exit 0 with no new warnings; version surfaces "6.0.0";
   `/api/status` reports port 8788; MCP `initialize` echo works on POST :8788/mcp.
