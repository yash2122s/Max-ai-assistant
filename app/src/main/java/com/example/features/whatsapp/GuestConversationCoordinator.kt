package com.example.features.whatsapp

import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.automation.contact.ContactResolver
import com.example.data.local.AppDatabase
import com.example.data.local.GuestMessageEntity
import com.example.data.local.GuestReplyDiagnosticEntity
import com.example.data.preferences.SettingsManager
import com.example.data.repository.JarvisRepository
import com.example.memory.account.MemoryAccountScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

enum class WhatsAppConversationMode {
    FIXED,
    AI_CONVERSATION,
    HYBRID;

    companion object {
        fun fromString(raw: String?): WhatsAppConversationMode = when (raw?.trim()?.uppercase()) {
            "AI_CONVERSATION" -> AI_CONVERSATION
            "HYBRID" -> HYBRID
            else -> FIXED
        }
    }
}

/**
 * Orchestrates isolated, multi-turn WhatsApp Guest AI conversations:
 * - Per-conversation ordered processing + configurable 0..5s batching delay
 * - Bounded global concurrency across distinct conversations
 * - Per-message fingerprint deduplication (never blocks identical text sent later)
 * - Owner manual takeover detection & pause
 * - Strict isolation from owner memories, RAG, and device-control tools
 */
object GuestConversationCoordinator {
    private const val TAG = "GuestConvCoordinator"
    private const val OWNER_TAKEOVER_PAUSE_MS = 10 * 60_000L
    private const val FAILURE_NOTICE_COOLDOWN_MS = 10 * 60_000L

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val globalAiSemaphore = Semaphore(4)
    private val conversationLocks = ConcurrentHashMap<String, Mutex>()
    private val latestSbnByConv = ConcurrentHashMap<String, StatusBarNotification>()
    private data class QueuedMessage(val message: ParsedWhatsAppMessage, val receivedAtMs: Long)

    private data class ReplyTiming(
        val receivedAtMs: Long,
        val aiStartedAtMs: Long,
        val aiFinishedAtMs: Long,
        val attempts: Int
    ) {
        fun detail(finishedAtMs: Long, finalStage: String? = null): String = buildString {
            append("Before AI ${aiStartedAtMs - receivedAtMs} ms")
            append(" · AI ${aiFinishedAtMs - aiStartedAtMs} ms")
            append(" · Model attempts $attempts")
            if (finalStage != null) append(" · $finalStage ${finishedAtMs - aiFinishedAtMs} ms")
            append(" · Total ${finishedAtMs - receivedAtMs} ms")
        }
    }

    private val pendingBatchTexts = ConcurrentHashMap<String, MutableList<QueuedMessage>>()
    private val pendingBatchJobs = ConcurrentHashMap<String, Job>()

