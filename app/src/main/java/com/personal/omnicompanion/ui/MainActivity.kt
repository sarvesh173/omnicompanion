@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.personal.omnicompanion.ui

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.app.AlarmManager
import android.provider.Settings
import android.widget.Toast
import com.personal.omnicompanion.core.DiagnosticReport
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.personal.omnicompanion.BuildConfig
import com.personal.omnicompanion.admin.DeviceAdminManager
import com.personal.omnicompanion.ai.LocalEdgeLlmBridge
import com.personal.omnicompanion.ai.TorchController
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.CapabilityState
import com.personal.omnicompanion.core.Constants
import com.personal.omnicompanion.core.PermissionManager
import com.personal.omnicompanion.core.PermissionRegistry
import com.personal.omnicompanion.core.Prefs
import com.personal.omnicompanion.core.RootBridge
import com.personal.omnicompanion.core.RuntimePermissions
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.core.TermuxBridge
import com.personal.omnicompanion.core.VivoHelper
import com.personal.omnicompanion.network.TransportFailoverManager
import com.personal.omnicompanion.server.HttpServerEngine
import com.personal.omnicompanion.server.ScreenshotManager
import com.personal.omnicompanion.service.AutomationAccessibilityService
import com.personal.omnicompanion.service.CompanionForegroundService
import com.personal.omnicompanion.service.CompanionInputMethodService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// --------------------------------------------------------------------- //
// OmniTheme — OmniInstrument dark theme over the shared ui/M3Expressive.kt
// tokens (per ARCHITECTURE §2.8 the theme lives in ONE home: here, not
// Common.kt). Pure neutral surfaces, hairline structure, Instrument
// Orange as primary with OnAccent ink, tabular-numeral metrics. NO
// dynamic color — the instrument is tuned by hand, not by wallpaper.
// --------------------------------------------------------------------- //

/** OmniInstrument pane curve — Carbon Productive (via GlassMotion). */
private val OmniEase = GlassMotion.Productive

@Composable
fun OmniTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = M3Expressive.SignalIndigo,
            onPrimary = M3Expressive.OnAccent,
            secondary = M3Expressive.SignalCyan,
            onSecondary = M3Expressive.OnAccent,
            tertiary = M3Expressive.StatusActive,
            onTertiary = M3Expressive.OnAccent,
            background = M3Expressive.CanvasBg,
            onBackground = M3Expressive.TextPrimary,
            surface = M3Expressive.SurfaceCard,
            onSurface = M3Expressive.TextPrimary,
            surfaceVariant = M3Expressive.SurfaceCardElevated,
            onSurfaceVariant = M3Expressive.TextSecondary,
            surfaceContainer = M3Expressive.SurfaceCardElevated,
            surfaceContainerHighest = M3Expressive.SurfaceContainerHighest,
            outline = M3Expressive.BorderSubtle,
            outlineVariant = M3Expressive.Divider,
            error = M3Expressive.StatusError
        ),
        typography = Typography(
            displayLarge = TextStyle(
                fontWeight = M3Expressive.WeightStat,
                fontSize = M3Expressive.FontStat,
                lineHeight = 38.sp,
                letterSpacing = M3Expressive.TrackStat,
                fontFeatureSettings = M3Expressive.TabularNumbers
            ),
            headlineLarge = TextStyle(
                fontWeight = M3Expressive.WeightHeader,
                fontSize = M3Expressive.FontHeader,
                lineHeight = 26.sp,
                letterSpacing = M3Expressive.TrackHeader
            ),
            titleMedium = TextStyle(
                fontWeight = M3Expressive.WeightCardTitle,
                fontSize = M3Expressive.FontCardTitle,
                lineHeight = 22.sp,
                letterSpacing = M3Expressive.TrackCardTitle
            ),
            bodyLarge = TextStyle(
                fontSize = M3Expressive.FontCardTitle,
                lineHeight = 22.sp
            ),
            bodyMedium = TextStyle(
                fontSize = M3Expressive.FontSubtext,
                lineHeight = 20.sp
            ),
            labelLarge = TextStyle(
                fontWeight = M3Expressive.WeightBadge,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.1.sp
            ),
            labelSmall = TextStyle(
                fontWeight = M3Expressive.WeightBadge,
                fontSize = M3Expressive.FontBadge,
                lineHeight = 16.sp,
                letterSpacing = M3Expressive.TrackBadge
            )
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(8.dp),
            large = RoundedCornerShape(12.dp)
        ),
        content = content
    )
}

// --------------------------------------------------------------------- //
// MainActivity — 4-tab shell (Dashboard / Permissions / Advanced / Logs)
// --------------------------------------------------------------------- //

class MainActivity : ComponentActivity() {

    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var backgroundPermissionLauncher: ActivityResultLauncher<Array<String>>

