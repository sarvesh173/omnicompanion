package com.personal.omnicompanion.server

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import com.personal.omnicompanion.core.AppLogEngine
import com.personal.omnicompanion.core.ShizukuBridge
import com.personal.omnicompanion.service.AutomationAccessibilityService
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * SILENT screenshot pipeline (v2/v3.1 spec) — MediaProjection is completely
 * eliminated so there are ZERO system popups, consent dialogs or toasts.
 *
 *  1. Primary (API 30+): the AccessibilityService's native takeScreenshot().
 *  2. Fallback: privileged `screencap -p` through the Shizuku shell bridge —
 *     zero dialogs, zero toasts.
 *
 * Produces compressed PNG (default) or WebP payloads, downscaled to stay
 * agent/transport-friendly.
 */
object ScreenshotManager {

    data class CaptureResult(
        val bytes: ByteArray,
        val mime: String,
        val width: Int,
        val height: Int
    )

    /** Downscale cap so payloads stay transport-friendly. */
    private const val DEFAULT_MAX_DIMENSION = 1440

    /** Rate limiter: the a11y takeScreenshot API allows ~1 call/second. */
    @Volatile
    private var lastA11yCaptureAt = 0L

    /** True when at least one silent capture path is currently usable. */
    fun available(): Boolean =
        (Build.VERSION.SDK_INT >= 30 && AutomationAccessibilityService.connected()) ||
                ShizukuBridge.permissionGranted()

    /**
     * Blocking capture for server/WS threads. Never touches MediaProjection,
     * never shows any UI. Returns null when no silent path is available.
     *
     * @param format "png" (default) or "webp" (much smaller payloads)
     * @param maxDimension longest-edge pixel cap before compression
     */
    fun captureBlocking(
        format: String = "png",
        maxDimension: Int = DEFAULT_MAX_DIMENSION,
        timeoutMs: Long = 6000L
    ): CaptureResult? {

        // ---- Rate limit guard for the a11y API (errors if called too fast) ----
        val sinceLast = SystemClock.elapsedRealtime() - lastA11yCaptureAt
        if (Build.VERSION.SDK_INT >= 30 && sinceLast in 0 until 1050) {
            try {
                Thread.sleep(1050 - sinceLast)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        // ---- Primary: native Accessibility takeScreenshot (API 30+) ----
        if (Build.VERSION.SDK_INT >= 30) {
            val a11y = AutomationAccessibilityService.instance
            if (a11y != null) {
                val latch = CountDownLatch(1)
                var bitmap: Bitmap? = null   // happens-before established by the latch
                lastA11yCaptureAt = SystemClock.elapsedRealtime()
                a11y.captureSilentScreenshot { bm ->
                    bitmap = bm
                    latch.countDown()
                }
                if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    val bm = bitmap
                    if (bm != null) {
                        val result = compress(bm, format, maxDimension)
                        if (result != null) {
                            AppLogEngine.info(
                                "SHOT",
                                "Silent capture (a11y native): ${result.width}x${result.height} " +
                                        "${result.mime} ${result.bytes.size / 1024}KB"
                            )
                            return result
                        }
                    }
                }
                AppLogEngine.warn("SHOT", "a11y takeScreenshot failed — trying Shizuku fallback")
            }
        }

        // ---- Fallback: Shizuku privileged screencap -p ----
        if (ShizukuBridge.permissionGranted()) {
            val png = ShizukuBridge.execBytes("screencap -p")
            if (png != null && png.size > 100) {
                val result = reencode(png, format, maxDimension)
                if (result != null) {
                    AppLogEngine.info(
                        "SHOT",
                        "Silent capture (Shizuku screencap): ${result.width}x${result.height} " +
                                "${result.mime} ${result.bytes.size / 1024}KB"
                    )
                    return result
                }
                // PNG bytes are already valid — serve them untouched.
                return CaptureResult(png, "image/png", -1, -1).also {
                    AppLogEngine.info("SHOT", "Silent capture (Shizuku screencap): raw PNG ${png.size / 1024}KB")
                }
            }
        }

        AppLogEngine.warn(
            "SHOT",
            "No silent capture path available — enable the Accessibility service or start Shizuku"
        )
        return null
    }

    // ------------------------------------------------------------------ //
    // Compression helpers
    // ------------------------------------------------------------------ //

    private fun compress(src: Bitmap, format: String, maxDimension: Int): CaptureResult? = try {
        val scaled = downscale(src, maxDimension)
        val out = ByteArrayOutputStream()
        val (compressFormat, mime) = when (format.lowercase()) {
            "webp" -> if (Build.VERSION.SDK_INT >= 30)
                Bitmap.CompressFormat.WEBP_LOSSY to "image/webp"
            else
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP to "image/webp"
            else -> Bitmap.CompressFormat.PNG to "image/png"
        }
        val quality = if (compressFormat == Bitmap.CompressFormat.PNG) 100 else 80
        scaled.compress(compressFormat, quality, out)
        val result = CaptureResult(out.toByteArray(), mime, scaled.width, scaled.height)
        if (scaled !== src) scaled.recycle()
        result
    } catch (t: Throwable) {
        AppLogEngine.warn("SHOT", "compress failed: ${t.message}")
        null
    }

    private fun reencode(pngBytes: ByteArray, format: String, maxDimension: Int): CaptureResult? = try {
        val src = BitmapFactoryDecode(pngBytes) ?: return null
        compress(src, format, maxDimension)?.also { src.recycle() }
    } catch (_: Throwable) {
        null
    }

    private fun BitmapFactoryDecode(bytes: ByteArray): Bitmap? =
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    private fun downscale(src: Bitmap, maxDimension: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxDimension) return src
        val scale = maxDimension.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }
}
