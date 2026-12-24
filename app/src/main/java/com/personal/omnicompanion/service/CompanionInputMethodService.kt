package com.personal.omnicompanion.service

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputConnection
import com.personal.omnicompanion.core.AppLogEngine

/**
 * Invisible Companion IME (v5.0 reference design).
 *
 * Renders NO soft-keyboard UI: [onCreateInputView] returns a blank view and the
 * evaluated fullscreen / input-view-shown flags always return false, so nothing
 * is ever painted on screen. The IME exists purely as a privileged
 * text-injection endpoint — once the user selects it as the default input
 * method, the embedded server drives [typeText] / [sendKeyCode] /
 * [performEditorAction] through [currentInputConnection].
 */
class CompanionInputMethodService : InputMethodService() {

    override fun onCreate() {
        instance = this
        try {
            AppLogEngine.info("IME", "CompanionInputMethodService created — invisible keyboard endpoint live")
        } catch (_: Throwable) {
        }
        try {
            super.onCreate()
        } catch (_: Throwable) {
            // v6.1.1: never let lifecycle bookkeeping crash the whole process.
        }
    }

    override fun onDestroy() {
        instance = null
        try {
            AppLogEngine.info("IME", "CompanionInputMethodService destroyed")
        } catch (_: Throwable) {
        }
        try {
            super.onDestroy()
        } catch (_: Throwable) {
        }
    }

    /** Blank view — no soft keyboard chrome is ever shown. */
    override fun onCreateInputView(): View = View(this)

    /** Commit text into the focused editor. True if the text was committed. */
    fun typeText(text: String): Boolean {
        val ic: InputConnection? = currentInputConnection
        if (ic == null) {
            AppLogEngine.warn("IME", "typeText: no InputConnection (editor not focused / IME not selected)")
            return false
        }
        return try {
            val committed = ic.commitText(text, 1)
            if (committed) {
                AppLogEngine.info("IME", "typeText committed ${text.length} chars")
            } else {
                AppLogEngine.warn("IME", "typeText commit rejected by the editor")
            }
            committed
        } catch (t: Throwable) {
            AppLogEngine.warn("IME", "typeText failed: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    /** Send a raw key code (ACTION_DOWN + ACTION_UP) through the InputConnection. */
    fun sendKeyCode(keyCode: Int): Boolean {
        val ic: InputConnection? = currentInputConnection
        if (ic == null) {
            AppLogEngine.warn("IME", "sendKeyCode($keyCode): no InputConnection")
            return false
        }
        return try {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true
        } catch (t: Throwable) {
            AppLogEngine.warn("IME", "sendKeyCode failed: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    /** Perform an editor action (IME_ACTION_GO / SEND / SEARCH / DONE / NEXT / NONE). */
    fun performEditorAction(action: Int): Boolean {
        val ic: InputConnection? = currentInputConnection
        if (ic == null) {
            AppLogEngine.warn("IME", "performEditorAction($action): no InputConnection")
            return false
        }
        return try {
            ic.performEditorAction(action)
        } catch (t: Throwable) {
            AppLogEngine.warn("IME", "performEditorAction failed: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    /** Never fullscreen. */
    override fun onEvaluateFullscreenMode(): Boolean = false

    /** Never show the input view — this IME is invisible by design. */
    override fun onEvaluateInputViewShown(): Boolean = false

    companion object {
        private const val PACKAGE_ID = "com.personal.omnicompanion"

        @Volatile
        var instance: CompanionInputMethodService? = null
            private set

        fun connected(): Boolean = instance != null

        /**
         * True when this IME is the system default input method, or at least
         * present in the enabled input methods list (selectable by the user).
         */
        fun enabled(context: Context): Boolean = try { enabledInner(context) } catch (_: Throwable) { instance != null }

        private fun enabledInner(context: Context): Boolean {
            val resolver = context.contentResolver
            val defaultIme = Settings.Secure.getString(resolver, "default_input_method")
            if (defaultIme != null && defaultIme.contains(PACKAGE_ID)) return true
            val enabledImes = Settings.Secure.getString(resolver, "enabled_input_methods")
            return enabledImes != null && enabledImes.contains(PACKAGE_ID)
        }
    }
}
