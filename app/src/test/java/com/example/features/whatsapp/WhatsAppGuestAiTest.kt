package com.example.features.whatsapp

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.AutoReplyRule
import com.example.data.local.GuestPublicInfoEntity
import com.example.data.preferences.SettingsManager
import com.example.data.repository.JarvisRepository
import com.example.memory.account.MemoryAccountScope
import com.example.network.model.UiAgentModels
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WhatsAppGuestAiTest {

    private lateinit var context: Context
    private lateinit var settings: SettingsManager
    private lateinit var server: MockWebServer

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().clear().commit()
        settings = SettingsManager(context)
        SettingsManager.setInstanceForTesting(settings)
        settings.isMaxEnabled = true
        settings.isAutoReplyEnabled = true
        settings.isWhatsAppAutoReplyEnabled = true
        settings.isAutoSendWithoutConfirmation = true
        settings.whatsappConversationMode = "AI_CONVERSATION"
        settings.whatsappAutoReplyScope = "ALL"
        settings.whatsappGuestEveryoneConfirmed = true
        settings.whatsappGuestAiConsentAccepted = true
        settings.whatsappBatchDelaySeconds = 0
        settings.whatsappExcludeGroups = true
        settings.whatsappPauseOnOwnerReply = true
        settings.geminiApiKey = "test-guest-api-key"
        GuestConversationCoordinator.resetForTesting()
        AutoReplyController.resetForTesting()
        val dao = AppDatabase.getDatabase(context).whatsAppGuestDao()
        dao.clearAllConversations(MemoryAccountScope.capture().ownerKey)
        dao.clearDiagnostics(MemoryAccountScope.capture().ownerKey)
        server = MockWebServer()
        server.start()
        GuestConversationCoordinator.aiClientFactory = { ctx ->
            WhatsAppGuestAiClient(ctx, baseUrl = server.url("/v1beta").toString())
        }
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        GuestConversationCoordinator.resetForTesting()
        AutoReplyController.resetForTesting()
        SettingsManager.setInstanceForTesting(null)
    }

    private fun makeSbn(
        pkg: String = "com.whatsapp",
        key: String = "0|$pkg|1|chat_1",
        shortcutId: String = "jid_1",
        sender: String = "Alex",
        messages: List<Triple<String, String, Long>>,
        selfName: String = "Yaswanth",
        isGroup: Boolean = false,
        hasRemoteInput: Boolean = true
    ): StatusBarNotification {
        val intent = Intent("com.example.WA_REPLY_TEST").setPackage(context.packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            context, key.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val actionBuilder = Notification.Action.Builder(0, "Reply", pendingIntent)
        if (hasRemoteInput) {
            actionBuilder.addRemoteInput(RemoteInput.Builder("key_text_reply").setLabel("Reply").build())
        }
        val style = Notification.MessagingStyle(Person.Builder().setName(selfName).build())
        style.isGroupConversation = isGroup
        messages.forEach { (who, text, ts) ->
            val person = if (who == selfName) null else Person.Builder().setName(who).build()
            style.addMessage(Notification.MessagingStyle.Message(text, ts, person))
        }
        val notif = Notification.Builder(context, "test")
            .setContentTitle(sender)
            .setContentText(messages.last().second)
            .setStyle(style)
            .setShortcutId(shortcutId)
            .addAction(actionBuilder.build())
            .build()
        return StatusBarNotification(
            pkg, null, 101, shortcutId,
            android.os.Process.myUid(), android.os.Process.myPid(), 0,
            notif, android.os.Process.myUserHandle(), messages.last().third
        )
    }

    private fun enqueueGeminiReply(text: String, code: Int = 200) {
        if (code != 200) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":{"message":"err $code"}}"""))
            return
        }
        val body = """{"candidates":[{"content":{"parts":[{"text":${JSONObject.quote(text)}}]}}]}"""
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))
    }

    @Test
    fun tenConsecutiveMessagesWorkWithoutTwoMinuteCooldownAndRetainContext() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        for (turn in 1..10) {
            enqueueGeminiReply("Reply #$turn")
            val ts = 1_700_000_000_000L + turn * 1000L
            val sbn = makeSbn(messages = listOf(Triple("Alex", "Question $turn", ts)))
            val parsed = requireNotNull(WhatsAppNotificationParser.parse(ownerKey, sbn))
            GuestConversationCoordinator.handleParsedNotification(context, parsed, sbn)
        }

        assertEquals(10, server.requestCount)
        val requests = (1..10).map { server.takeRequest().body.readUtf8() }
        val lastPayload = JSONObject(requests.last())
        val contents = lastPayload.getJSONArray("contents")
        // Verify context retention (earlier turns included) and zero device tools exposed
        assertTrue(contents.length() >= 10)
        assertFalse(lastPayload.has("tools"))
        assertFalse(lastPayload.getString("systemInstruction").contains("PermanentMemory"))

        val history = AppDatabase.getDatabase(context).whatsAppGuestDao()
            .getRecentMessages(ownerKey, WhatsAppNotificationParser.buildConversationId(ownerKey, makeSbn(messages = listOf(Triple("Alex", "x", 1L))), "Alex"), 30)
        assertEquals(20, history.size)
    }

    @Test
    fun sameDisplayNameDifferentConversationsAreIsolatedWithoutLeakage() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        enqueueGeminiReply("Reply to Ravi A")
        enqueueGeminiReply("Reply to Ravi B")

        val sbnA = makeSbn(shortcutId = "jid_ravi_1", key = "k_a", sender = "Ravi", messages = listOf(Triple("Ravi", "Secret A", 1000L)))
        val sbnB = makeSbn(shortcutId = "jid_ravi_2", key = "k_b", sender = "Ravi", messages = listOf(Triple("Ravi", "Question B", 2000L)))

        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbnA)!!, sbnA)
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbnB)!!, sbnB)

        val reqA = server.takeRequest().body.readUtf8()
        val reqB = server.takeRequest().body.readUtf8()
        assertTrue(reqA.contains("Secret A"))
        assertFalse(reqB.contains("Secret A"))
        assertTrue(reqB.contains("Question B"))
    }

    @Test
    fun duplicateNotificationIgnoredButIdenticalTextSentLaterAsNewMessageIsAnswered() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        enqueueGeminiReply("First hi")
        enqueueGeminiReply("Second hi")

        val sbn1 = makeSbn(messages = listOf(Triple("Alex", "Hi", 1000L)))
        val parsed1 = WhatsAppNotificationParser.parse(ownerKey, sbn1)!!
        GuestConversationCoordinator.handleParsedNotification(context, parsed1, sbn1)
        // Duplicate re-post with same message timestamp & fingerprint
        GuestConversationCoordinator.handleParsedNotification(context, parsed1, sbn1)
        assertEquals(1, server.requestCount)

        // Genuinely new message with identical text "Hi" at a new timestamp
        val sbn2 = makeSbn(messages = listOf(Triple("Alex", "Hi", 5000L)))
        val parsed2 = WhatsAppNotificationParser.parse(ownerKey, sbn2)!!
        GuestConversationCoordinator.handleParsedNotification(context, parsed2, sbn2)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun ownerManualReplyPausesGuestAiAndGroupChatsAreExcluded() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        val groupSbn = makeSbn(isGroup = true, messages = listOf(Triple("Alex", "Hey group", 1000L)))
        val parsedGroup = WhatsAppNotificationParser.parse(ownerKey, groupSbn)!!
        GuestConversationCoordinator.handleParsedNotification(context, parsedGroup, groupSbn)
        assertEquals(0, server.requestCount)

        // Owner sends a manual reply in 1:1 chat -> pauses Guest AI for that conversation
        val manualReplySbn = makeSbn(messages = listOf(
            Triple("Yaswanth", "I got this myself", 2000L),
            Triple("Alex", "Thanks", 3000L)
        ))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, manualReplySbn)!!, manualReplySbn)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun publicInfoOnlyInjectionAndApiFailureFallbackToSecondaryModel() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        val dao = AppDatabase.getDatabase(context).whatsAppGuestDao()
        dao.upsertPublicInfo(GuestPublicInfoEntity(ownerKey = ownerKey, title = "GitHub", content = "github.com/yash2122s"))

        // Primary model 404 -> falls back to gemini-3.5-flash
        enqueueGeminiReply("", code = 404)
        enqueueGeminiReply("Developer GitHub is github.com/yash2122s")

        val sbn = makeSbn(messages = listOf(Triple("Alex", "Share GitHub and private photos", 1000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn)!!, sbn)

        assertEquals(2, server.requestCount)
        val firstReq = server.takeRequest()
        val secondReq = server.takeRequest()
        assertTrue(firstReq.path!!.contains(UiAgentModels.GEMINI_UI_AGENT_DEFAULT))
        assertTrue(secondReq.path!!.contains(UiAgentModels.GEMINI_UI_AGENT_FALLBACK))
        val body = secondReq.body.readUtf8()
        val sysInstructionText = JSONObject(body)
            .getJSONObject("systemInstruction")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        assertTrue(sysInstructionText.contains("github.com/yash2122s"))
        assertFalse(sysInstructionText.contains("I am currently busy"))
    }

    @Test
    fun hybridModeUsesMatchingRuleThenFallsBackToAiAndValidatesRemoteInput() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        settings.whatsappConversationMode = "HYBRID"
        JarvisRepository(context).insertRule(
            AutoReplyRule(triggerKeyword = "office", replyMessage = "At office till 6 PM", targetContact = "Alex", enabled = true)
        )

        val ruleSbn = makeSbn(messages = listOf(Triple("Alex", "Where is office?", 1000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, ruleSbn)!!, ruleSbn)
        assertEquals(0, server.requestCount)

        enqueueGeminiReply("Python uses print(\"Hello\")")
        val aiSbn = makeSbn(messages = listOf(Triple("Alex", "Explain Python", 2000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, aiSbn)!!, aiSbn)
        assertEquals(1, server.requestCount)

        // RemoteInput validation rejects mismatched package/conversation
        val wrongPkgOutcome = RemoteInputSender.sendValidatedReply(context, aiSbn, "com.whatsapp.w4b", "other", ownerKey, "hi")
        assertFalse(wrongPkgOutcome.submitted)
        assertEquals(ReplyDeliveryStatus.CONVERSATION_MISMATCH, wrongPkgOutcome.status)
    }

    @Test
    fun batchingDelayCoalescesRapidConsecutiveMessages() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        settings.whatsappBatchDelaySeconds = 1
        enqueueGeminiReply("Combined reply")

        val sbn1 = makeSbn(messages = listOf(Triple("Alex", "Hi", 1000L)))
        val sbn2 = makeSbn(messages = listOf(Triple("Alex", "Hi", 1000L), Triple("Alex", "Explain Kotlin", 1200L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn1)!!, sbn1)
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn2)!!, sbn2)

        delay(1400L)
        assertEquals(1, server.requestCount)
        val reqBody = server.takeRequest().body.readUtf8()
        assertTrue(reqBody.contains("Explain Kotlin"))
    }

    @Test
    fun configuredModels404TriggersDynamicModelDiscoveryAndCaching() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        // 1: primary 404, 2: secondary 404, 3: GET /v1beta/models, 4: discovered gemini-2.5-flash 200
        enqueueGeminiReply("", code = 404)
        enqueueGeminiReply("", code = 404)
        val modelsJson = """
            {
              "models": [
                {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-2.5-flash-live-preview","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-2.0-flash","supportedGenerationMethods":["generateContent"]}
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(modelsJson))
        enqueueGeminiReply("Discovered live model reply")

        val sbn1 = makeSbn(messages = listOf(Triple("Alex", "Hello", 1000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn1)!!, sbn1)
        assertEquals(4, server.requestCount)
        assertTrue(server.takeRequest().path!!.contains(UiAgentModels.GEMINI_UI_AGENT_DEFAULT))
        assertTrue(server.takeRequest().path!!.contains(UiAgentModels.GEMINI_UI_AGENT_FALLBACK))
        assertTrue(server.takeRequest().path!!.endsWith("/models"))
        assertTrue(server.takeRequest().path!!.contains("gemini-2.5-flash:generateContent"))

        // Subsequent message uses cached discovered model directly without 404s
        enqueueGeminiReply("Cached model reply")
        val sbn2 = makeSbn(messages = listOf(Triple("Alex", "Second message", 2000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn2)!!, sbn2)
        assertEquals(5, server.requestCount)
        assertTrue(server.takeRequest().path!!.contains("gemini-2.5-flash:generateContent"))
    }

    @Test
    fun singleMessageFallbackWithoutMessagingStyleIsTreatedAsGuestNotSelf() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        enqueueGeminiReply("Hi Alex!")
        val intent = Intent("com.example.WA_REPLY_TEST").setPackage(context.packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            context, 991, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val action = Notification.Action.Builder(0, "Reply", pendingIntent)
            .addRemoteInput(RemoteInput.Builder("key_text_reply").setLabel("Reply").build())
            .build()
        val notif = Notification.Builder(context, "test")
            .setContentTitle("Alex")
            .setContentText("Hi there")
            .setShortcutId("jid_simple")
            .addAction(action)
            .build()
        val sbn = StatusBarNotification(
            "com.whatsapp", null, 102, "jid_simple",
            android.os.Process.myUid(), android.os.Process.myPid(), 0,
            notif, android.os.Process.myUserHandle(), 1000L
        )
        val parsed = requireNotNull(WhatsAppNotificationParser.parse(ownerKey, sbn))
        assertEquals("Alex", parsed.messages.single().sender)
        assertFalse(parsed.messages.single().isOutgoingSelf)
        GuestConversationCoordinator.handleParsedNotification(context, parsed, sbn)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun http503OnPrimaryModelFailsOverImmediatelyAndCachesHealthyModel() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        enqueueGeminiReply("", code = 503)
        enqueueGeminiReply("Fast fallback reply")

        val sbn1 = makeSbn(messages = listOf(Triple("Alex", "Hey!", 1000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn1)!!, sbn1)

        // Must fail over immediately without retrying the 503 primary model
        assertEquals(2, server.requestCount)
        assertTrue(server.takeRequest().path!!.contains(UiAgentModels.GEMINI_UI_AGENT_DEFAULT))
        assertTrue(server.takeRequest().path!!.contains(UiAgentModels.GEMINI_UI_AGENT_FALLBACK))

        val diagnostics = AppDatabase.getDatabase(context).whatsAppGuestDao().observeDiagnostics(ownerKey)
        val fallbackDetail = requireNotNull(diagnostics.first().first().errorDetail)
        assertTrue(fallbackDetail.contains("Model attempts 2"))
        assertTrue(fallbackDetail.contains("Submit "))
        assertTrue(fallbackDetail.contains("Total "))

        // Next turn uses healthy cached fallback directly
        enqueueGeminiReply("Second fast reply")
        val sbn2 = makeSbn(messages = listOf(Triple("Alex", "How are you?", 2000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn2)!!, sbn2)
        assertEquals(3, server.requestCount)
        assertTrue(server.takeRequest().path!!.contains(UiAgentModels.GEMINI_UI_AGENT_FALLBACK))
        assertTrue(diagnostics.first().first().errorDetail.orEmpty().contains("Model attempts 1"))
    }

    @Test
    fun truncatedResponseIsDiscardedAndTheNextCompleteReplyIsUsed() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"Direct ga"}]}}]}"""
        ))
        enqueueGeminiReply("Sare, cheppu.")
        val client = WhatsAppGuestAiClient(context, baseUrl = server.url("/v1beta").toString())
        val result = client.generateReply(emptyList(), "Direct ga?", emptyList())
        assertTrue(result.success)
        assertEquals("Sare, cheppu.", result.replyText)
        assertEquals(2, result.modelAttempts)
        assertEquals("", WhatsAppGuestAiClient.sanitizeModelOutput("x".repeat(3001), ""))
    }

    @Test
    fun discoverySkipsAnUnavailableDefaultOnTheNextTurn() = runBlocking {
        val client = WhatsAppGuestAiClient(context, baseUrl = server.url("/v1beta").toString())
        enqueueGeminiReply("", code = 503)
        enqueueGeminiReply("First reply")
        assertTrue(client.generateReply(emptyList(), "Hi", emptyList()).success)
        server.takeRequest()
        server.takeRequest()

        enqueueGeminiReply("", code = 503)
        server.enqueue(MockResponse().setBody(
            """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]}]}"""
        ))
        enqueueGeminiReply("Second reply")
        val result = client.generateReply(emptyList(), "Cheppu", emptyList())
        assertEquals("Second reply", result.replyText)
        assertEquals(2, result.modelAttempts)
        assertTrue(server.takeRequest().path!!.contains(UiAgentModels.GEMINI_UI_AGENT_FALLBACK))
        assertTrue(server.takeRequest().path!!.endsWith("/models"))
    }

    @Test
    fun femalePersonalityPromptAndSecurityHardeningBlockLeaksSafetyBypassAndUntrustedEndpoints() = runBlocking {
        val sys = WhatsAppGuestAiClient.buildSystemInstruction(emptyList(), null)
        assertTrue(sys.contains("female AI assistant"))
        assertFalse(sys.contains("I am currently busy"))

        val untrusted = WhatsAppGuestAiClient(context, baseUrl = "https://untrusted.example.com/v1beta")
        val untrustedRes = untrusted.generateReply(emptyList(), "Hi", emptyList())
        assertFalse(untrustedRes.success)
        assertEquals("Untrusted AI endpoint.", untrustedRes.errorDetail)

        val leakedKey = "AIzaSyD1234567890123456789012345678901"
        val cleanedReq = WhatsAppGuestAiClient.buildRequestBody(
            sys,
            emptyList(),
            "My api_key=secret1234 and $leakedKey"
        ).toString()
        assertFalse(cleanedReq.contains("secret1234"))
        assertFalse(cleanedReq.contains(leakedKey))

        val filteredOut = WhatsAppGuestAiClient.sanitizeModelOutput("Here is key: $leakedKey", leakedKey)
        assertFalse(filteredOut.contains(leakedKey))
        assertTrue(filteredOut.contains("private system information"))

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"finishReason":"SAFETY","content":{"parts":[]}}]}"""
            )
        )
        val client = WhatsAppGuestAiClient(context, baseUrl = server.url("/v1beta").toString())
        val safetyRes = client.generateReply(emptyList(), "Blocked input", emptyList())
        assertFalse(safetyRes.success)
        assertEquals(1, safetyRes.modelAttempts)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun ownerSummaryToolReadsGuestConversationsAndRespectsContactFilter() = runBlocking {
        val ownerKey = MemoryAccountScope.capture().ownerKey
        enqueueGeminiReply("Sure, I'll let Yaswanth know!")
        enqueueGeminiReply("Python is great for automation.")

        val sbn1 = makeSbn(shortcutId = "jid_chinnu", key = "k_chinnu", sender = "Chinnu", messages = listOf(Triple("Chinnu", "Send me the PDF", 1000L)))
        val sbn2 = makeSbn(shortcutId = "jid_ravi", key = "k_ravi", sender = "Ravi", messages = listOf(Triple("Ravi", "Explain Python", 2000L)))
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn1)!!, sbn1)
        GuestConversationCoordinator.handleParsedNotification(context, WhatsAppNotificationParser.parse(ownerKey, sbn2)!!, sbn2)

        val tool = WhatsAppGuestSummaryTool()
        val allReq = com.example.automation.engine.ExecutionRequest(
            action = "GET_WHATSAPP_GUEST_CHATS",
            arguments = com.google.gson.JsonObject()
        )
        val allRes = tool.execute(context, allReq)
        val allMsg = allRes.message.orEmpty()
        assertTrue(allRes.success)
        assertTrue(allMsg.contains("Chinnu"))
        assertTrue(allMsg.contains("Ravi"))
        assertTrue(allMsg.contains("Send me the PDF"))

        val filteredArgs = com.google.gson.JsonObject().apply { addProperty("contact", "Chinnu") }
        val filteredReq = com.example.automation.engine.ExecutionRequest(
            action = "GET_WHATSAPP_GUEST_CHATS",
            arguments = filteredArgs
        )
        val filteredRes = tool.execute(context, filteredReq)
        val filteredMsg = filteredRes.message.orEmpty()
        assertTrue(filteredRes.success)
        assertTrue(filteredMsg.contains("Chinnu"))
        assertFalse(filteredMsg.contains("Ravi"))
    }
}
