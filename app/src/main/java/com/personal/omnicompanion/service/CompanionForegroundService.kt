package com.personal.omnicompanion.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.personal.omnicompanion.OmniApp
import com.personal.omnicompanion.R
import com.personal.omnicompanion.ai.LocalEdgeLlmBridge
import com.personal.omnicompanion.ai.TorchController
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.Prefs
import com.personal.omnicompanion.network.TransportFailoverManager
import com.personal.omnicompanion.server.HttpServerEngine
import com.personal.omnicompanion.ui.MainActivity

/**
 * Sticky foreground service (type specialUse|connectedDevice, Android 14/15
 * compliant) that hosts all v4.0 engines:
 *
 *  1. The TRIPLE-TIER FAILOVER TRANSPORT (Discovery -> Static -> Mesh) —
 *     auto-adapting outbound WebSocket, CGNAT-proof, zero URL re-entry.
 *  2. The embedded LAN HTTP + MCP server (v1 compatibility).
 *  3. The local 14MB edge LLM bridge + hardware torch controller.
 *
 * Holds a partial wake lock; Vivo iManager survival is guided by VivoHelper.
 */
class CompanionForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startedAtMs = SystemClock.elapsedRealtime()

        // v6.1.1 hardening: EVERY engine start is individually guarded — an
        // uncaught exception in Service.onCreate would take the whole app
        // process down at every launch. The FGS notification itself gets a
        // typed→plain fallback ladder so no OEM FGS-policy quirk can crash it.
        enterForegroundSafely()

        runSafely("lan-server") { HttpServerEngine.start(this) }
        runSafely("torch-init") { TorchController.init(this) }
        runSafely("llm-init") { LocalEdgeLlmBridge.init(this) }

        // Triple-tier failover transport — always start; LAN-live ≠ relay (see gateway_status).
        runSafely("transport") { ensureBridgeStarted() }

        runSafely("startup-log") {
            AppLogEngine.info(
                "FGS",
                "CompanionForegroundService created — LAN server on :${HttpServerEngine.port(this)}" +
                        if (TransportFailoverManager.instance != null) ", transport engine dialing" else ""
            )
        }
    }

    /** Never-throws helper for onCreate engine starts. */
    private inline fun runSafely(label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            AppLogEngine.error("FGS", "$label failed at startup: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_STOP -> {
                    AppLogEngine.info("FGS", "Stop requested via intent")
                    stopSelf()
                    return START_NOT_STICKY
                }
                ACTION_CONNECT_RELAY -> {
                    ensureBridgeStarted(restart = true)
                }
                ACTION_DISCONNECT_RELAY -> {
                    TransportFailoverManager.instance?.stop()
                    TransportFailoverManager.instance = null
                    AppLogEngine.info("FGS", "Transport engine disconnected by user")
                    updateNotification()
                }
            }
        } catch (t: Throwable) {
            // v6.1.1: an action handler must never crash the service (and the app with it).
            AppLogEngine.error("FGS", "onStartCommand action failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        // Re-arm the wake lock every command (safety against expiry).
        holdWakeLock()
        // Auto-start OFF (default): never resurrect after kill — user stopped it on purpose.
        return if (try { Prefs.autoStartEnabled(this) } catch (_: Throwable) { false }) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            AppLogEngine.info("FGS", "CompanionForegroundService destroying — stopping transports")
            TransportFailoverManager.instance?.stop()
            TransportFailoverManager.instance = null
            HttpServerEngine.stop()
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        } catch (t: Throwable) {
            AppLogEngine.error("FGS", "onDestroy cleanup failed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            instance = null
        }
        super.onDestroy()
    }

    private fun ensureBridgeStarted(restart: Boolean = false) {
        try {
            if (restart) {
                TransportFailoverManager.instance?.stop()
                TransportFailoverManager.instance = null
            }
            if (TransportFailoverManager.instance == null) {
                val bridge = TransportFailoverManager(applicationContext)
                bridge.onStateChange = { updateNotification() }
                TransportFailoverManager.instance = bridge
                bridge.start()
            } else {
                TransportFailoverManager.instance?.reconnectNow()
            }
        } catch (t: Throwable) {
            AppLogEngine.error("FGS", "transport engine start failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        updateNotification()
    }

    /**
     * v6.1.1 crash-proof FGS promotion ladder:
     *  1. typed startForeground (specialUse|connectedDevice) on API 34+,
     *  2. plain 2-arg startForeground fallback (OEM FGS-policy quirks),
     *  3. log-only last resort — a failed startForeground is survivable, an
     *     exception thrown out of onCreate is not.
     */
    private fun enterForegroundSafely() {
        val notification = try {
            buildNotification()
        } catch (t: Throwable) {
            AppLogEngine.error("FGS", "notification build failed: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            AppLogEngine.error(
                "FGS",
                "typed startForeground failed (${t.javaClass.simpleName}: ${t.message}) — retrying without types"
            )
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (t2: Throwable) {
                AppLogEngine.error("FGS", "startForeground failed entirely: ${t2.javaClass.simpleName}: ${t2.message}")
            }
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val tState = TransportFailoverManager.instance?.currentState
        val tierInfo = TransportFailoverManager.instance?.tierLabel
            ?.takeIf { tState == TransportFailoverManager.State.AUTHENTICATED } ?: ""
        val text = when (tState) {
            TransportFailoverManager.State.AUTHENTICATED ->
                getString(R.string.notif_ws_authenticated)
            TransportFailoverManager.State.AUTH_FAILED ->
                getString(R.string.notif_ws_auth_failed)
            TransportFailoverManager.State.CONNECTING, TransportFailoverManager.State.RECONNECTING, TransportFailoverManager.State.CONNECTED ->
                getString(R.string.notif_ws_connecting)
            else -> getString(R.string.notif_text)
        } + (if (tierInfo.isNotBlank()) " · $tierInfo" else "") +
                " · " + getString(R.string.notif_lan_suffix, HttpServerEngine.port(this))
        return Notification.Builder(this, OmniApp.CHANNEL_BRIDGE)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .build()
    }

    private fun holdWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "omnicompanion:bridge"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            // 12h cap; re-acquired on every onStartCommand and service restart.
            wakeLock?.acquire(12L * 60L * 60L * 1000L)
        } catch (t: Throwable) {
            AppLogEngine.warn("FGS", "Wake lock acquire failed: ${t.message}")
        }
    }

    companion object {
        const val NOTIFICATION_ID = 5001
        const val ACTION_STOP = "com.personal.omnicompanion.STOP"
        const val ACTION_CONNECT_RELAY = "com.personal.omnicompanion.CONNECT_RELAY"
        const val ACTION_DISCONNECT_RELAY = "com.personal.omnicompanion.DISCONNECT_RELAY"

        @Volatile
        var instance: CompanionForegroundService? = null
            private set

        @Volatile
        var startedAtMs: Long = 0L

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, CompanionForegroundService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(
                Intent(ctx, CompanionForegroundService::class.java).setAction(ACTION_STOP)
            )
        }

        fun connectRelay(ctx: Context) {
            ctx.startService(
                Intent(ctx, CompanionForegroundService::class.java).setAction(ACTION_CONNECT_RELAY)
            )
        }

        fun disconnectRelay(ctx: Context) {
            ctx.startService(
                Intent(ctx, CompanionForegroundService::class.java).setAction(ACTION_DISCONNECT_RELAY)
            )
        }
    }
}
