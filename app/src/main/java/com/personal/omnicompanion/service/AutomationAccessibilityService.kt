package com.personal.omnicompanion.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.personal.omnicompanion.core.LogBus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The automation heart of OmniCompanion. Dispatches gestures (tap / swipe),
 * global keys (home / back / recents / notifications) and serializes the active
 * window's UI tree for remote agents.
 */
class AutomationAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        try {
            LogBus.log("Accessibility engine connected")
        } catch (_: Throwable) {
        }
        try {
            super.onServiceConnected()
        } catch (_: Throwable) {
            // v6.1.1: a system-bound service lifecycle call must never crash the process.
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        try {
            LogBus.log("Accessibility engine unbound")
        } catch (_: Throwable) {
        }
        return try {
            super.onUnbind(intent)
        } catch (_: Throwable) {
            true
        }
    }

    override fun onDestroy() {
        instance = null
        try {
            super.onDestroy()
        } catch (_: Throwable) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // We only act on demand; events are not consumed.
    }

    override fun onInterrupt() {
        // no-op
    }

    /** Bumped whenever a dispatched gesture/key/text mutation may change the UI. */
    @Volatile
    private var mutationEpoch: Long = 0L

    /** Dispatch a single tap. Returns true if the gesture was dispatched. */
    fun tap(x: Float, y: Float): Boolean = try {
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_DURATION_MS)
        val dispatched = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(), null, null
        )
        LogBus.log("tap($x, $y) dispatched=$dispatched")
        if (dispatched) mutationEpoch++
        dispatched
    } catch (t: Throwable) {
        LogBus.log("tap failed: ${t.message}")
        false
    }

    /** Press and hold at (x, y) for durationMs (long press). */
    fun longPress(x: Float, y: Float, durationMs: Long): Boolean = try {
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(200L, 60_000L))
        val dispatched = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(), null, null
        )
        LogBus.log("longPress($x, $y, ${durationMs}ms) dispatched=$dispatched")
        if (dispatched) mutationEpoch++
        dispatched
    } catch (t: Throwable) {
        LogBus.log("longPress failed: ${t.message}")
        false
    }

    /** Scroll the active view: direction "up" or "down" (fling-style swipe). */
    fun scroll(direction: String): Boolean = try {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels / 2f
        val fromY = if (direction.equals("up", true)) metrics.heightPixels * 0.70f else metrics.heightPixels * 0.30f
        val toY = if (direction.equals("up", true)) metrics.heightPixels * 0.30f else metrics.heightPixels * 0.70f
        swipe(cx, fromY, cx, toY, 350L)
    } catch (t: Throwable) {
        LogBus.log("scroll failed: ${t.message}")
        false
    }

    /**
     * SILENT screen capture (v2/v3.1 spec) — native AccessibilityService
     * takeScreenshot() on API 30+: zero system popups, zero dialogs, zero
     * toasts. On failure (or pre-R devices) the caller falls back to the
     * privileged Shizuku `screencap -p` pipeline.
     */
    fun captureSilentScreenshot(callback: (android.graphics.Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            LogBus.log("captureSilentScreenshot: API < 30 — caller must use Shizuku fallback")
            callback(null)
            return
        }
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshotResult: ScreenshotResult) {
                        val bitmap = try {
                            val hwBuffer = screenshotResult.hardwareBuffer
                            val bmp = android.graphics.Bitmap.wrapHardwareBuffer(
                                hwBuffer, screenshotResult.colorSpace
                            )?.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                            hwBuffer.close()
                            bmp
                        } catch (t: Throwable) {
                            LogBus.log("screenshot buffer conversion failed: ${t.message}")
                            null
                        }
                        callback(bitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        LogBus.log("takeScreenshot failed (code=$errorCode) — Shizuku fallback advised")
                        callback(null)
                    }
                }
            )
        } catch (t: Throwable) {
            LogBus.log("captureSilentScreenshot error: ${t.javaClass.simpleName}: ${t.message}")
            callback(null)
        }
    }

    /** Dispatch a smooth drag gesture between two points. */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean = try {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val duration = durationMs.coerceIn(50L, 60_000L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val dispatched = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(), null, null
        )
        LogBus.log("swipe($x1,$y1 -> $x2,$y2, ${duration}ms) dispatched=$dispatched")
        if (dispatched) mutationEpoch++
        dispatched
    } catch (t: Throwable) {
        LogBus.log("swipe failed: ${t.message}")
        false
    }

    /** Press a global key: home | back | recents | notifications | quick_settings | power_dialog */
    fun pressKey(key: String): Boolean = try {
        val action = when (key.lowercase()) {
            "home", "home_screen" -> GLOBAL_ACTION_HOME
            "back" -> GLOBAL_ACTION_BACK
            "recents", "recent_apps", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification_shade", "open_notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power_dialog", "power" -> GLOBAL_ACTION_POWER_DIALOG
            else -> -1
        }
        if (action == -1) {
            LogBus.log("pressKey: unknown key '$key'")
            false
        } else {
            val ok = performGlobalAction(action)
            if (ok) mutationEpoch++
            LogBus.log("pressKey($key) ok=$ok")
            ok
        }
    } catch (t: Throwable) {
        LogBus.log("pressKey failed: ${t.message}")
        false
    }

    /**
     * Type text into the active editable field via ACTION_SET_TEXT.
     *
     * Locates the focused editable node first (findFocus FOCUS_INPUT), falling
     * back to a bounded traversal of the active window for any editable node,
     * then performs ACTION_SET_TEXT with ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE.
     * Returns false when no editable target exists — the server layer then
     * falls back to the IME (typeText) or privileged shell input.
     */
    fun inputText(text: String): Boolean {
        val target = findEditableNode()
        if (target == null) {
            LogBus.log("inputText: no editable node in active window — IME/shell fallback advised")
            return false
        }
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return try {
            val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
            if (ok) mutationEpoch++
            LogBus.log("inputText(${text.length} chars) ok=$ok")
            ok
        } catch (t: Throwable) {
            LogBus.log("inputText failed: ${t.message}")
            false
        }
    }

    /** Focused editable node, else the first editable node in the active window. */
    private fun findEditableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && isEditableNode(focused)) return focused
        return findEditableRecursive(root, 0)
    }

    private fun isEditableNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        val cls = node.className?.toString() ?: return false
        return cls.contains("EditText")
    }

    private fun findEditableRecursive(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        if (isEditableNode(node)) return node
        for (i in 0 until node.childCount) {
            try {
                node.getChild(i)?.let { child ->
                    findEditableRecursive(child, depth + 1)?.let { return it }
                }
            } catch (_: Throwable) {
                // detached child, skip
            }
        }
        return null
    }

    /** Recursively serialize the active window's node tree (capped for safety). */
    @Suppress("DEPRECATION")
    fun dumpRoot(): JsonObject? {
        val root = rootInActiveWindow ?: return null
        val budget = intArrayOf(MAX_NODES)
        val node = nodeToJson(root, 0, budget) ?: return null
        return buildJsonObject {
            put("ok", true)
            put("package", root.packageName?.toString() ?: "")
            put("node", node)
        }
    }

    @Suppress("DEPRECATION")
    private fun nodeToJson(node: AccessibilityNodeInfo, depth: Int, budget: IntArray): JsonObject? {
        if (depth > MAX_DEPTH || budget[0] <= 0) return null
        budget[0]--

        val rect = Rect()
        node.getBoundsInScreen(rect)

        val children = buildJsonArray {
            for (i in 0 until node.childCount) {
                try {
                    node.getChild(i)?.let { child ->
                        nodeToJson(child, depth + 1, budget)?.let { add(it) }
                    }
                } catch (_: Throwable) {
                    // detached child, skip
                }
            }
        }

        return buildJsonObject {
            put("text", node.text?.toString() ?: "")
            put("desc", node.contentDescription?.toString() ?: "")
            put("id", node.viewIdResourceName ?: "")
            put("class", node.className?.toString() ?: "")
            put("bounds", "${rect.left},${rect.top},${rect.right},${rect.bottom}")
            put("clickable", node.isClickable)
            put("scrollable", node.isScrollable)
            put("enabled", node.isEnabled)
            put("focusable", node.isFocusable)
            put("focused", node.isFocused)
            put("checked", if (node.isCheckable) node.isChecked else null)
            put("password", node.isPassword)
            put("child_count", node.childCount)
            put("children", children)
        }
    }

    /**
     * Band-filtered visible texts (node centers within 6%-92% of screen
     * height — drops status/nav chrome) plus the current mutation epoch.
     */
    fun flatTexts(): Pair<Long, List<String>> {
        val epoch = mutationEpoch
        val root = try { rootInActiveWindow } catch (_: Throwable) { null }
            ?: return epoch to emptyList()
        val h = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val topY = h * 0.06f
        val bottomY = h * 0.92f
        val out = LinkedHashSet<String>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH) return
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if ((r.top + r.bottom) / 2f in topY..bottomY) out.add(t)
            }
            for (i in 0 until node.childCount) {
                try { node.getChild(i)?.let { walk(it, depth + 1) } } catch (_: Throwable) { }
            }
        }
        try { walk(root, 0) } catch (_: Throwable) { }
        return epoch to out.toList()
    }

    /**
     * Poll [flatTexts] every 250ms until two consecutive samples agree
     * (texts + epoch) or [timeoutMs] elapses. Returns (epoch, texts, stable).
     */
    fun observeStable(timeoutMs: Long = 4000L): Triple<Long, List<String>, Boolean> {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        var (epoch, texts) = flatTexts()
        var stable = false
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(250L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            val (e2, t2) = flatTexts()
            stable = e2 == epoch && t2 == texts
            epoch = e2
            texts = t2
            if (stable) break
        }
        return Triple(epoch, texts, stable)
    }

    /** Text of the focused editable node, "" if focused-but-empty, null if none. */
    fun focusedText(): String? {
        val root = try { rootInActiveWindow } catch (_: Throwable) { null } ?: return null
        fun walk(node: AccessibilityNodeInfo, depth: Int): String? {
            if (depth > MAX_DEPTH) return null
            if (node.isFocused && isEditableNode(node)) return node.text?.toString() ?: ""
            for (i in 0 until node.childCount) {
                try {
                    node.getChild(i)?.let { child -> walk(child, depth + 1)?.let { return it } }
                } catch (_: Throwable) { }
            }
            return null
        }
        return try { walk(root, 0) } catch (_: Throwable) { null }
    }

    companion object {
        private const val TAP_DURATION_MS = 60L
        private const val MAX_DEPTH = 30
        private const val MAX_NODES = 2000

        @Volatile
        var instance: AutomationAccessibilityService? = null
            private set

        fun connected(): Boolean = instance != null
    }
}
