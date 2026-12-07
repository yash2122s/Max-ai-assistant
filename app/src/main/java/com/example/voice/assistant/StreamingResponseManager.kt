package com.example.voice.assistant

import com.example.network.FunctionCall
import com.example.network.ToolDispatcher
import com.example.voice.audio.AudioPlayer
import com.example.voice.tools.AssistantToolRegistry
import org.json.JSONObject
import android.util.Log

class StreamingResponseManager(
    private val audioPlayer: AudioPlayer,
    private val toolRegistry: AssistantToolRegistry,
    private val onExecuteToolResponse: (String, String, String) -> Unit, // id, name, resultJson
    private val onStateTransition: (SessionState) -> Unit
) {
    private val currentTurnText = StringBuilder()
    @Volatile private var acceptingTurnOutput = true
    @Volatile private var turnEpoch = 0L

    fun beginTurn(): Long {
        acceptingTurnOutput = true
        firstAudioLogged = false
        synchronized(currentTurnText) { currentTurnText.clear() }
        return ++turnEpoch
    }

    fun isAcceptingTurnOutput(): Boolean = acceptingTurnOutput

    fun handleIncomingText(text: String) {
        if (!acceptingTurnOutput) return
        val sanitized = com.example.utils.InternalReasoningFilter.sanitizeDelta(text)
        if (sanitized.isEmpty()) return
        AssistantLogger.recordFirstTranscript()
        onStateTransition(SessionState.STREAMING_TEXT)
        val chunkToEmit = synchronized(currentTurnText) {
            val previous = currentTurnText.toString()
            val combined = com.example.ui.home.appendResponseChunk(previous, sanitized)
            val addedDelta = if (combined.startsWith(previous)) {
                combined.substring(previous.length)
            } else {
                sanitized
            }
            currentTurnText.setLength(0)
            currentTurnText.append(combined)
            addedDelta
        }
        AssistantEventBus.emit(AssistantEvent.ResponseChunk(chunkToEmit))
    }

    private var firstAudioLogged = false

    fun handleIncomingAudio(audioData: ByteArray, onRmsChanged: (Float) -> Unit) {
        if (!acceptingTurnOutput) return
        if (!firstAudioLogged) {
            firstAudioLogged = true
            android.util.Log.d("VoiceLatency", "[VoiceLatency] first_audio ts=${System.currentTimeMillis()}")
        }
        AssistantLogger.recordFirstAudioResponse()
        onStateTransition(SessionState.STREAMING_AUDIO)
        audioPlayer.play(audioData, onRmsChanged)
    }

    fun discardInterruptedTurn() {
        acceptingTurnOutput = false
        turnEpoch++
        synchronized(currentTurnText) { currentTurnText.clear() }
        firstAudioLogged = false
        stopAllPlayback()
    }

    fun handleTurnComplete(): String {
        if (!acceptingTurnOutput) {
            synchronized(currentTurnText) { currentTurnText.clear() }
            firstAudioLogged = false
            return ""
        }
        android.util.Log.d("VoiceLatency", "[VoiceLatency] response_complete ts=${System.currentTimeMillis()}")
        android.util.Log.d("GeminiFlow", "[GeminiFlow] thinking_cleared (turn_complete)")
        firstAudioLogged = false
        val fullText = synchronized(currentTurnText) {
            val res = currentTurnText.toString()
            currentTurnText.setLength(0)
            res
        }
        val verifiedText = com.example.automation.engine.truth.ExecutionTruthCoordinator.validateOrCorrectAssistantResponse(fullText)
        if (verifiedText != fullText) {
            android.util.Log.w("StreamingResponseMgr", "Overriding final assembled turn text from '$fullText' to '$verifiedText'")
            stopAllPlayback()
        }
        onStateTransition(SessionState.CONNECTED)
        AssistantEventBus.emit(AssistantEvent.TurnComplete(verifiedText))
        return verifiedText
    }

    fun handleToolCall(callId: String, toolName: String, args: String) {
        onStateTransition(SessionState.TOOL_EXECUTION)
        
        try {
            val dummyCall = FunctionCall(
                name = toolName,
                args = com.google.gson.JsonParser.parseString(args).asJsonObject,
                id = callId
            )

            // Normalize using ToolDispatcher
            val jsonStr = ToolDispatcher.dispatch(dummyCall, "")
            val jsonObj = JSONObject(jsonStr)
            val action = jsonObj.optString("action")
            
            toolRegistry.executeToolAsync(action, jsonObj) { resultJsonStr ->
                onStateTransition(SessionState.WAITING_TOOL_RESULT)
                onExecuteToolResponse(callId, toolName, resultJsonStr)
            }
        } catch (e: Exception) {
            Log.e("StreamingResponseMgr", "Error handling tool call: ${e.message}", e)
            onExecuteToolResponse(callId, toolName, JSONObject().apply {
                put("status", "error")
                put("reason", e.message ?: "Failed parsing tool arguments")
            }.toString())
        }
    }

    fun handleUserSpeaking() {
        discardInterruptedTurn()
        beginTurn()
    }

    fun stopAllPlayback() {
        audioPlayer.stopAndFlush()
    }
}
