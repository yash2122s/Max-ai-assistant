package com.example.features.whatsapp

import android.content.Context
import com.example.automation.engine.ExecutionRequest
import com.example.automation.tools.Tool
import com.example.automation.tools.ToolCapabilities
import com.example.automation.tools.ToolResult
import com.example.automation.verification.RetryPolicy
import com.example.data.local.AppDatabase
import com.example.memory.account.MemoryAccountScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Owner-only read tool allowing Main MAX (voice/chat) to inspect recent WhatsApp Guest AI
 * conversations and replies for the current owner account.
 * One-way boundary: Owner MAX reads isolated guest tables; Guest AI never accesses Owner data.
 */
class WhatsAppGuestSummaryTool : Tool {
    override val name: String = "get_whatsapp_guest_chats"
    override val supportedActions: Set<String> = setOf("GET_WHATSAPP_GUEST_CHATS")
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
            val json = runCatching { JSONObject(request.arguments.toString()) }.getOrDefault(JSONObject())
            val contactFilter = json.optString("contact")
                .ifBlank { json.optString("sender") }
                .ifBlank { json.optString("name") }
                .trim()
            val hours = json.optInt("hours", 24).coerceIn(1, 168)
            val limit = json.optInt("limit", 10).coerceIn(1, 20)

            val ownerKey = MemoryAccountScope.capture().ownerKey
            val dao = AppDatabase.getDatabase(context).whatsAppGuestDao()
            val now = System.currentTimeMillis()
            val sinceMs = now - hours * 3_600_000L

            val allRecent = dao.getRecentConversationsSince(ownerKey, sinceMs, limit = 50)
            val filtered = if (contactFilter.isBlank()) {
                allRecent.take(limit)
            } else {
                allRecent.filter { it.senderDisplay.contains(contactFilter, ignoreCase = true) }.take(limit)
            }

            if (filtered.isEmpty()) {
                val msg = if (contactFilter.isBlank()) {
                    "No WhatsApp Guest AI conversations recorded in the last ${hours}h."
                } else {
                    "No WhatsApp Guest AI conversation found matching '$contactFilter' in the last ${hours}h."
                }
                return@withContext ToolResult(success = true, toolName = name, message = msg)
            }

            val diagnostics = runCatching { dao.getRecentDiagnostics(ownerKey, limit = 30) }.getOrDefault(emptyList())
            val diagByConv = diagnostics.groupBy { it.conversationId }
            val turnsPerConv = if (contactFilter.isNotBlank()) 8 else 4

            val summary = buildString {
                append("WhatsApp Guest AI activity (last ${hours}h, ${filtered.size} chat(s)):\n")
                filtered.forEachIndexed { index, conv ->
                    val appLabel = if (conv.packageName == "com.whatsapp.w4b") "WhatsApp Business" else "WhatsApp"
                    val age = formatRelativeAge(now - conv.lastTimestamp)
                    val paused = GuestConversationCoordinator.isPausedForOwnerTakeover(conv.conversationId)
                    val latestDiag = diagByConv[conv.conversationId]?.firstOrNull()
                    append("${index + 1}. ${conv.senderDisplay} [$appLabel, $age, ${conv.messageCount} msgs")
                    if (paused) append(", PAUSED for owner takeover")
                    if (latestDiag != null && latestDiag.deliveryStatus != "SUBMITTED_REMOTE_INPUT") {
                        append(", status=${latestDiag.deliveryStatus}")
                    }
                    append("]\n")

                    val turns = dao.getRecentMessages(ownerKey, conv.conversationId, limit = turnsPerConv)
                    turns.forEach { msg ->
                        val speaker = if (msg.role == "max") "MAX" else conv.senderDisplay
                        append("   $speaker: ${msg.text.replace('\n', ' ').take(220)}\n")
                    }
                }
            }.trim()

            ToolResult(success = true, toolName = name, message = summary)
        } catch (e: Exception) {
            ToolResult(
                success = false,
                toolName = name,
                message = "Could not read WhatsApp guest chats: ${e.message ?: "unknown error"}"
            )
        }
    }

    private fun formatRelativeAge(deltaMs: Long): String {
        val mins = (deltaMs.coerceAtLeast(0L) / 60_000L)
        return when {
            mins < 1L -> "just now"
            mins < 60L -> "${mins}m ago"
            mins < 1440L -> "${mins / 60L}h ago"
            else -> "${mins / 1440L}d ago"
        }
    }
}
