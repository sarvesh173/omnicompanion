package com.personal.omnicompanion.service

import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.personal.omnicompanion.core.LogBus
import kotlinx.serialization.Serializable

/**
 * Streams device notifications into an in-memory ring buffer that is exposed
 * via GET /api/notifications once the user grants notification access.
 */
class NotificationStreamService : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
        try {
            refreshCache(activeNotifications)
            LogBus.log("Notification listener connected (${activeNotifications.size} active)")
        } catch (t: Throwable) {
            // v6.1.1: some OEMs tear the binding down mid-callback; survive it.
            LogBus.log("Notification listener connected, but cache refresh failed: ${t.message}")
        }
        try {
            super.onListenerConnected()
        } catch (_: Throwable) {
        }
    }

    override fun onListenerDisconnected() {
        instance = null
        LogBus.log("Notification listener disconnected")
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val extras = sbn.notification?.extras ?: return
        val item = NotifItem(
            packageName = sbn.packageName ?: "",
            key = sbn.key ?: "",
            title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: "",
            text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString() ?: "",
            bigText = extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString() ?: "",
            postTime = sbn.postTime
        )
        push(item)
    }

    private fun refreshCache(active: Array<StatusBarNotification>) {
        synchronized(buffer) {
            buffer.clear()
            active.sortedByDescending { it.postTime }.forEach { sbn ->
                onNotificationPosted(sbn)
            }
        }
    }

    /** Cancel every visible notification (MCP dismiss_all_notifications). */
    fun dismissAll() {
        // cancelAllNotifications() needs API 18+; the >= 21 guard is always
        // satisfied on this minSdk 28 build.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cancelAllNotifications()
            LogBus.log("dismissAll() — every visible notification cancelled")
        }
    }

    /** Cancel a single notification by its StatusBarNotification key. */
    fun dismiss(key: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            cancelNotification(key)
            LogBus.log("dismiss('$key') cancelled")
        }
    }

    companion object {
        @Volatile
        private var instance: NotificationStreamService? = null

        private val buffer = ArrayDeque<NotifItem>()
        private const val CAPACITY = 100

        fun connected(): Boolean = instance != null

        fun snapshot(): List<NotifItem> = synchronized(buffer) { buffer.toList() }

        /** Instance-guarded dismissAll — false when the listener is not connected. */
        fun dismissAllSafe(): Boolean {
            val svc = instance ?: return false
            svc.dismissAll()
            return true
        }

        /** Instance-guarded single-key dismiss — false when the listener is not connected. */
        fun dismissSafe(key: String): Boolean {
            val svc = instance ?: return false
            svc.dismiss(key)
            return true
        }

        /** Dismiss one notification by key (MCP notifications_dismiss) — false when offline. */
        fun dismiss(key: String): Boolean {
            val svc = instance ?: return false
            return try {
                svc.dismiss(key)
                true
            } catch (_: Throwable) {
                false
            }
        }

        /** Dismiss all visible notifications, returning how many were cached (MCP notifications_clear_all). */
        fun dismissAll(): Int {
            val svc = instance ?: return -1
            val n = synchronized(buffer) { buffer.size }
            svc.dismissAll()
            return n
        }

        private fun push(item: NotifItem) {
            synchronized(buffer) {
                buffer.addFirst(item)
                while (buffer.size > CAPACITY) buffer.removeLast()
            }
        }
    }
}

@Serializable
data class NotifItem(
    val packageName: String,
    val key: String,
    val title: String,
    val text: String,
    val bigText: String,
    val postTime: Long
)
