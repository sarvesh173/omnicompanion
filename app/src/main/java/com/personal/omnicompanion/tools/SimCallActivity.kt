package com.personal.omnicompanion.tools

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.personal.omnicompanion.core.FakeCall
import org.json.JSONObject
import java.io.File

/** Full-screen HTML-animated simulated incoming call: answer, decline, audio playback. */
class SimCallActivity : Activity() {

    companion object {
        @Volatile var active: SimCallActivity? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var player: MediaPlayer? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioRel = ""
    private var answered = false
    private var muted = false
    private var speaker = true
    private var startSec = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (answered) web?.evaluateJavascript(
                "window.SIM_CALL_TICK(${System.currentTimeMillis() / 1000 - startSec})", null
            )
            handler.postDelayed(this, 1000)
        }
    }

    private val autoEnd = Runnable { finishCall() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        active = this
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km?.isKeyguardLocked == true) {
            try { km.requestDismissKeyguard(this, null) } catch (_: Throwable) { }
        }
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmniCompanion:SimCall")?.apply {
            acquire(10 * 60 * 1000L)
        }

        val name = intent.getStringExtra("name") ?: "Unknown"
        val number = intent.getStringExtra("number") ?: ""
        audioRel = intent.getStringExtra("audio") ?: ""
        val durationMs = intent.getLongExtra("duration_ms", 45000L).coerceIn(5000L, 600000L)

        val w = WebView(this)
        w.setBackgroundColor(Color.TRANSPARENT)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.setSupportZoom(false)
        w.settings.builtInZoomControls = false
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        w.addJavascriptInterface(Bridge(), "SimBridge")
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (answered) view?.evaluateJavascript("window.SIM_CALL_ACCEPT()", null)
            }
        }
        web = w
        setContentView(w)
        val html = assets.open("simcall.html").bufferedReader().use { it.readText() }
            .replace("__NAME__", esc(name))
            .replace("__NUMBER__", esc(number.ifBlank { "Unknown number" }))
        w.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)

        startRinging()
        handler.postDelayed(autoEnd, durationMs)
    }

    private fun esc(s: String): String = JSONObject().put("v", s).getString("v")
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private fun startRinging() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            if (uri != null) {
                ringtone = RingtoneManager.getRingtone(this, uri)?.apply {
                    audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    isLooping = true
                    play()
                }
            }
        } catch (_: Throwable) { }
        try {
            vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 450, 700, 450), 0))
        } catch (_: Throwable) { }
    }

    private fun stopRinging() {
        try { ringtone?.stop() } catch (_: Throwable) { }
        ringtone = null
        try { vibrator?.cancel() } catch (_: Throwable) { }
        vibrator = null
    }

    private fun playCallAudio() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        try { am?.mode = AudioManager.MODE_IN_CALL } catch (_: Throwable) { }
        try { am?.isSpeakerphoneOn = speaker } catch (_: Throwable) { }
        val path = File(filesDir, audioRel).absolutePath
        if (!File(path).isFile) return
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(path)
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Throwable) { }
    }

    private fun accept() {
        if (answered) return
        answered = true
        startSec = System.currentTimeMillis() / 1000
        stopRinging()
        playCallAudio()
        try { FakeCall.activeConnection?.setActive() } catch (_: Throwable) { }
        web?.evaluateJavascript("window.SIM_CALL_ACCEPT()", null)
        handler.post(tick)
    }

    private fun finishCall() {
        stopRinging()
        try { player?.stop() } catch (_: Throwable) { }
        try { player?.release() } catch (_: Throwable) { }
        player = null
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.mode = AudioManager.MODE_NORMAL
            am?.isSpeakerphoneOn = false
        } catch (_: Throwable) { }
        FakeCall.end()
        handler.removeCallbacksAndMessages(null)
        if (active === this) active = null
        finish()
    }

    override fun onDestroy() {
        stopRinging()
        try { player?.release() } catch (_: Throwable) { }
        player = null
        try { wakeLock?.release() } catch (_: Throwable) { }
        if (active === this) active = null
        super.onDestroy()
    }

    inner class Bridge {
        @JavascriptInterface fun accept() { handler.post { this@SimCallActivity.accept() } }
        @JavascriptInterface fun decline() { handler.post { finishCall() } }
        @JavascriptInterface fun end() { handler.post { finishCall() } }
        @JavascriptInterface fun mute() {
            handler.post {
                muted = !muted
                player?.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f)
                web?.evaluateJavascript("window.SIM_CALL_TOGGLE('mute',$muted)", null)
            }
        }
        @JavascriptInterface fun speaker() {
            handler.post {
                speaker = !speaker
                try {
                    (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isSpeakerphoneOn = speaker
                } catch (_: Throwable) { }
                web?.evaluateJavascript("window.SIM_CALL_TOGGLE('speaker',$speaker)", null)
            }
        }
    }
}