    /** Loop guard (SPEC-056 P2): the background-location follow-up fires once ever. */
    @Volatile
    private var backgroundFollowUpFired = false

    /** Bumped by the permission launchers so the composable recomputes UiStates. */
    private val uiTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // v6.1.2: the ENTIRE startup body is guarded. Anything thrown here is
        // caught and surfaced in a PLAIN-ANDROID dialog (zero Compose / theme
        // involvement) with one-tap share of the full diagnostic report — plus
        // the crash report is auto-published to the Downloads folder.
        try {
            AppLogEngine.info(
                "SYS", "MainActivity.onCreate entered (v${BuildConfig.VERSION_NAME}, " +
                        "Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT})"
            )

            enableEdgeToEdge()

            permissionLauncher = registerForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) {
                uiTick.intValue++
                // v6.1.3: tell the user which allow/deny decisions came back
                // negative — a silent denial used to look like "nothing happened".
                val deniedCount = it.values.count { grantedFlag -> !grantedFlag }
                if (deniedCount > 0 && backgroundFollowUpFired) {
                    toast(
                        "$deniedCount permission(s) still denied — tap a permission row " +
                                "to ask again, or App Info for the full list"
                    )
                }
                // Salvaged v4.0 chain: Android refuses mixing while-in-use and
                // background grants in one dialog — follow up exactly once.
                if (!backgroundFollowUpFired) {
                    backgroundFollowUpFired = true
                    val background = RuntimePermissions.background()
                    if (background.isNotEmpty()) {
                        backgroundPermissionLauncher.launch(background.toTypedArray())
                    }
                }
            }

