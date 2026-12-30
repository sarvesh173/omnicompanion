package com.personal.omnicompanion.core

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import org.json.JSONObject

object FakeCall {

    const val EXTRA_FAKE_CALLER_NAME = "extra_fake_caller_name"
    const val EXTRA_FAKE_CALLER_NUMBER = "extra_fake_caller_number"
    const val EXTRA_AUDIO_REL = "extra_audio_rel"
    const val EXTRA_DURATION_MS = "extra_duration_ms"
    const val ACCOUNT_ID = "omni_fake_call_provider"

    @Volatile var activeConnection: android.telecom.Connection? = null

    fun start(ctx: Context, callerName: String, callerNumber: String, audioPathRel: String, durationMs: Long): JSONObject {
        val audio = ctx.filesDir.resolve(audioPathRel)
        if (!audio.exists() || !audio.isFile) {
            return JSONObject().put("ok", false).put("error", "audio file missing: $audioPathRel")
        }
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return JSONObject().put("ok", false).put("error", "TelecomManager unavailable")
        val comp = ComponentName(ctx.packageName, "com.personal.omnicompanion.service.FakeCallService")
        val handle = PhoneAccountHandle(comp, ACCOUNT_ID)
        val account = PhoneAccount.Builder(handle, "OmniCompanion")
            .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
            .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
            .build()
        return try {
            tm.registerPhoneAccount(account)
            val normalized = callerNumber.trim()
            val incomingExtras = Bundle().apply {
                putString(EXTRA_FAKE_CALLER_NAME, callerName.trim())
                putString(EXTRA_FAKE_CALLER_NUMBER, normalized)
                putString(EXTRA_AUDIO_REL, audioPathRel)
                putLong(EXTRA_DURATION_MS, durationMs.coerceIn(3000L, 600000L))
            }
            val extras = Bundle().apply {
                putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                    Uri.fromParts(PhoneAccount.SCHEME_TEL, normalized, null))
                putBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, incomingExtras)
            }
            tm.addNewIncomingCall(handle, extras)
            JSONObject().put("ok", true).put("note",
                "simulated incoming call via system dialer (no network call placed)")
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    fun end(): JSONObject {
        val c = activeConnection
        return try {
            c?.setDisconnected(android.telecom.DisconnectCause(android.telecom.DisconnectCause.LOCAL))
            c?.destroy()
            activeConnection = null
            JSONObject().put("ok", true)
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", "${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
