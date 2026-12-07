package com.example.features.whatsapp

import android.app.Notification
import android.os.Build
import android.service.notification.StatusBarNotification

data class ParsedWhatsAppMessage(
    val sender: String,
    val text: String,
    val timestamp: Long,
    val fingerprint: String,
    val isOutgoingSelf: Boolean
)

data class ParsedWhatsAppNotification(
    val packageName: String,
    val conversationId: String,
    val conversationTitle: String,
    val isGroup: Boolean,
    val messages: List<ParsedWhatsAppMessage>
)

object WhatsAppNotificationParser {

    fun buildConversationId(
        ownerKey: String,
        sbn: StatusBarNotification,
        fallbackTitle: String
    ): String {
        val pkg = sbn.packageName.orEmpty().ifBlank { "unknown" }
        val profileHash = runCatching { sbn.user?.hashCode() ?: 0 }.getOrDefault(0)
        val shortcut = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { sbn.notification?.shortcutId?.trim() }.getOrNull().orEmpty()
        } else ""
        val rawThreadKey = when {
            shortcut.isNotBlank() -> "sc:$shortcut"
            !sbn.key.isNullOrBlank() -> "key:${sbn.key}"
            !sbn.tag.isNullOrBlank() -> "tag:${sbn.tag}:${sbn.id}"
            else -> "id:${sbn.id}:${fallbackTitle.trim().lowercase()}"
        }
        return "$ownerKey|$pkg|$profileHash|$rawThreadKey"
    }

    @Suppress("DEPRECATION")
    fun parse(ownerKey: String, sbn: StatusBarNotification): ParsedWhatsAppNotification? {
        val pkg = sbn.packageName ?: return null
        val notification = sbn.notification ?: return null
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            (notification.flags and Notification.FLAG_LOCAL_ONLY) != 0) {
            return null
        }
        val extras = notification.extras ?: return null
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val fallbackText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val selfName = extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()?.trim()

        if (title.equals("whatsapp", ignoreCase = true) ||
            fallbackText.contains("checking for new messages", ignoreCase = true) ||
            fallbackText.contains("new messages", ignoreCase = true) && fallbackText.matches(Regex("^\\d+ new messages?$", RegexOption.IGNORE_CASE))) {
            return null
        }

        val conversationId = buildConversationId(ownerKey, sbn, title)
        val parsedList = mutableListOf<ParsedWhatsAppMessage>()

        val bundleMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (bundleMessages != null && bundleMessages.isNotEmpty()) {
            val styleMessages = runCatching {
                Notification.MessagingStyle.Message.getMessagesFromBundleArray(bundleMessages)
            }.getOrNull().orEmpty()
            styleMessages.forEachIndexed { idx, msg ->
                val msgText = msg.text?.toString()?.trim().orEmpty()
                if (msgText.isBlank()) return@forEachIndexed
                val personObj = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) msg.senderPerson else null
                val explicitSender = personObj?.name?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    ?: msg.sender?.toString()?.trim()?.takeIf { it.isNotBlank() }
                val hasNoSenderObject = personObj == null && msg.sender == null
                val isSelf = when {
                    explicitSender != null -> isSelfSender(explicitSender, selfName)
                    hasNoSenderObject -> styleMessages.size > 1 || title.isBlank() || isSelfSender(title, selfName)
                    else -> isSelfSender(title, selfName)
                }
                val cleanSender = explicitSender ?: if (isSelf) (selfName ?: "You") else title
                val ts = msg.timestamp.takeIf { it > 0L } ?: sbn.postTime
                val fp = "${conversationId}|${cleanSender.lowercase()}|$ts|${msgText.hashCode()}|$idx"
                parsedList.add(
                    ParsedWhatsAppMessage(
                        sender = if (isSelf) (selfName ?: "You") else cleanSender,
                        text = msgText,
                        timestamp = ts,
                        fingerprint = fp,
                        isOutgoingSelf = isSelf
                    )
                )
            }
        }

        if (parsedList.isEmpty() && title.isNotBlank() && fallbackText.isNotBlank()) {
            val ts = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
            val fp = "${conversationId}|${title.lowercase()}|$ts|${fallbackText.hashCode()}|0"
            parsedList.add(
                ParsedWhatsAppMessage(
                    sender = title,
                    text = fallbackText,
                    timestamp = ts,
                    fingerprint = fp,
                    isOutgoingSelf = false
                )
            )
        }

        if (parsedList.isEmpty()) return null
        val displayTitle = title.ifBlank { parsedList.lastOrNull { !it.isOutgoingSelf }?.sender ?: "Guest" }
        return ParsedWhatsAppNotification(
            packageName = pkg,
            conversationId = conversationId,
            conversationTitle = displayTitle,
            isGroup = isGroup,
            messages = parsedList
        )
    }

    private fun isSelfSender(sender: String, selfDisplayName: String?): Boolean {
        val lower = sender.trim().lowercase()
        if (lower == "you" || lower == "me") return true
        if (!selfDisplayName.isNullOrBlank() && lower == selfDisplayName.trim().lowercase()) return true
        return false
    }
}
