package com.example.features.whatsapp

import android.content.Context
import com.example.automation.engine.ExecutionRequest
import com.example.automation.tools.Tool
import com.example.automation.tools.ToolCapabilities
import com.example.automation.tools.ToolResult
import com.example.automation.verification.RetryPolicy
import com.example.data.local.AutoReplyRule
import com.example.data.preferences.SettingsManager
import com.example.data.repository.JarvisRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class WhatsAppAutoReplyTool : Tool {
    override val name: String = "configure_whatsapp_auto_reply"
    override val supportedActions: Set<String> = setOf("CONFIGURE_WHATSAPP_AUTO_REPLY")
    override val retryPolicy: RetryPolicy = RetryPolicy.NoRetry
    override val capabilities: ToolCapabilities = ToolCapabilities(
        supportsPlanner = true,
        requiresAccessibility = false,
        requiresNetwork = false,
        cancellable = false
    )

    override fun validate(request: ExecutionRequest): Boolean = true

    override suspend fun execute(context: Context, request: ExecutionRequest): ToolResult = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject(request.arguments.toString())
            val contact = json.optString("contact")
                .ifBlank { json.optString("phone_number") }
                .ifBlank { json.optString("number") }
                .trim()
            val replyMessage = json.optString("reply_message")
                .ifBlank { json.optString("message") }
                .trim()
            val keyword = json.optString("keyword", "*").trim().ifBlank { "*" }
            val mode = json.optString("mode", "").trim().uppercase()
            val enabled = if (json.has("enabled")) json.optBoolean("enabled", true) else true
            val autoSend = if (json.has("auto_send")) json.optBoolean("auto_send", true) else true

            val settings = SettingsManager.getInstance(context)

            if (!enabled) {
                if (contact.isNotBlank()) {
                    val updated = settings.whatsappSelectedContacts.toMutableSet().apply { remove(contact) }
                    settings.whatsappSelectedContacts = updated
                    return@withContext ToolResult(
                        success = true,
                        toolName = name,
                        message = "Removed '$contact' from WhatsApp auto-reply whitelist."
                    )
                }
                settings.isWhatsAppAutoReplyEnabled = false
                return@withContext ToolResult(
                    success = true,
                    toolName = name,
                    message = "WhatsApp auto-reply disabled."
                )
            }

            if (contact.isBlank()) {
                return@withContext ToolResult.needsInput(
                    toolName = name,
                    question = "Which WhatsApp number or contact should receive auto-replies?",
                    targetParam = "contact"
                )
            }

            settings.isAutoReplyEnabled = true
            settings.isWhatsAppAutoReplyEnabled = true
            settings.whatsappAutoReplyScope = "SELECTED"
            settings.isAutoSendWithoutConfirmation = autoSend
            if (mode in setOf("FIXED", "AI_CONVERSATION", "HYBRID")) {
                settings.whatsappConversationMode = mode
                if (mode != "FIXED") settings.whatsappGuestAiConsentAccepted = true
            } else if (replyMessage.isBlank()) {
                settings.whatsappConversationMode = "AI_CONVERSATION"
                settings.whatsappGuestAiConsentAccepted = true
            }
            settings.whatsappSelectedContacts = settings.whatsappSelectedContacts.toMutableSet().apply {
                add(contact)
            }

            if (replyMessage.isNotBlank()) {
                val repo = JarvisRepository(context.applicationContext)
                val existing = repo.getAllRules().firstOrNull {
                    it.targetContact.equals(contact, ignoreCase = true) && it.triggerKeyword == keyword
                }
                if (existing != null) {
                    repo.insertRule(existing.copy(replyMessage = replyMessage, enabled = true))
                } else {
                    repo.insertRule(
                        AutoReplyRule(
                            triggerKeyword = keyword,
                            replyMessage = replyMessage,
                            targetContact = contact,
                            enabled = true
                        )
                    )
                }
            } else if (!settings.isAiFallbackEnabled) {
                settings.isAiFallbackEnabled = true
            }

            val listenerActive = WhatsAppNotificationService.getInstance() != null
            val listenerNote = if (listenerActive) "" else " Note: Notification Access permission must be enabled for WhatsApp notifications."
            val replySummary = if (replyMessage.isNotBlank()) " with reply '$replyMessage'" else " using AI fallback reply"

            return@withContext ToolResult(
                success = true,
                toolName = name,
                message = "WhatsApp auto-reply enabled for '$contact'$replySummary (autoSend=$autoSend).$listenerNote"
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext ToolResult(
                success = false,
                toolName = name,
                errorCode = "AUTO_REPLY_CONFIG_FAILED",
                message = "Failed to configure WhatsApp auto-reply: ${e.message}"
            )
        }
    }
}
