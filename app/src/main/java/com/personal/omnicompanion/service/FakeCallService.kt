package com.personal.omnicompanion.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.personal.omnicompanion.core.FakeCall
import java.io.File

class FakeCallService : ConnectionService() {

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle,
        request: ConnectionRequest
    ): Connection {
        val extras = request.extras?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)
        val number = request.address?.schemeSpecificPart
            ?: extras?.getString(FakeCall.EXTRA_FAKE_CALLER_NUMBER)
            ?: ""
        val name = extras?.getString(FakeCall.EXTRA_FAKE_CALLER_NAME).orEmpty()
        val audioRel = extras?.getString(FakeCall.EXTRA_AUDIO_REL).orEmpty()
        val durationMs = extras?.getLong(FakeCall.EXTRA_DURATION_MS, 30000L) ?: 30000L
        val ringTimeoutSec = (durationMs / 1000L).toInt().coerceAtLeast(0)
        return FakeCallConnection(applicationContext, name, number, audioRel, durationMs, ringTimeoutSec)
    }

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) { }

    inner class FakeCallConnection(
        private val appCtx: Context,
        private val callerName: String,
        private val callerNumber: String,
        private val audioRel: String,
        private val durationMs: Long,
        ringTimeoutSec: Int
    ) : Connection() {

        private var player: MediaPlayer? = null
        private val handler = Handler(Looper.getMainLooper())
        private var wasAnswered = false
        private val ringTimeoutRunnable = Runnable {
            if (!wasAnswered) disconnectWithCause(DisconnectCause(DisconnectCause.MISSED))
        }

        init {
            FakeCall.activeConnection = this
            setConnectionCapabilities(CAPABILITY_MUTE)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                setAudioModeIsVoip(true)
            }
            val displayName = callerName.ifBlank { callerNumber }
            if (callerNumber.isNotBlank()) {
                setAddress(Uri.parse("tel:$callerNumber"), TelecomManager.PRESENTATION_ALLOWED)
            }
            setCallerDisplayName(displayName, TelecomManager.PRESENTATION_ALLOWED)
            setInitializing()
            setRinging()
            if (ringTimeoutSec > 0) {
                handler.postDelayed(ringTimeoutRunnable, ringTimeoutSec * 1000L)
            }
        }

        override fun onAnswer() {
            cancelRingTimeout()
            wasAnswered = true
            setActive()
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            runCatching { am?.mode = AudioManager.MODE_IN_COMMUNICATION }
            runCatching { am?.isSpeakerphoneOn = true }
            startVoicePlayback()
            handler.postDelayed({ disconnectWithCause(DisconnectCause(DisconnectCause.LOCAL)) }, durationMs)
        }

        override fun onReject() {
            cancelRingTimeout()
            disconnectWithCause(DisconnectCause(DisconnectCause.REJECTED))
        }

        override fun onDisconnect() {
            cancelRingTimeout()
            disconnectWithCause(DisconnectCause(DisconnectCause.LOCAL))
        }

        override fun onAbort() {
            cancelRingTimeout()
            disconnectWithCause(DisconnectCause(DisconnectCause.CANCELED))
        }

        private fun cancelRingTimeout() {
            handler.removeCallbacks(ringTimeoutRunnable)
        }

        private fun disconnectWithCause(cause: DisconnectCause) {
            try { player?.stop() } catch (_: Throwable) { }
            try { player?.release() } catch (_: Throwable) { }
            player = null
            handler.removeCallbacksAndMessages(null)
            try { setDisconnected(cause) } catch (_: Throwable) { }
            try { destroy() } catch (_: Throwable) { }
            if (FakeCall.activeConnection === this) FakeCall.activeConnection = null
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            runCatching { am?.mode = AudioManager.MODE_NORMAL }
            runCatching { am?.isSpeakerphoneOn = false }
        }

        private fun startVoicePlayback() {
            val f = File(appCtx.filesDir, audioRel)
            if (!f.isFile) return
            try {
                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(f.absolutePath)
                    isLooping = true
                    prepare()
                    start()
                }
            } catch (_: Throwable) { }
        }
    }
}
