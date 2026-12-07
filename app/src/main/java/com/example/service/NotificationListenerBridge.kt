package com.example.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.network.agent.CompanionConnectionService
import org.json.JSONObject

class NotificationListenerBridge : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val packageName = sbn.packageName ?: return
        if (packageName == applicationContext.packageName) return // Ignore self

        if (!NotificationAppAccessManager.isAppEnabled(applicationContext, packageName)) {
            return
        }

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            (notification.flags and Notification.FLAG_LOCAL_ONLY) != 0) {
            return
        }

        val extras = notification.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString() ?: ""
        val text = extras.getCharSequence("android.text")?.toString() ?: ""

        if (title.isBlank() && text.isBlank()) return

        val dedupKey = "${sbn.key}|${sbn.postTime}|${title.hashCode()}|${text.hashCode()}"
        synchronized(recentBridgeKeys) {
            if (recentBridgeKeys.containsKey(dedupKey)) return
            recentBridgeKeys[dedupKey] = System.currentTimeMillis()
        }

        Log.d(TAG, "Notification bridged from [$packageName] titleLen=${title.length} textLen=${text.length}")

        com.example.network.agent.WindowsToolExecutor.sendNotificationEvent(packageName, title, text)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
    }

    companion object {
        private const val TAG = "NotificationBridge"
        private val recentBridgeKeys = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 128
        }
    }
}
