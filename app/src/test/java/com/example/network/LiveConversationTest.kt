package com.example.network

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveConversationTest {
    private val history = LiveSessionState()
    private val users = mutableListOf<String>()
    private val assistant = mutableListOf<String>()
    private fun client() = GeminiWebSocketClient("", onMessageReceived = assistant::add,
        onAudioReceived = {}, onConnectionError = {}, onConnectionStateChanged = {},
        onExecuteAutomation = { error("Unexpected device operation") }, onUserTranscription = users::add,
        sessionState = history)

    @Test fun clarificationSurvivesFreshConnectionWithoutIssuingAnotherCommand() {
        val c = client()
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"Alarm "}}}""")
        assertTrue(users.isEmpty())
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"7 ki pettu","finished":true}}}""")
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"finished":true}}}""")
        c.handleIncomingMessage("""{"serverContent":{"outputTranscription":{"text":"AM or PM?"},"turnComplete":true}}""")
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"AM","finished":true}}}""")
        assertEquals(listOf("Alarm 7 ki pettu", "AM"), users)
        val fresh = client().buildSetupMessage()
        listOf("Alarm 7 ki pettu", "AM or PM?", "User AM").forEach { assertTrue(fresh.contains(it)) }
        history.reset()
        assertFalse(client().buildSetupMessage().contains("Alarm 7 ki pettu"))
    }

    @Test fun unfinishedTeluguDeltasCommitOnceAtTurnBoundary() {
        val c = client()
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"ఎలా "}}}""")
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"ఉన్నావు?"}}}""")
        c.handleIncomingMessage("""{"serverContent":{"generationComplete":true}}""")
        assertTrue(users.isEmpty())
        repeat(2) { c.handleIncomingMessage("""{"serverContent":{"turnComplete":true}}""") }
        assertEquals(listOf("ఎలా ఉన్నావు?"), users)
    }

    @Test fun fallbackOnlyForModelAvailability() {
        assertTrue(GeminiWebSocketClient.unavailableModel(1008, "Model not found"))
        assertTrue(GeminiWebSocketClient.unavailableModel(1008, "No access to this model"))
        assertFalse(GeminiWebSocketClient.unavailableModel(1008, "API key invalid"))
        assertFalse(GeminiWebSocketClient.unavailableModel(1011, "Internal server failure"))
    }

    @Test fun alternateIdsForSameActionExecuteOncePerUserTurn() = kotlinx.coroutines.test.runTest {
        var calls = 0
        val c = GeminiWebSocketClient("", onMessageReceived = {}, onAudioReceived = {},
            onConnectionError = {}, onConnectionStateChanged = {}, onExecuteAutomation = {
                calls++
                """{"success":true}"""
            }, clientScope = this)
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"Set an alarm for seven AM","finished":true}}}""")
        for (id in listOf("one", "two")) {
            c.handleIncomingMessage("""{"toolCall":{"functionCalls":[{"id":"$id","name":"set_alarm","args":{"hour":7,"minutes":0}}]}}""")
        }
        testScheduler.runCurrent()
        assertEquals(1, calls)
        c.disconnect()
    }

    @Test fun interruptedFramesCannotAppendTextToNextResponse() {
        val c = client()
        c.handleIncomingMessage("""{"serverContent":{"outputTranscription":{"text":"First"}}}""")
        c.handleIncomingMessage("""{"serverContent":{"interrupted":true}}""")
        c.handleIncomingMessage("""{"serverContent":{"outputTranscription":{"text":"obsolete"},"turnComplete":true}}""")
        c.handleIncomingMessage("""{"serverContent":{"outputTranscription":{"text":"Second"},"turnComplete":true}}""")
        assertEquals(listOf("First", "Second"), assistant)
    }

    @Test fun voiceToolCallDuringLiveVisionWaitsForCompletedSpeechInsteadOfBlocking() = kotlinx.coroutines.test.runTest {
        var calls = 0
        val id = com.example.voice.vision.LiveVision.begin()!!
        com.example.voice.vision.LiveVision.transition(id, com.example.voice.vision.SharePhase.ACTIVE)
        val c = GeminiWebSocketClient("", onMessageReceived = {}, onAudioReceived = {},
            onConnectionError = {}, onConnectionStateChanged = {}, onExecuteAutomation = {
                calls++
                """{"success":true}"""
            }, clientScope = this)
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"WhatsApp open "}}}""")
        c.handleIncomingMessage("""{"toolCall":{"functionCalls":[{"id":"open-1","name":"open_app","args":{"app_name":"WhatsApp"}}]}}""")
        c.handleIncomingMessage("""{"serverContent":{"inputTranscription":{"text":"chey","finished":true}}}""")
        testScheduler.runCurrent()
        assertEquals(1, calls)
        c.disconnect()
    }
}
