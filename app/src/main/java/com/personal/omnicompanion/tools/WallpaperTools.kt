package com.personal.omnicompanion.tools

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.personal.omnicompanion.core.LogBus
import org.json.JSONObject
import java.io.File

/**
 * v6.5.0 — wallpaper tool (MCP wallpaper_set) — the "backup" capability the
 * user asked for: agent can push any image the app can read and set it as
 * the system and/or lock wallpaper.
 *
 * Permission: SET_WALLPAPER (normal, declared).
 * Sources: absolute file path (app holds MANAGE_EXTERNAL_STORAGE) or any
 * content:// URI readable by the app.
 */
object WallpaperTools {

    /** target: "system" | "lock" | "both" (default both). */
    fun set(ctx: Context, path: String, target: String): JSONObject {
        if (path.isBlank() || !path.startsWith("/") && !path.startsWith("content://")) {
            return JSONObject()
                .put("ok", false)
                .put("error", "path must be an absolute file path or a content:// URI")
        }
        val wm = ctx.getSystemService(Context.WALLPAPER_SERVICE) as WallpaperManager

        val bitmap: Bitmap? = runCatching {
            if (path.startsWith("content://")) {
                val pfd: ParcelFileDescriptor? = ctx.contentResolver.openFileDescriptor(
                    Uri.parse(path), "r"
                )
                pfd?.use { BitmapFactory.decodeFileDescriptor(it.fileDescriptor) }
            } else {
                val f = File(path)
                if (!f.exists() || !f.isFile) null else BitmapFactory.decodeFile(f.absolutePath)
            }
        }.getOrNull()

        if (bitmap == null) {
            return JSONObject()
                .put("ok", false)
                .put("error", "could not decode an image at '$path'")
        }

        val result = runCatching {
            val flags = when (target) {
                "system" -> if (Build.VERSION.SDK_INT >= 30) WallpaperManager.FLAG_SYSTEM else 0
                "lock" -> if (Build.VERSION.SDK_INT >= 30) WallpaperManager.FLAG_LOCK else {
                    return@runCatching "ERROR: lock-only wallpaper needs Android 11+"
                }
                else -> if (Build.VERSION.SDK_INT >= 30) {
                    WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                } else 0
            }
            if (Build.VERSION.SDK_INT >= 30) {
                wm.setBitmap(bitmap, null, true, flags)
            } else {
                wm.setBitmap(bitmap) // pre-30: system wallpaper only
            }
            "OK"
        }.getOrElse { "ERROR: ${it.javaClass.simpleName}: ${it.message}" }

        val ok = result == "OK"
        if (ok) {
            LogBus.log("WallpaperTools: set wallpaper from '$path' → $target")
        }
        return if (ok) {
            JSONObject()
                .put("ok", true)
                .put("target", target)
                .put("source", path)
                .put("width", bitmap.width)
                .put("height", bitmap.height)
        } else {
            JSONObject().put("ok", false).put("error", result.removePrefix("ERROR: "))
        }
    }
}
