package com.example.features.whatsapp

import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.service.NotificationAppAccessManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

open class WhatsAppNotificationService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private var instance: WhatsAppNotificationService? = null
        private val recentNotificationKeys = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 128
        }
        fun getInstance(): WhatsAppNotificationService? = instance
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (instance != null && instance != this) {
            Log.w("WhatsAppNotifService", "onListenerConnected called on an already connected service!")
        }
        instance = this
        Log.d("WhatsAppNotifService", "Notification Listener Connected!")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance == this) {
            instance = null
        }
        Log.d("WhatsAppNotifService", "Notification Listener Disconnected!")
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        if (instance == this) {
            instance = null
        }
    }

    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val receivedAtMs = SystemClock.elapsedRealtime()
        if (sbn == null) return
        val pkg = sbn.packageName ?: return

        // Only process notifications from WhatsApp packages
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") {
            return
        }
        
        // EARLY PRIVACY CHECK: Immediately ignore if app is NOT enabled in MAX Notification Access settings
        if (!NotificationAppAccessManager.isAppEnabled(applicationContext, pkg)) {
            return
        }

        val ownerKey = com.example.memory.account.MemoryAccountScope.capture().ownerKey
        val parsed = WhatsAppNotificationParser.parse(ownerKey, sbn) ?: return

        val settings = com.example.data.preferences.SettingsManager.getInstance(applicationContext)
        if (parsed.isGroup && settings.whatsappExcludeGroups) {
            Log.d("WhatsAppNotifService", "Ignoring group conversation")
            return
        }

        val latestIncoming = parsed.messages.lastOrNull { !it.isOutgoingSelf }
        val latestAny = parsed.messages.last()
        val dedupKey = "${parsed.conversationId}|${latestAny.fingerprint}|${sbn.postTime}"
        synchronized(recentNotificationKeys) {
            if (recentNotificationKeys.containsKey(dedupKey)) return
            recentNotificationKeys[dedupKey] = System.currentTimeMillis()
        }

        Log.d("WhatsAppNotifService", "Received WhatsApp notification pkg=$pkg count=${parsed.messages.size}")

        if (latestIncoming != null) {
            AutoReplyController.updateSbn(latestIncoming.sender, sbn)
        }

        serviceScope.launch {
            try {
                GuestConversationCoordinator.handleParsedNotification(
                    context = applicationContext,
                    parsed = parsed,
                    sbn = sbn,
                    receivedAtMs = receivedAtMs
                )
            } catch (e: Exception) {
                Log.e("WhatsAppNotifService", "Error in GuestConversationCoordinator", e)
            }
        }
    }
}
