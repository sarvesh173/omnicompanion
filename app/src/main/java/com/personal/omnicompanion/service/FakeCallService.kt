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
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import android.telecom.ConnectionService
import android.telecom.PhoneAccountHandle
import com.personal.omnicompanion.core.FakeCall
import java.io.File

class FakeCallService : ConnectionService() {
    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val extras = request?.extras ?: Bundle()
        val name = extras.getString("name") ?: "Unknown"
        val number = extras.getString("number") ?: ""
        val audioRel = extras.getString("audio") ?: ""
        val duration = extras.getLong("duration", 30000L)
        val conn = FakeCallConnection(applicationContext, name, number, audioRel, duration)
        FakeCall.activeConnection = conn
        return conn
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
        private val durationMs: Long
    ) : Connection() {
        private var player: MediaPlayer? = null
        private val handler = Handler(Looper.getMainLooper())

        init {
            connectionProperties = PROPERTY_SELF_MANAGED
            setCallerDisplayName(callerName, TelecomManager.PRESENTATION_ALLOWED)
            if (callerNumber.isNotBlank()) {
                setAddress(Uri.parse("tel:$callerNumber"), TelecomManager.PRESENTATION_ALLOWED)
            }
            setActive()
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.mode = AudioManager.MODE_IN_CALL
            try { am?.isSpeakerphoneOn = true } catch (_: Throwable) { }
            try {
                val f = File(appCtx.filesDir, audioRel)
                player = MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                    setDataSource(f.absolutePath)
                    prepare()
                    start()
                }
            } catch (_: Throwable) { }
            handler.postDelayed({
                try {
                    setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                } catch (_: Throwable) { }
                cleanup()
            }, durationMs)
        }

        override fun onDisconnect() {
            cleanup()
            super.onDisconnect()
        }

        override fun onAbort() {
            cleanup()
            super.onAbort()
        }

        private fun cleanup() {
            try { player?.stop() } catch (_: Throwable) { }
            try { player?.release() } catch (_: Throwable) { }
            player = null
            handler.removeCallbacksAndMessages(null)
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            try { am?.mode = AudioManager.MODE_NORMAL } catch (_: Throwable) { }
        }
    }
}