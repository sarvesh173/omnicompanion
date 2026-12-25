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
    @Volatile var activeConnection: android.telecom.Connection? = null

    fun start(ctx: Context, callerName: String, callerNumber: String, audioPathRel: String, durationMs: Long): JSONObject {
        val audio = ctx.filesDir.resolve(audioPathRel)
        if (!audio.exists() || !audio.isFile) {
            return JSONObject().put("ok", false).put("error", "audio file missing: $audioPathRel")
        }
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return JSONObject().put("ok", false).put("error", "TelecomManager unavailable")
        val comp = ComponentName(ctx.packageName, "com.personal.omnicompanion.service.FakeCallService")
        val handle = PhoneAccountHandle(comp, "omni_fake_call")
        val account = PhoneAccount.builder(handle, "OmniCompanion")
            .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
            .build()
        return try {
            tm.registerPhoneAccount(account)
            val extras = Bundle().apply {
                putString("name", callerName)
                putString("number", callerNumber)
                putString("audio", audioPathRel)
                putLong("duration", durationMs)
            }
            tm.addNewIncomingCall(handle, extras)
            JSONObject().put("ok", true).put("note", "simulated incoming call on this device only - no network call placed")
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