package com.example.voice.assistant

import com.example.automation.approval.ApprovalCoordinator
import com.example.voice.audio.AudioFocusManager
import com.example.voice.audio.AudioPlayer
import com.example.voice.tools.*
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationPipelineRegressionTest {

    @Test
    fun interruptedTurnRejectsLateTextAudioAndCompletionUntilNextTurn() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val audioPlayer = AudioPlayer(AudioFocusManager(ctx))
        val registry = AssistantToolRegistry(ctx, AuthorizationManager(ctx, ExecutionPolicy(CapabilityProvider(ctx))))
        val states = mutableListOf<SessionState>()
        val manager = StreamingResponseManager(
            audioPlayer = audioPlayer,
            toolRegistry = registry,
            onExecuteToolResponse = { _, _, _ -> },
            onStateTransition = { states += it }
        )

        manager.beginTurn()
        manager.handleIncomingText("First")
        manager.discardInterruptedTurn()

        // Late callbacks from interrupted turn must be ignored
        manager.handleIncomingText("stale text")
        manager.handleIncomingAudio(ByteArray(32)) {}
        assertEquals("", manager.handleTurnComplete())
        assertFalse(manager.isAcceptingTurnOutput())

        // New turn re-enables output
        manager.beginTurn()
        assertTrue(manager.isAcceptingTurnOutput())
        manager.handleIncomingText("Fresh reply")
        assertEquals("Fresh reply", manager.handleTurnComplete())
    }

    @Test
    fun unrelatedUtteranceNeverAuthorizesPendingApprovalOrHabit() {
        assertEquals(ApprovalCoordinator.ReplyIntent.OTHER, ApprovalCoordinator.parseReply("What time is it?"))
        assertEquals(ApprovalCoordinator.ReplyIntent.OTHER, ApprovalCoordinator.parseReply("Open YouTube and search music"))
        assertEquals(ApprovalCoordinator.ReplyIntent.APPROVE, ApprovalCoordinator.parseReply("Yes"))
        assertEquals(ApprovalCoordinator.ReplyIntent.DENY, ApprovalCoordinator.parseReply("Cancel"))
    }

    @Test
    fun distinctEventsWithSameTextHaveUniqueEventIds() {
        val first = AssistantEvent.TextTranscribed("You", "Yes")
        val second = AssistantEvent.TextTranscribed("You", "Yes")
        assertNotEquals(first.eventId, second.eventId)
    }
}
