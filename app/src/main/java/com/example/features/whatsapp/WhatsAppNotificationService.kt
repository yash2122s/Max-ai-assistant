package com.example.features.whatsapp

import android.app.Notification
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

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            (notification.flags and Notification.FLAG_LOCAL_ONLY) != 0) {
            return
        }
        val extras = notification.extras ?: return

        // Ignore group chats
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        if (isGroup) {
            Log.d("WhatsAppNotifService", "Ignoring group conversation")
            return
        }

        var title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return

        // Parse MessagingStyle if available
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (messages != null && messages.isNotEmpty()) {
            val parsedMessages = Notification.MessagingStyle.Message.getMessagesFromBundleArray(messages)
            if (parsedMessages.isNotEmpty()) {
                val latestMessage = parsedMessages.last()
                val msgText = latestMessage.text?.toString()
                val senderPerson = latestMessage.senderPerson
                val senderName = senderPerson?.name?.toString() ?: latestMessage.sender?.toString()
                
                if (msgText != null && !senderName.isNullOrBlank()) {
                    title = senderName
                    text = msgText
                } else if (msgText != null) {
                    text = msgText
                }
            }
        }

        // Skip standard non-message notifications
        if (title.lowercase() == "whatsapp" || text.lowercase().contains("checking for new messages")) {
            return
        }

        val dedupKey = "${sbn.key}|${sbn.postTime}|${title.hashCode()}|${text.hashCode()}"
        synchronized(recentNotificationKeys) {
            if (recentNotificationKeys.containsKey(dedupKey)) return
            recentNotificationKeys[dedupKey] = System.currentTimeMillis()
        }

        Log.d("WhatsAppNotifService", "Received WhatsApp notification pkg=$pkg textLen=${text.length}")

        // Hardening check: register SBN in active SBN map before handling
        AutoReplyController.updateSbn(title, sbn)

        serviceScope.launch {
            try {
                AutoReplyController.handleIncoming(
                    context = applicationContext,
                    sender = title,
                    message = text,
                    sbn = sbn
                )
            } catch (e: Exception) {
                Log.e("WhatsAppNotifService", "Error in AutoReplyController", e)
            }
        }
    }
}