            backgroundPermissionLauncher = registerForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) {
                uiTick.intValue++ // NO chaining from here — loop guard.
            }

            // v6.1.2: the bridge foreground service is NO LONGER started here.
            // It starts from ON_RESUME (see AppScreen's lifecycle observer) —
            // AFTER the first frame is on screen — so the Ktor/torch/LLM/
            // Keystore engine boots can never block or crash the app launch.

            // v6.1.1 crash-closure loop: if the previous run crashed, offer the
            // recorded stacktrace for sharing BEFORE composition — so the report
            // is reachable even when the crash happens in the UI itself.
            maybeOfferCrashReport()

            setContent {
                OmniTheme {
                    AppScreen()
                }
            }
            AppLogEngine.info("SYS", "MainActivity startup complete — first frame composing")
        } catch (t: Throwable) {
            AppLogEngine.error(
                "SYS", "STARTUP FAILED (caught): ${t.javaClass.simpleName}: ${t.message}"
            )
            showStartupFailure(t)
        }
    }

    /**
     * v6.1.2 last-resort startup failure UI: a plain-Android dialog (no
     * Compose, no custom theme) showing the real stacktrace with one-tap
     * share. If even this fails, the report is still in Downloads.
     */
    private fun showStartupFailure(t: Throwable) {
        try {
            android.app.AlertDialog.Builder(this)
                .setTitle("OmniCompanion could not start")
                .setMessage(
                    android.util.Log.getStackTraceString(t).take(4000) +
                            "\n\nFull report: Downloads/OmniCompanion-crash-report.txt"
                )
                .setPositiveButton("Share Report") { _, _ -> shareDiagnosticReport() }
                .setNegativeButton("Close", null)
                .show()
        } catch (_: Throwable) {
            // Truly nothing else to do — the Downloads export has us covered.
        }
    }

    // ------------------------------------------------------------------ //
    // Composable shell — owns every UiState + wires every Actions object
    // ------------------------------------------------------------------ //

    @Composable
    private fun AppScreen() {
        var currentTab by remember { mutableIntStateOf(0) }
        val initialTotal = PermissionRegistry.runtimeBatch.size + PermissionRegistry.SPECIAL_ACCESS_COUNT
        var dashboard by remember {
            mutableStateOf(
                DashboardUiState(
                    serverRunning = HttpServerEngine.running,
                    port = HttpServerEngine.port(this),
                    permissionsGranted = 0,
                    permissionsTotal = initialTotal,
                    adminActive = false,
                    a11yConnected = false,
                    imeEnabled = false,
                    shizukuReady = false,
                    termuxReady = false,
                    torchOn = false,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
                    autoStartEnabled = Prefs.autoStartEnabled(this)
                )
            )
        }
        var permissions by remember {
            mutableStateOf(
                PermissionsUiState(
                    granted = 0,
                    total = initialTotal,
                    categories = emptyList(),
                    specialAccess = emptyList()
                )
            )
        }
        var advanced by remember {
            mutableStateOf(
                AdvancedUiState(
                    llmState = "UNKNOWN",
                    llmEndpoint = null,
                    lastLlmReply = null,
                    transportState = "DISCONNECTED",
                    transportTier = "No active tier",
                    transportUrl = null,
                    termuxReady = false,
                    shizukuAlive = false
                )
            )
        }
        var superGrantRunning by remember { mutableStateOf(false) }
        var shellBusy by remember { mutableStateOf(false) }
        var lastLlmReply by remember { mutableStateOf<String?>(null) }
        var lastShellOutput by remember { mutableStateOf<String?>(null) }
        var lastSuperGrantResult by remember { mutableStateOf<String?>(null) }
        var logFilter by remember { mutableStateOf("ALL") }
        var logAutoScroll by remember { mutableStateOf(true) }
        val superGrantLog = remember { mutableStateListOf<String>() }
        val logEntries = remember { mutableStateListOf<LogEntry>() }
        val scope = rememberCoroutineScope()
        val clipboard = LocalClipboardManager.current
        val tick = uiTick.intValue
        var fgsStarted by remember { mutableStateOf(false) }

        // v6.2.0 single-tap fix: the UiState computers make 50–100+ synchronous
        // binder calls (~36× checkSelfPermission, 21 special-access probes,
        // Shizuku/Termux checks). Running them on the main thread starved the UI
        // at every ON_RESUME — first taps were dropped, forcing double-taps on the
        // navigation rail. They now run on Dispatchers.Default and only the state
        // commit lands back on the main thread.
        val refreshAll: () -> Unit = {
            scope.launch(Dispatchers.Default) {
                val d = computeDashboardState()
                val p = computePermissionsState(superGrantRunning, lastSuperGrantResult)
                val a = computeAdvancedState(lastLlmReply, lastShellOutput)
                runOnUiThread {
                    dashboard = d
                    permissions = p
                    advanced = a
                }
            }
        }

        // Launcher results (registered pre-composition) re-enter via tick.
        LaunchedEffect(tick) { refreshAll() }

        // v6.5.0 LIVE permission refresh: the agent grants permissions from the
        // laptop (adb pm grant / appops / SuperGrant) while this app sits in the
        // FOREGROUND — no lifecycle event ever fires, so the permissions tab used
        // to stay stale until a manual Refresh tap. This probe re-reads the full
        // permission inventory every 3s while the app is RESUMED (binder calls on
        // Dispatchers.Default, zero main-thread cost) so grants from the agent
        // side show up within seconds and the badges pop on their own.
        var appResumed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            while (isActive) {
                delay(3_000)
                if (appResumed) {
                    val p = withContext(Dispatchers.Default) {
                        computePermissionsState(superGrantRunning, lastSuperGrantResult)
                    }
                    permissions = p
                    // Dashboard hero (serverRunning) must track the async FGS start too:
                    // first compose reads running=false before the service binds, and
                    // otherwise nothing re-reads it until the next ON_RESUME/action.
                    val d = withContext(Dispatchers.Default) { computeDashboardState() }
                    dashboard = d
                }
            }
        }

        // Entering the Permissions tab always gets a fresh snapshot too.
        LaunchedEffect(currentTab) {
            if (currentTab == 1) refreshAll()
        }

        // v6.1.2 frame-proof marker: this effect fires right after the FIRST
        // composition succeeds — recorded in the ring buffer, so the exported
        // crash report shows whether the UI ever came up.
        LaunchedEffect(Unit) { AppLogEngine.info("UI", "First frame composed OK") }

        // Logs: rebuild the LogEntry list from the AppLogEngine ring buffer —
        // the flow emission is the change signal (v4.0 salvage feeding LogsTab).
        val rebuildLogs: () -> Unit = {
            logEntries.clear()
            logEntries.addAll(
                AppLogEngine.snapshot().takeLast(400).map {
                    LogEntry(it.timeMs, it.severity.name, it.tag, it.message)
                }
            )
        }
        LaunchedEffect(Unit) {
            rebuildLogs()
            AppLogEngine.flow.collect { rebuildLogs() }
        }

        // One-shot runtime-batch gate (SPEC-056 P2): auto-request exactly once
        // per install, never while a request is already in flight.
        LaunchedEffect(Unit) { maybeAutoRequestPermissions() }

        // ON_RESUME dynamic refresh (admin/a11y/ime/shizuku/termux states only
        // become observable when returning from settings screens) + FGS once.
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        appResumed = true
                        refreshAll()
                        maybeAutoRequestPermissions()
                        if (!fgsStarted && !HttpServerEngine.running && Prefs.autoStartEnabled(this@MainActivity)) {
                            fgsStarted = true
                            try {
                                CompanionForegroundService.start(this@MainActivity)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    Lifecycle.Event.ON_PAUSE -> appResumed = false
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        // ---- SuperGrant (PermissionManager.superGrant is blocking → IO) ----
        val runSuperGrant: () -> Unit = {
            if (superGrantRunning) {
                toast("SuperGrant already running")
            } else {
                superGrantRunning = true
                refreshAll()
                scope.launch(Dispatchers.IO) {
                    val summary = try {
                        PermissionManager.superGrant(this@MainActivity) { step ->
                            runOnUiThread {
                                superGrantLog.add(step)
                                lastSuperGrantResult = step
                                refreshAll()
                            }
                        }
                    } catch (t: Throwable) {
                        "SuperGrant failed: ${t.message}"
                    }
                    runOnUiThread {
                        superGrantRunning = false
                        superGrantLog.add(summary)
                        lastSuperGrantResult = summary
                        toast(summary)
                        refreshAll()
                    }
                }
            }
        }

        // ---- Special-access router (PERMISSIONS_MATRIX.md §3 intents) ----
        val openSpecial: (String) -> Unit = { id ->
            when (id) {
                "notifications" -> open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                "accessibility" -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                "ime" -> {
                    scope.launch(Dispatchers.IO) { tryEnableIme() }
                    open(Settings.ACTION_INPUT_METHOD_SETTINGS)
                }
                "admin" -> open(DeviceAdminManager.activateIntent(this))
                // All-Files Access — Vivo-safe 3-stage request (v4.0 salvage);
                // moved OFF the main thread in v6.1.1 (see the storage branch below).
                "overlay" -> open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                "settings" -> open(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                "usage" -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                "alarms" ->
                    if (Build.VERSION.SDK_INT >= 31) {
                        // AlarmManager.ACTION_SCHEDULE_EXACT_ALARM (API 31) as literal
                        open("android.settings.action.SCHEDULE_EXACT_ALARM")
                    } else {
                        toast("Exact alarms are available on Android 12+")
                    }
                "battery" -> openBatteryExemption()
                "dnd" -> open(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                "shizuku" -> openShizukuApp()
                // Termux card lives in the Advanced tab (SPEC-056 P0).
                "termux" -> { currentTab = 2 }
                // v6.1.1: All-Files 3-stage request now runs OFF the main thread
                // (the Shizuku appops exec + 150ms settle used to block it).
                "storage" -> {
                    scope.launch(Dispatchers.IO) {
                        val label = try {
                            VivoHelper.requestAllFilesAccess(this@MainActivity)
                        } catch (t: Throwable) {
                            "storage request failed: ${t.message}"
                        }
                        runOnUiThread { toast(label) }
                    }
                }
                // Future registry ids: fall back to their own settings intent.
                else -> {
                    val item = PermissionRegistry.specialAccessItems(this)
                        .firstOrNull { it.id == id }
                    if (item != null) open(item.action) else toast("Unknown special access: $id")
                }
            }
        }

        // ---- Dashboard actions (ARCHITECTURE §2.7 contract) ----
        val dashboardActions = DashboardActions(
            copyAdbForward = {
                clipboard.setText(
                    AnnotatedString(
                        "adb forward tcp:${HttpServerEngine.port(this)} tcp:${HttpServerEngine.port(this)}"
                    )
                )
                toast("Copied")
            },
            runSuperGrant = runSuperGrant,
            onAdminActivate = { open(DeviceAdminManager.activateIntent(this)) },
            onAdminManage = { open(DeviceAdminManager.manageIntent(this)) },
            openAccessibility = { open(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
            openIme = {
                scope.launch(Dispatchers.IO) { tryEnableIme() }
                open(Settings.ACTION_INPUT_METHOD_SETTINGS)
            },
            openShizuku = {
                when {
                    !CapabilityState.shizukuInstalled(this) ->
                        toast("Shizuku manager app is not installed")
                    !ShizukuBridge.binderAlive() -> {
                        toast("Shizuku installed but not running — opening manager")
                        openShizukuApp()
                    }
                    else -> ShizukuBridge.requestPermission()
                }
            },
            openTermux = { currentTab = 2 },
            toggleTorch = {
                val err = TorchController.set(null)
                toast(if (err == null) {
                    "Torch ${if (TorchController.torchOn) "ON" else "OFF"}"
                } else {
                    err
                })
                refreshAll()
            },
            takeScreenshot = {
                scope.launch(Dispatchers.IO) {
                    val shot = try {
                        ScreenshotManager.captureBlocking("png")
                    } catch (_: Throwable) {
                        null
                    }
                    runOnUiThread {
                        toast(
                            shot?.let {
                                "Screenshot: ${it.width}x${it.height} PNG · ${it.bytes.size} bytes"
                            } ?: "Silent screenshot unavailable — enable Accessibility or Shizuku"
                        )
                    }
                }
            },
            lockScreen = {
                if (DeviceAdminManager.isActive(this)) {
                    try {
                        getSystemService(DevicePolicyManager::class.java).lockNow()
                    } catch (t: Throwable) {
                        toast("Lock failed: ${t.message}")
                    }
                } else {
                    toast("Enable Device Admin on the Dashboard first")
                }
            },
            // v6.2.0 Motion Doctor: one-tap re-enable of system animations via
            // Shizuku (animator/transition/window scales → 1.0).
            fixAnimations = {
                scope.launch(Dispatchers.IO) {
                    var applied = false
                    try {
                        ShizukuBridge.exec("settings put global animator_duration_scale 1.0")
                        ShizukuBridge.exec("settings put global transition_animation_scale 1.0")
                        ShizukuBridge.exec("settings put global window_animation_scale 1.0")
                        applied = true
                    } catch (_: Throwable) {
                    }
                    runOnUiThread {
                        toast(
                            if (applied) "System animations enabled — enjoy the motion"
                            else "Shizuku unavailable — set Animator duration scale to 1x in Developer options"
                        )
                        refreshAll()
                    }
                }
            },
            refresh = refreshAll,
            toggleStopService = {
                if (HttpServerEngine.running) {
                    CompanionForegroundService.stop(this)
                    fgsStarted = false
                    toast("Service stopping — port ${HttpServerEngine.port(this)} will close")
                } else {
                    CompanionForegroundService.start(this)
                    fgsStarted = true
                    toast("Service starting on port ${HttpServerEngine.port(this)}")
                }
                scope.launch(Dispatchers.Default) {
                    kotlinx.coroutines.delay(600)
                    val d = computeDashboardState()
                    runOnUiThread { dashboard = d }
                }
            },
            toggleAutoStart = {
                val nowOff = !Prefs.autoStartEnabled(this)
                Prefs.setAutoStartEnabled(this, nowOff)
                toast(if (nowOff) "Auto-start ON — service will relaunch on boot" else "Auto-start OFF — service starts only when you tap Start")
                refreshAll()
            }
        )

        // ---- Permissions actions (ui/PermissionsTab.kt contract) ----
        // v6.1.3: requestPermission launches Android's own allow/deny dialog
        // for exactly the tapped permission — the direct answer to "clicking a
        // permission gives no allow/deny notification". openAppInfo lands on
        // the system App Info page as the always-works manual fallback.
        val requestOnePermission: (String) -> Unit = { perm ->
            val short = perm.substringAfterLast('.')
            when {
                PermissionRegistry.granted(this, perm) ->
                    toast("$short is already granted")
                PermissionManager.PermissionStateGate.isRequestInProgress ->
                    toast("A permission request is already in progress")
                else -> {
                    toast("Asking Android for $short …")
                    try {
                        permissionLauncher.launch(arrayOf(perm))
                    } catch (t: Throwable) {
                        toast("Could not ask for $short: ${t.message}")
                    }
                }
            }
        }
        val permissionsActions = PermissionsActions(
            runSuperGrant = runSuperGrant,
            requestRuntime = {
                if (PermissionManager.PermissionStateGate.isRequestInProgress) {
                    toast("Permission request already in progress")
                } else {
                    toast("Opening Android permission dialogs …")
                    PermissionManager.requestRuntimeBatch(this, permissionLauncher)
                }
            },
            requestPermission = requestOnePermission,
            openSpecial = openSpecial,
            openShizuku = { openShizukuApp() },
            openAppInfo = {
                open(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            },
            refresh = refreshAll
        )

        // ---- Advanced actions (ui/AdvancedTab.kt contract) ----
        val advancedActions = AdvancedActions(
            bootLlm = {
                scope.launch(Dispatchers.IO) {
                    val result = LocalEdgeLlmBridge.bootDaemon()
                    AppLogEngine.info("EDGEAI", result)
                    LocalEdgeLlmBridge.probeAndUpdate()
                }
                toast("Local model daemon boot signal sent via Shizuku…")
            },
            promptLlm = { prompt ->
                scope.launch(Dispatchers.IO) {
                    val reply = try {
                        LocalEdgeLlmBridge.processQuerySync(prompt)
                    } catch (t: Throwable) {
                        "LLM query failed: ${t.message}"
                    }
                    runOnUiThread {
                        lastLlmReply = reply
                        refreshAll()
                    }
                }
            },
            reconnectTransport = {
                val engine = TransportFailoverManager.instance
                if (engine != null) {
                    scope.launch(Dispatchers.IO) { engine.reconnectNow() }
                    toast("Transport failover engine reconnecting…")
                } else {
                    toast("Transport engine not running")
                }
            },
            runShell = { command ->
                when {
                    command.isBlank() -> toast("Enter a shell command first")
                    shellBusy -> toast("Shell busy — wait for the current command")
                    else -> {
                        shellBusy = true
                        scope.launch(Dispatchers.IO) {
                            val out = try {
                                ShizukuBridge.exec(command)
                            } catch (t: Throwable) {
                                ShizukuBridge.ExecResult(
                                    "", "Shizuku exec failed: ${t.message}", -1
                                )
                            }
                            val text = buildString {
                                append("$ ").append(command)
                                if (out.stdout.isNotBlank()) append('\n').append(out.stdout.trim())
                                if (out.stderr.isNotBlank()) append('\n').append(out.stderr.trim())
                                append("\n[exit ").append(out.exitCode).append(']')
                            }
                            runOnUiThread {
                                shellBusy = false
                                lastShellOutput = text
                                refreshAll()
                            }
                        }
                    }
                }
            },
            refresh = refreshAll
        )

        // ---- Logs actions (ui/LogsTab.kt contract) ----
        val logsActions = LogsActions(
            setFilter = { level -> logFilter = level },
            toggleAutoScroll = { logAutoScroll = !logAutoScroll },
            clear = {
                AppLogEngine.clear()
                rebuildLogs()
            },
            shareReport = { shareDiagnosticReport() },
            copyAll = {
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
                clipboard.setText(
                    AnnotatedString(
                        logEntries.joinToString("\n") { e ->
                            "${fmt.format(Date(e.timeMs))} [${e.tag}] ${e.message}"
                        }
                    )
                )
                toast("Copied")
            }
        )

        // ---- Aurora canvas + tab content + glass navigation pill ----------
        Box(Modifier.fillMaxSize()) {
            AuroraBackground()
            Box(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    // v6.4 inset-aware layering: consume the system nav-bar
                    // inset (24dp gesture / 48dp 3-button — Vivo ships both)
                    // here, once, so every tab's bottom clearance and the
                    // floating dock are measured ABOVE it. Fixes the v6.3
                    // glitch where the rail covered the last cards and the
                    // dock on 3-button-nav phones.
                    .navigationBarsPadding()
            ) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        // v6.3 OmniInstrument: fade-through pane transition on the
                        // Carbon Productive curve — outgoing exits fast (110ms),
                        // incoming enters at 150ms once the exit completes. No
                        // zoom, no overshoot: a tab switch reads as one calm
                        // instrument pane change, not a hard cut.
                        fadeIn(
                            tween(
                                durationMillis = 150,
                                delayMillis = 110,
                                easing = OmniEase
                            )
                        ) togetherWith fadeOut(tween(110, easing = OmniEase))
                    },
                    label = "tabTransition"
                ) { tab ->
                    when (tab) {
                        0 -> DashboardTab(dashboard, dashboardActions)
                        1 -> PermissionsTab(permissions, permissionsActions)
                        2 -> AdvancedTab(advanced, advancedActions)
                        else -> LogsTab(
                            LogsUiState(
                                entries = logEntries.toList(),
                                filter = logFilter,
                                autoScroll = logAutoScroll,
                                lastCrash = AppLogEngine.lastCrash()
                            ),
                            logsActions
                        )
                    }
                }
            }
            GlassNavBar(
                items = listOf(
                    NavItem(OmniIcons.Dashboard, "Dashboard"),
                    NavItem(OmniIcons.Shield, "Permissions"),
                    NavItem(OmniIcons.Sliders, "Advanced"),
                    NavItem(OmniIcons.Logs, "Logs")
                ),
                selected = currentTab,
                onSelect = { currentTab = it },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    // ------------------------------------------------------------------ //
    // One-shot permission gate (binding: never re-launch mid-request)
    // ------------------------------------------------------------------ //

    private fun maybeAutoRequestPermissions() {
        val gate = PermissionManager.PermissionStateGate
        if (gate.isRequestInProgress) return
        if (!Prefs.batchPermissionsPrompted(this) && PermissionManager.canAutoRequest(this)) {
            Prefs.setBatchPermissionsPrompted(this)
            PermissionManager.requestRuntimeBatch(this, permissionLauncher)
        }
    }

    // ------------------------------------------------------------------ //
    // UiState computation (re-run on init, ON_RESUME and every action)
    // ------------------------------------------------------------------ //

    /** True when the phone's global animator scale is 0 (animations OFF). */
    private fun systemAnimationsDisabled(): Boolean = try {
        Settings.Global.getFloat(
            contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    } catch (_: Throwable) {
        false
    }

    // Cached Shizuku uid probe: computeDashboardState runs on every tick/refresh
    // (incl. the 3s live-permission loop), so only re-spawn `id -u` when the
    // binder/permission state flips; otherwise reuse the last answer.
    @Volatile private var cachedShizukuReady: Boolean? = null
    @Volatile private var cachedShizukuRootMode: Boolean = false

    private fun shizukuRootModeCached(): Boolean {
        val ready = ShizukuBridge.permissionGranted()
        if (cachedShizukuReady == ready) return cachedShizukuRootMode
        cachedShizukuReady = ready
        cachedShizukuRootMode = ready &&
            runCatching { ShizukuBridge.exec("id -u").stdout.trim() == "0" }.getOrDefault(false)
        return cachedShizukuRootMode
    }

    /** ARCHITECTURE §2.7 DashboardUiState (DashboardTab.kt contract). */
    private fun computeDashboardState(): DashboardUiState = try {
        DashboardUiState(
            serverRunning = HttpServerEngine.running,
            port = HttpServerEngine.port(this),
            permissionsGranted = runCatching { PermissionRegistry.grantedCount(this).first }.getOrDefault(0),
            permissionsTotal = runCatching { PermissionRegistry.grantedCount(this).second }.getOrDefault(0),
            adminActive = runCatching { DeviceAdminManager.isActive(this) }.getOrDefault(false),
            a11yConnected = runCatching { AutomationAccessibilityService.connected() }.getOrDefault(false),
            imeEnabled = CompanionInputMethodService.enabled(this),
            shizukuReady = runCatching { ShizukuBridge.permissionGranted() }.getOrDefault(false),
            termuxReady = runCatching { TermuxBridge.isTermuxInstalled(this) }.getOrDefault(false),
            systemAnimationsOff = systemAnimationsDisabled(),
            torchOn = TorchController.torchOn,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            shizukuRootMode = shizukuRootModeCached(),
            rootReady = runCatching {
                Prefs.rootAutoEnable(this) && RootBridge.detect(this, probeGranted = false).suPath != null
            }.getOrDefault(false), // cached detect only; no su exec on dashboard refresh
            autoStartEnabled = runCatching { Prefs.autoStartEnabled(this) }.getOrDefault(false)
        )
    } catch (t: Throwable) {
        AppLogEngine.error("SYS", "computeDashboardState failed: ${t.javaClass.simpleName}: ${t.message}")
        DashboardUiState(
            serverRunning = HttpServerEngine.running,
            port = HttpServerEngine.port(this),
            permissionsGranted = 0,
            permissionsTotal = 0,
            adminActive = false,
            a11yConnected = false,
            imeEnabled = false,
            shizukuReady = false,
            termuxReady = false,
            torchOn = false,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            shizukuRootMode = false,
            rootReady = false,
            autoStartEnabled = false
        )
    }

    /** ui/PermissionsTab.kt PermissionsUiState. */
    private fun computePermissionsState(
        superGrantRunning: Boolean,
        lastSuperGrantResult: String?
    ): PermissionsUiState = try {
        val batch = PermissionRegistry.runtimeBatch
        val (aggregateGranted, aggregateTotal) = PermissionRegistry.grantedCount(this)
        val specialRows = PermissionRegistry.specialAccessItems(this)
            .map { SpecialAccessRow(it.id, it.label, it.granted) } +
                SpecialAccessRow("shizuku", "Shizuku Bridge", ShizukuBridge.permissionGranted())
        PermissionsUiState(
            granted = aggregateGranted,
            total = aggregateTotal,
            superGrantRunning = superGrantRunning,
            lastSuperGrantResult = lastSuperGrantResult,
            categories = buildCategories(batch),
            specialAccess = specialRows
        )
    } catch (t: Throwable) {
        AppLogEngine.error("SYS", "computePermissionsState failed: ${t.javaClass.simpleName}: ${t.message}")
        PermissionsUiState(
            granted = 0,
            total = 0,
            superGrantRunning = superGrantRunning,
            lastSuperGrantResult = lastSuperGrantResult,
            categories = emptyList(),
            specialAccess = emptyList()
        )
    }

    /** Runtime-batch rows grouped per PERMISSIONS_MATRIX.md §1 categories. */
    private fun buildCategories(batch: List<String>): List<PermissionCategory> {
        val toolCounts = mapOf(
            "CAMERA" to 4,
            "RECORD_AUDIO" to 1,
            "POST_NOTIFICATIONS" to 3
        )
        val categories = linkedMapOf(
            "Location" to listOf(
                "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION"
            ),
            "Sensors, Camera & Audio" to listOf(
                "CAMERA", "RECORD_AUDIO", "BODY_SENSORS", "BODY_SENSORS_BACKGROUND",
                "ACTIVITY_RECOGNITION"
            ),
            "Nearby Devices & Connectivity" to listOf(
                "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE",
                "UWB_RANGING", "NEARBY_WIFI_DEVICES"
            ),
            "Phone, SMS & Calls" to listOf(
                "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "CALL_PHONE", "ANSWER_PHONE_CALLS",
                "READ_CALL_LOG", "WRITE_CALL_LOG", "READ_SMS", "SEND_SMS", "RECEIVE_SMS",
                "RECEIVE_MMS"
            ),
            "Contacts, Calendar & Accounts" to listOf(
                "READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS", "READ_CALENDAR",
                "WRITE_CALENDAR"
            ),
            "Media & Storage" to listOf(
                "READ_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO",
                "READ_MEDIA_AUDIO", "READ_MEDIA_VISUAL_USER_SELECTED"
            ),
            "Notifications" to listOf("POST_NOTIFICATIONS")
        )
        val declared = batch.map { it.substringAfterLast('.') }
        return categories.mapNotNull { (title, members) ->
            val rows = members.filter { declared.contains(it) }
                            .map {
                                PermissionRow(
                                    name = it,
                                    granted = PermissionRegistry.granted(this, "android.permission.$it"),
                                    permission = "android.permission.$it",
                                    toolsUnlocked = toolCounts[it] ?: 0
                                )
                            }
            if (rows.isEmpty()) null else PermissionCategory(title, null, rows)
        }
    }

    /** ui/AdvancedTab.kt AdvancedUiState. */
    private fun computeAdvancedState(
        lastLlmReply: String?,
        lastShellOutput: String?
    ): AdvancedUiState = try {
        val engine = TransportFailoverManager.instance
        AdvancedUiState(
            llmState = LocalEdgeLlmBridge.cachedState.name,
            llmEndpoint = LocalEdgeLlmBridge.cachedEndpoint,
            lastLlmReply = lastLlmReply,
            transportState = engine?.currentState?.name ?: "DISCONNECTED",
            transportTier = engine?.tierLabel ?: "No active tier",
            transportUrl = engine?.currentConnectedUrl,
            termuxReady = TermuxBridge.isTermuxInstalled(this),
            shizukuAlive = ShizukuBridge.binderAlive(),
            gatewaySummary = engine?.let { e ->
                buildString {
                    append("up ").append(e.uptimeMs / 1000).append("s · ")
                    append(e.commandsExecuted).append(" cmds")
                    e.failureReason?.let { reason -> append(" · ").append(reason) }
                }
            },
            lastShellOutput = lastShellOutput,
            needle3Present = LocalEdgeLlmBridge.needle3Present(),
            needle3Version = if (LocalEdgeLlmBridge.needle3Present()) "needle3" else null
        )
    } catch (t: Throwable) {
        AppLogEngine.error("SYS", "computeAdvancedState failed: ${t.javaClass.simpleName}: ${t.message}")
        AdvancedUiState(
            llmState = "UNKNOWN",
            llmEndpoint = null,
            lastLlmReply = lastLlmReply,
            transportState = "DISCONNECTED",
            transportTier = "No active tier",
            transportUrl = null,
            termuxReady = false,
            shizukuAlive = false,
            lastShellOutput = lastShellOutput,
            needle3Present = false,
            needle3Version = null
        )
    }

    // ------------------------------------------------------------------ //
    // Intent helpers (salvaged v4.0 idioms)
    // ------------------------------------------------------------------ //

    // ------------------------------------------------------------------ //
    // v6.1.1 — crash-report loop: startup dialog + one-tap share
    // ------------------------------------------------------------------ //

    /** Offer the last recorded crash for sharing right after launch. */
    private fun maybeOfferCrashReport() {
        val lastCrash = try {
            AppLogEngine.lastCrash()
        } catch (_: Throwable) {
            null
        } ?: return
        try {
            val firstLine = lastCrash.lineSequence()
                .firstOrNull { it.isNotBlank() } ?: "unknown crash"
            android.app.AlertDialog.Builder(this)
                .setTitle("OmniCompanion closed unexpectedly")
                .setMessage(
                    "A crash was recorded on the last run:\n\n$firstLine\n\n" +
                            "Share the full crash report so it can be fixed?\n\n" +
                            "(The report is also saved automatically as " +
                            "OmniCompanion-crash-report.txt in your Downloads folder.)"
                )
                .setPositiveButton("Share Report") { _, _ -> shareDiagnosticReport() }
                .setNegativeButton("Dismiss", null)
                .show()
        } catch (_: Throwable) {
            // The dialog is best-effort; never block the launch on it.
        }
    }

    /** Bundles crash.log + recent events + device info into one shareable text blob. */
    fun shareDiagnosticReport() {
        try {
            val text = DiagnosticReport.build(this)
            val send = Intent(Intent.ACTION_SEND)
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_SUBJECT, "OmniCompanion v${BuildConfig.VERSION_NAME} diagnostic report")
            send.putExtra(Intent.EXTRA_TEXT, text)
            startActivity(Intent.createChooser(send, "Share diagnostic report"))
        } catch (t: Throwable) {
            toast("Could not share the report: ${t.message}")
        }
    }

    private fun open(action: String) {
        try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            toast("Settings screen unavailable: ${t.message}")
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            toast("Screen unavailable: ${t.message}")
        }
    }

    private fun openBatteryExemption() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Throwable) {
            open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    private fun openShizukuApp() {
        val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (launch != null) {
            open(launch)
        } else {
            toast("Shizuku manager app is not installed")
        }
    }

    /** Best-effort Shizuku `ime enable`; the settings screen stays source of truth. */
    private fun tryEnableIme() {
        if (ShizukuBridge.permissionGranted()) {
            try {
                ShizukuBridge.exec(
                    "ime enable ${Constants.PACKAGE}/.service.CompanionInputMethodService"
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
