package com.personal.omnicompanion.core

import org.json.JSONArray
import org.json.JSONObject

/** LSPosed (zygisk_lsposed) detection over root; read-only, never throws. */
object LsposedBridge {

    fun status(): JSONObject {
        val out = JSONObject()
        val r = try {
            RootBridge.exec(
                "cat /data/adb/modules/zygisk_lsposed/module.prop 2>/dev/null; echo --LS--; " +
                    "ls /data/adb/modules 2>/dev/null; echo --PD--; " +
                    "ls -d /data/adb/lspd 2>/dev/null >/dev/null && echo yes || echo no",
                4000
            )
        } catch (_: Throwable) {
            null
        }
        if (r == null || r.exitCode < 0) {
            out.put("installed", false)
            return out
        }
        val parts = r.stdout.split("--LS--")
        val prop = parts.getOrNull(0) ?: ""
        val rest = (parts.getOrNull(1) ?: "").split("--PD--")
        val mods = (rest.getOrNull(0) ?: "").lines().map { it.trim() }.filter { it.isNotBlank() }
        val daemon = (rest.getOrNull(1) ?: "").trim().startsWith("yes")
        var version: String? = null
        var code = 0
        for (line in prop.lines()) {
            val t = line.trim()
            if (t.startsWith("version=")) version = t.substringAfter("=").trim()
            if (t.startsWith("versionCode=")) code = t.substringAfter("=").trim().toIntOrNull() ?: 0
        }
        out.put("installed", version != null || mods.contains("zygisk_lsposed"))
        out.put("version", version ?: JSONObject.NULL)
        out.put("version_code", code)
        out.put("daemon", daemon)
        out.put("modules", JSONArray(mods))
        return out
    }

    fun brief(): String? = try {
        val s = status()
        if (!s.optBoolean("installed")) null
        else "LSPosed " + (if (s.isNull("version")) "" else s.optString("version"))
    } catch (_: Throwable) {
        null
    }
}