    private val seenMessageFingerprints = object : LinkedHashMap<String, Long>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 1024
    }
    private val selfSentSignatures = object : LinkedHashMap<String, Long>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 256
    }

    private val manualPauseUntilMs = ConcurrentHashMap<String, Long>()
    private val lastRateLimitNoticeMs = ConcurrentHashMap<String, Long>()
    private val lastFailureNoticeMs = ConcurrentHashMap<String, Long>()

    @Volatile
    var aiClientFactory: (Context) -> WhatsAppGuestAiClient = { ctx -> WhatsAppGuestAiClient(ctx) }

    @androidx.annotation.VisibleForTesting
    fun resetForTesting() {
        pendingBatchJobs.values.forEach { it.cancel() }
        pendingBatchJobs.clear()
        pendingBatchTexts.clear()
        latestSbnByConv.clear()
        conversationLocks.clear()
        synchronized(seenMessageFingerprints) { seenMessageFingerprints.clear() }
        synchronized(selfSentSignatures) { selfSentSignatures.clear() }
        manualPauseUntilMs.clear()
        lastRateLimitNoticeMs.clear()
        lastFailureNoticeMs.clear()
        WhatsAppGuestAiClient.clearModelCacheForTesting()
        aiClientFactory = { ctx -> WhatsAppGuestAiClient(ctx) }
    }

    fun resumeConversation(conversationId: String) {
        manualPauseUntilMs.remove(conversationId)
    }

    fun isPausedForOwnerTakeover(conversationId: String): Boolean {
        val until = manualPauseUntilMs[conversationId] ?: return false
        if (System.currentTimeMillis() >= until) {
            manualPauseUntilMs.remove(conversationId)
            return false
        }
        return true
    }

    suspend fun handleParsedNotification(
        context: Context,
        parsed: ParsedWhatsAppNotification,
        sbn: StatusBarNotification,
        receivedAtMs: Long = SystemClock.elapsedRealtime()
    ) {
        val settings = SettingsManager.getInstance(context)
        if (!settings.isWhatsAppAutoReplyEnabled) {
            return
        }
        val ownerKey = MemoryAccountScope.capture().ownerKey
        val mode = WhatsAppConversationMode.fromString(settings.whatsappConversationMode)
        if (!settings.isMaxEnabled || !settings.isAutoReplyEnabled) {
            if (mode != WhatsAppConversationMode.FIXED) {
                val reason = if (!settings.isMaxEnabled) "MAX global switch is OFF" else "Global Notification Auto-Reply is OFF"
                recordSkipDiagnosticRateLimited(
                    context, ownerKey, parsed.conversationId, parsed.packageName, parsed.conversationTitle,
                    mode.name, "SKIPPED_DISABLED", reason
                )
            }
            return
        }
        if (parsed.isGroup && settings.whatsappExcludeGroups) {
            return
        }

        // Separate outgoing self-messages (MAX vs manual owner) from incoming guest messages
        val freshIncoming = mutableListOf<ParsedWhatsAppMessage>()
        for (msg in parsed.messages) {
            val isNewFp = synchronized(seenMessageFingerprints) {
                if (seenMessageFingerprints.containsKey(msg.fingerprint)) false
                else {
                    seenMessageFingerprints[msg.fingerprint] = System.currentTimeMillis()
                    true
                }
            }
            if (!isNewFp) continue

            if (msg.isOutgoingSelf) {
                val selfKey = "${parsed.conversationId}|${msg.text.trim()}"
                val sentByMax = synchronized(selfSentSignatures) { selfSentSignatures.remove(selfKey) != null }
                if (!sentByMax && settings.whatsappPauseOnOwnerReply) {
                    manualPauseUntilMs[parsed.conversationId] = System.currentTimeMillis() + OWNER_TAKEOVER_PAUSE_MS
                    Log.i(TAG, "Owner manual reply detected; pausing guest AI for conv=${parsed.conversationId.hashCode()}")
                }
            } else {
                freshIncoming.add(msg)
            }
        }

        if (freshIncoming.isEmpty()) return

        if (mode == WhatsAppConversationMode.FIXED) {
            // Preserve legacy fixed-rule / pending-confirmation behavior for the newest incoming message
            val latest = freshIncoming.last()
            AutoReplyController.handleIncoming(context, latest.sender, latest.text, sbn)
            return
        }

        val senderDisplay = freshIncoming.last().sender.ifBlank { parsed.conversationTitle }
        val eligibilityRejection = checkSenderEligibilityRejection(context, settings, mode, senderDisplay)
        if (eligibilityRejection != null) {
            recordSkipDiagnosticRateLimited(
                context, ownerKey, parsed.conversationId, parsed.packageName, senderDisplay,
                mode.name, "SKIPPED_ELIGIBILITY", eligibilityRejection
            )
            return
        }

        if (isPausedForOwnerTakeover(parsed.conversationId)) {
            recordDiagnostic(
                context, ownerKey, parsed.conversationId, parsed.packageName, senderDisplay,
                mode.name, "SKIPPED_OWNER_TAKEOVER", null, 0L, "Paused after owner manual reply"
            )
            return
        }

        if (!RemoteInputSender.hasRemoteInput(sbn)) {
            recordDiagnostic(
                context, ownerKey, parsed.conversationId, parsed.packageName, senderDisplay,
                mode.name, "REMOTE_INPUT_MISSING", null, 0L, "Notification lacks RemoteInput reply action"
            )
            return
        }

        latestSbnByConv[parsed.conversationId] = sbn
        val queue = pendingBatchTexts.computeIfAbsent(parsed.conversationId) { mutableListOf() }
        synchronized(queue) { freshIncoming.mapTo(queue) { QueuedMessage(it, receivedAtMs) } }

        val batchDelayMs = settings.whatsappBatchDelaySeconds * 1000L
        if (batchDelayMs <= 0L) {
            processConversationBatch(context.applicationContext, ownerKey, parsed.conversationId, parsed.packageName, senderDisplay, mode)
            return
        }

        pendingBatchJobs[parsed.conversationId]?.cancel()
        pendingBatchJobs[parsed.conversationId] = scope.launch {
            delay(batchDelayMs)
            processConversationBatch(context.applicationContext, ownerKey, parsed.conversationId, parsed.packageName, senderDisplay, mode)
        }
    }

    private suspend fun processConversationBatch(
        context: Context,
        ownerKey: String,
        conversationId: String,
        packageName: String,
        senderDisplay: String,
        mode: WhatsAppConversationMode
    ) {
        val lock = conversationLocks.computeIfAbsent(conversationId) { Mutex() }
        lock.withLock {
            val batch = pendingBatchTexts[conversationId]?.let { list ->
                synchronized(list) {
                    val copy = list.toList()
                    list.clear()
                    copy
                }
            }.orEmpty()
            if (batch.isEmpty()) return@withLock

            val settings = SettingsManager.getInstance(context)
            val sbn = latestSbnByConv[conversationId] ?: return@withLock
            val combinedText = batch.joinToString("\n") { it.message.text }.trim()
            if (combinedText.isBlank()) return@withLock

            val db = AppDatabase.getDatabase(context)
            val dao = db.whatsAppGuestDao()
            val now = System.currentTimeMillis()
            runCatching { dao.deleteExpiredMessages(now) }

            val retentionMs = settings.whatsappHistoryRetentionHours * 3_600_000L
            val expiresAt = now + retentionMs

            // Persist guest turn in isolated guest_messages table if guest memory enabled
            val historyBefore = if (settings.whatsappGuestMemoryEnabled) {
                runCatching { dao.getRecentMessages(ownerKey, conversationId, limit = 20) }.getOrDefault(emptyList())
            } else emptyList()

            if (settings.whatsappGuestMemoryEnabled) {
                runCatching {
                    dao.insertMessage(
                        GuestMessageEntity(
                            ownerKey = ownerKey,
                            conversationId = conversationId,
                            packageName = packageName,
                            senderDisplay = senderDisplay,
                            role = "guest",
                            text = combinedText,
                            messageFingerprint = batch.last().message.fingerprint,
                            timestamp = now,
                            expiresAt = expiresAt
                        )
                    )
                }
            }

            // Check hourly per-contact limit & daily global budget
            val hourAgo = now - 3_600_000L
            val dayAgo = now - 86_400_000L
            val contactRepliesLastHour = runCatching { dao.countRepliesSince(ownerKey, conversationId, hourAgo) }.getOrDefault(0)
            val dailyReplies = runCatching { dao.countAllRepliesSince(ownerKey, dayAgo) }.getOrDefault(0)
            if (contactRepliesLastHour >= settings.whatsappHourlyReplyLimitPerContact ||
                dailyReplies >= settings.whatsappDailyGuestApiBudget
            ) {
                val lastWarn = lastRateLimitNoticeMs[conversationId] ?: 0L
                if (now - lastWarn >= FAILURE_NOTICE_COOLDOWN_MS) {
                    lastRateLimitNoticeMs[conversationId] = now
                    recordDiagnostic(
                        context, ownerKey, conversationId, packageName, senderDisplay,
                        mode.name, "RATE_LIMITED", null, 0L,
                        "Limit reached (hourly=$contactRepliesLastHour/${settings.whatsappHourlyReplyLimitPerContact}, daily=$dailyReplies/${settings.whatsappDailyGuestApiBudget})"
                    )
                }
                return@withLock
            }

            // HYBRID mode checks matching fixed rules first before AI
            if (mode == WhatsAppConversationMode.HYBRID) {
                val rules = runCatching { JarvisRepository(context).getAllRules() }.getOrDefault(emptyList())
                val matchedRule = AutoReplyController.findMatchingRule(context, rules, senderDisplay, combinedText)
                if (matchedRule != null) {
                    deliverGuestReply(
                        context, sbn, ownerKey, conversationId, packageName, senderDisplay,
                        mode.name, matchedRule.replyMessage, "rule:${matchedRule.id}", 0L, expiresAt, settings
                    )
                    return@withLock
                }
            }

            // Explicit owner consent gate before sending incoming text to Gemini
            if (!settings.whatsappGuestAiConsentAccepted) {
                recordDiagnostic(
                    context, ownerKey, conversationId, packageName, senderDisplay,
                    mode.name, "AI_FAILED", null, 0L, "Owner AI consent opt-in is not enabled"
                )
                return@withLock
            }

            val publicInfo = runCatching { dao.getPublicInfo(ownerKey) }.getOrDefault(emptyList())
            val customInstruction = settings.getGuestCustomInstruction(senderDisplay)
                .ifBlank { settings.getGuestCustomInstruction(conversationId) }

            val (aiResult, timing) = globalAiSemaphore.withPermit {
                val startedAtMs = SystemClock.elapsedRealtime()
                val result = aiClientFactory(context).generateReply(
                    history = historyBefore,
                    latestIncomingText = combinedText,
                    publicInfo = publicInfo,
                    customContactInstruction = customInstruction
                )
                result to ReplyTiming(
                    receivedAtMs = batch.minOf { it.receivedAtMs },
                    aiStartedAtMs = startedAtMs,
                    aiFinishedAtMs = SystemClock.elapsedRealtime(),
                    attempts = result.modelAttempts
                )
            }

            if (!aiResult.success || aiResult.replyText.isBlank()) {
                val lastFail = lastFailureNoticeMs[conversationId] ?: 0L
                if (now - lastFail >= FAILURE_NOTICE_COOLDOWN_MS) {
                    lastFailureNoticeMs[conversationId] = now
                }
                recordDiagnostic(
                    context, ownerKey, conversationId, packageName, senderDisplay,
                    mode.name, "AI_FAILED", aiResult.modelUsed, aiResult.latencyMs,
                    (aiResult.errorDetail ?: "AI generation failed") + "\n" + timing.detail(timing.aiFinishedAtMs)
                )
                return@withLock
            }

            deliverGuestReply(
                context, sbn, ownerKey, conversationId, packageName, senderDisplay,
                mode.name, aiResult.replyText, aiResult.modelUsed, aiResult.latencyMs, expiresAt, settings, timing
            )
        }
    }

    private suspend fun deliverGuestReply(
        context: Context,
        sbn: StatusBarNotification,
        ownerKey: String,
        conversationId: String,
        packageName: String,
        senderDisplay: String,
        modeName: String,
        replyText: String,
        modelUsed: String,
        latencyMs: Long,
        expiresAt: Long,
        settings: SettingsManager,
        timing: ReplyTiming? = null
    ) {
        if (!settings.isAutoSendWithoutConfirmation) {
            AutoReplyController.proposeConfirmationFromGuestAi(
                context = context,
                sbn = sbn,
                sender = senderDisplay,
                incomingMessage = "(Guest conversation)",
                proposedReply = replyText
            )
            recordDiagnostic(
                context, ownerKey, conversationId, packageName, senderDisplay,
                modeName, "AWAITING_OWNER_CONFIRMATION", modelUsed, latencyMs,
                timing?.detail(SystemClock.elapsedRealtime(), "Prepare confirmation")
            )
            return
        }

        val selfKey = "$conversationId|${replyText.trim()}"
        synchronized(selfSentSignatures) {
            selfSentSignatures[selfKey] = System.currentTimeMillis()
        }

        val outcome = RemoteInputSender.sendValidatedReply(
            context = context,
            sbn = sbn,
            expectedPackage = packageName,
            expectedConversationId = conversationId,
            ownerKey = ownerKey,
            text = replyText
        )

        val timingDetail = timing?.detail(SystemClock.elapsedRealtime(), "Submit")

        if (!outcome.submitted) {
            synchronized(selfSentSignatures) { selfSentSignatures.remove(selfKey) }
            recordDiagnostic(
                context, ownerKey, conversationId, packageName, senderDisplay,
                modeName, outcome.status.name, modelUsed, latencyMs,
                listOfNotNull(outcome.detail, timingDetail).joinToString("\n").ifEmpty { null }
            )
            return
        }

        val dao = AppDatabase.getDatabase(context).whatsAppGuestDao()
        if (settings.whatsappGuestMemoryEnabled) {
            val now = System.currentTimeMillis()
            runCatching {
                dao.insertMessage(
                    GuestMessageEntity(
                        ownerKey = ownerKey,
                        conversationId = conversationId,
                        packageName = packageName,
                        senderDisplay = senderDisplay,
                        role = "max",
                        text = replyText,
                        messageFingerprint = "$conversationId|max|$now|${replyText.hashCode()}",
                        timestamp = now,
                        expiresAt = expiresAt
                    )
                )
            }
        }
        recordDiagnostic(
            context, ownerKey, conversationId, packageName, senderDisplay,
            modeName, outcome.status.name, modelUsed, latencyMs, timingDetail
        )
    }

    internal fun isSenderEligible(
        context: Context,
        settings: SettingsManager,
        mode: WhatsAppConversationMode,
        sender: String
    ): Boolean = checkSenderEligibilityRejection(context, settings, mode, sender) == null

    internal fun checkSenderEligibilityRejection(
        context: Context,
        settings: SettingsManager,
        mode: WhatsAppConversationMode,
        sender: String
    ): String? {
        if (sender.isBlank()) return "Missing sender display name"
        if (settings.userName.isNotBlank() && normalize(sender) == normalize(settings.userName)) {
            return "Sender matches owner display name"
        }

        val blocked = settings.whatsappBlockedContacts
        if (blocked.isNotEmpty() && (ContactResolver.isSenderInSelectedContacts(sender, blocked) ||
                AutoReplyController.matchesDeviceContactNumber(context, sender, blocked))) {
            return "Sender is in Blocked Contacts"
        }

        return when (settings.whatsappAutoReplyScope) {
            "SELECTED" -> {
                val selected = settings.whatsappSelectedContacts
                val ok = ContactResolver.isSenderInSelectedContacts(sender, selected) ||
                    AutoReplyController.matchesDeviceContactNumber(context, sender, selected)
                if (ok) null else "Sender '$sender' not in Selected whitelist"
            }
            "SAVED_CONTACTS" -> {
                val deviceContacts = runCatching { ContactResolver.getDeviceContacts(context) }.getOrDefault(emptyList())
                val ok = deviceContacts.any {
                    ContactResolver.matchesSelectedContact(sender, it.name) ||
                        ContactResolver.matchesSelectedContact(sender, it.phoneNumber)
                }
                if (ok) null else "Sender '$sender' not found in Saved Contacts (or missing Contacts permission)"
            }
            "ALL" -> {
                if (mode == WhatsAppConversationMode.AI_CONVERSATION && !settings.whatsappGuestEveryoneConfirmed) {
                    "Scope is Everyone, but 'Authorize AI Replies to Everyone' is OFF"
                } else null
            }
            else -> "Unknown audience scope '${settings.whatsappAutoReplyScope}'"
        }
    }

    private suspend fun recordSkipDiagnosticRateLimited(
        context: Context,
        ownerKey: String,
        conversationId: String,
        packageName: String,
        senderDisplay: String,
        modeName: String,
        status: String,
        detail: String
    ) {
        val now = System.currentTimeMillis()
        val key = "$conversationId|$status"
        val prev = lastFailureNoticeMs[key] ?: 0L
        if (now - prev < FAILURE_NOTICE_COOLDOWN_MS) return
        lastFailureNoticeMs[key] = now
        recordDiagnostic(
            context = context,
            ownerKey = ownerKey,
            conversationId = conversationId,
            packageName = packageName,
            senderDisplay = senderDisplay,
            mode = modeName,
            deliveryStatus = status,
            modelName = null,
            latencyMs = 0L,
            errorDetail = detail
        )
    }

    private suspend fun recordDiagnostic(
        context: Context,
        ownerKey: String,
        conversationId: String,
        packageName: String,
        senderDisplay: String,
        mode: String,
        deliveryStatus: String,
        modelName: String?,
        latencyMs: Long,
        errorDetail: String?
    ) {
        runCatching {
            AppDatabase.getDatabase(context).whatsAppGuestDao().insertDiagnostic(
                GuestReplyDiagnosticEntity(
                    ownerKey = ownerKey,
                    conversationId = conversationId,
                    packageName = packageName,
                    senderDisplay = senderDisplay,
                    mode = mode,
                    deliveryStatus = deliveryStatus,
                    modelName = modelName,
                    latencyMs = latencyMs,
                    errorDetail = errorDetail,
                    timestamp = System.currentTimeMillis()
                )
            )
        }
    }
}
