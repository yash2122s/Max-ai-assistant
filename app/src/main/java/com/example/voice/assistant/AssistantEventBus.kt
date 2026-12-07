package com.example.voice.assistant

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed class AssistantEvent {
    data class TextTranscribed(
        val role: String,
        val text: String,
        val ownerKey: String = com.example.memory.account.MemoryAccountScope.capture().ownerKey,
        val persist: Boolean = true,
        val turnId: String? = null,
        val eventId: String = java.util.UUID.randomUUID().toString()
    ) : AssistantEvent()
    data class ResponseChunk(
        val text: String,
        val ownerKey: String = com.example.memory.account.MemoryAccountScope.capture().ownerKey
    ) : AssistantEvent()
    data class TurnComplete(
        val fullText: String = "",
        val ownerKey: String = com.example.memory.account.MemoryAccountScope.capture().ownerKey
    ) : AssistantEvent()
    data class AudioRmsChanged(val rms: Float) : AssistantEvent()
    data class ToolProgress(val toolName: String, val status: String) : AssistantEvent()
    data class NeedsUserInput(
        val stepId: String,
        val question: String,
        val options: List<String> = emptyList(),
        val targetParam: String? = null,
        val ownerKey: String = com.example.memory.account.MemoryAccountScope.capture().ownerKey
    ) : AssistantEvent()
    data class ErrorOccurred(
        val errorType: ErrorType,
        val message: String,
        val ownerKey: String = com.example.memory.account.MemoryAccountScope.capture().ownerKey
    ) : AssistantEvent()
    data class ConnectionStateChanged(val state: com.example.network.ConnectionState) : AssistantEvent()
    data class ThoughtSummaryDelta(val delta: String, val fullSummary: String) : AssistantEvent()
    data class InteractionStatusChanged(val status: String) : AssistantEvent()
}


enum class ErrorType {
    NETWORK,
    PERMISSION,
    TOOL,
    AUDIO,
    GENERIC
}

object AssistantEventBus {
    private val _events = MutableSharedFlow<AssistantEvent>(replay = 0, extraBufferCapacity = 100)
    val events: SharedFlow<AssistantEvent> = _events.asSharedFlow()

    fun emit(event: AssistantEvent) {
        _events.tryEmit(event)
    }
}
