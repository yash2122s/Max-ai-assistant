package com.example.voice.assistant

import com.example.voice.vision.LiveVision
import com.example.voice.vision.LiveMetrics
import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.memory.data.PermanentMemory
import com.example.memory.data.MemoryRepository
import com.example.network.ConnectionState
import com.example.network.GeminiWebSocketClient
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.core.registry.ServiceRegistry
import com.example.core.registry.ServiceType
import kotlinx.coroutines.*
import java.util.ArrayDeque

class ConnectionManager(
    private val context: Context,
    private val onMessageReceived: (String) -> Unit,
    private val onAudioReceived: (ByteArray) -> Unit,
    private val onConnectionStateChanged: (ConnectionState) -> Unit,
    private val onExecuteAutomation: suspend (String) -> String,
    private val onUserTranscription: ((String) -> Unit)? = null,
    private val onInterimTranscription: ((String) -> Unit)? = null,
    private val onInterrupted: (() -> Unit)? = null,
    private val onTurnComplete: (() -> Unit)? = null,
    private val onThoughtSummaryDelta: ((String, String) -> Unit)? = null,
    private val onInteractionStatusChanged: ((String) -> Unit)? = null,
    private val emotionEngine: com.example.emotion.engine.EmotionEngine? = null
) {
    @Volatile private var webSocketClient: GeminiWebSocketClient? = null
    private val liveSessionState = com.example.network.LiveSessionState()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var reconnectJob: Job? = null
    private var reconnectDelayMs = 1000L
    private val MAX_RECONNECT_DELAY_MS = 30000L
    private val memoryRepository = MemoryRepository.getInstance(context)
    @Volatile private var currentMemoriesMarkdown: String = ""
    private var memoryJob: Job? = null
    private var accountGeneration = 0L

    @Volatile var connectionState: ConnectionState = ConnectionState.DISCONNECTED
        private set

    private var reconnectInProgress = false
    private var isExplicitlyDisconnected = true
    private var isNetworkCallbackRegistered = false
    private var connectionGeneration = 0
    private var configuredVoice: String? = null
    private var configuredThinkingLevel: com.example.network.model.LiveThinkingLevel? = null
    private var configuredLanguage: String? = null
    private var configuredModel: String? = null
    private val pendingTextMessages = ArrayDeque<String>()
    private val pendingAudioChunks = ArrayDeque<ByteArray>()
    private var pendingAudioStreamEnd = false
    private val maxPendingAudioChunks = 64

    private val connectivityManager by lazy {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            super.onAvailable(network)
            Log.d("ConnectionManager", "Network restored. Checking reconnection...")
            synchronized(this@ConnectionManager) {
                if ((connectionState == ConnectionState.FAILED || connectionState == ConnectionState.DISCONNECTED) &&
                    !isExplicitlyDisconnected &&
                    !reconnectInProgress) {
                    Log.d("ConnectionManager", "Network back online. Fast-tracking reconnection...")
                    cancelReconnectJob()
                    createNewConnection()
                }
            }
        }
    }

    init {
        observeMemory()
    }

    private fun observeMemory() {
        val generation = accountGeneration
        memoryJob?.cancel()
        memoryJob = scope.launch {
            memoryRepository.memoriesMarkdownFlow.collect { freshMarkdown ->
                synchronized(this@ConnectionManager) {
                    if (generation == accountGeneration) currentMemoriesMarkdown = freshMarkdown
                }
            }
        }
    }

    @Synchronized
    fun resetAccountContext() {
        accountGeneration++
        disconnect()
        currentMemoriesMarkdown = ""
        activeHandoffContext = null
        liveSessionState.reset()
        observeMemory()
    }

    private var isNewSession = true

    @Synchronized
    fun forceReconnect() {
        isExplicitlyDisconnected = false
        registerNetworkCallback()
        createNewConnection(isNew = false)
    }

    @Synchronized
    fun updateLanguage(newLanguage: String): Boolean {
        // The preference is written by SettingsManager; do not wake an idle/worker session.
        val latestLanguage = com.example.data.preferences.SettingsManager(context).languagePreference
        val effectiveLanguage = if (newLanguage == latestLanguage) newLanguage else latestLanguage
        if (isExplicitlyDisconnected || configuredLanguage == effectiveLanguage) return false
        if (webSocketClient?.updateSessionLanguage(effectiveLanguage) == true) {
            configuredLanguage = effectiveLanguage
            return false // Keep the current playback and turn alive.
        }
        val currentModel = webSocketClient?.connectedModelName ?: configuredModel
        liveSessionState.invalidateResumption()
        activeHandoffContext = null
        pendingAudioChunks.clear()
        pendingAudioStreamEnd = false
        cancelReconnectJob()
        reconnectInProgress = false
        isNewSession = true
        createNewConnection(isNew = true, forcedModel = currentModel)
        return true
    }

    private val modelRouter: com.example.network.router.ModelRouter = com.example.network.router.DefaultModelRouter()
    private var activeHandoffContext: com.example.network.model.ModelHandoffContext? = null
    var currentModelMode: com.example.network.model.GeminiModelMode = com.example.network.model.GeminiModelMode.AUTO
        private set

    @Synchronized
    fun connect() {
        if (!isExplicitlyDisconnected && (connectionState == ConnectionState.CONNECTING || connectionState == ConnectionState.CONNECTED)) return
        cancelReconnectJob()
        reconnectInProgress = false
        liveSessionState.reset()
        isExplicitlyDisconnected = false
        isNewSession = true
        registerNetworkCallback()
        createNewConnection(isNew = true)
    }

    @Synchronized
    fun switchModeAndReconnect(targetMode: com.example.network.model.GeminiModelMode, handoff: com.example.network.model.ModelHandoffContext? = null) {
        Log.i("ConnectionManager", "Switching Gemini Model Mode to: $targetMode | Handoff task: ${handoff?.taskId}")
        liveSessionState.invalidateResumption()
        currentModelMode = targetMode
        activeHandoffContext = handoff
        val settings = com.example.data.preferences.SettingsManager(context)
        val targetModel = modelRouter.modelFor(targetMode)
        settings.modelRoutingMode = targetMode.name
        settings.liveVoiceModelName = targetModel
        createNewConnection(isNew = false, forcedModel = targetModel, handoff = handoff)
    }

    @Synchronized
    private fun createNewConnection(
        isNew: Boolean = isNewSession,
        forcedModel: String? = null,
        handoff: com.example.network.model.ModelHandoffContext? = null
    ) {
        ServiceRegistry.register(ServiceType.LIVE_CONNECTION, this)
        destroyOldConnection()
        val currentGen = connectionGeneration

        val settings = com.example.data.preferences.SettingsManager(context)
        val savedKey = settings.geminiApiKey.trim()
        val savedVoice = settings.liveVoiceName
        val savedLanguage = settings.languagePreference
        configuredLanguage = savedLanguage
        val routingPreference = com.example.network.model.GeminiModelMode.fromString(settings.modelRoutingMode)
        val resolvedModel = forcedModel ?: com.example.network.model.GeminiLiveModels.FAST
        val nextMode = com.example.network.model.GeminiModelMode.FAST
        val level = settings.liveThinkingLevel
        if (currentModelMode != nextMode || configuredVoice != savedVoice ||
            (nextMode == com.example.network.model.GeminiModelMode.DEEP && configuredThinkingLevel != level)) {
            liveSessionState.invalidateResumption()
        }
        configuredVoice = savedVoice
        configuredThinkingLevel = level
        currentModelMode = nextMode
        configuredModel = resolvedModel
        val apiKey = savedKey

        val keyPresent = apiKey.isNotEmpty()
        Log.d("GeminiFlow", "[GeminiFlow] key_present=$keyPresent | model=$resolvedModel | mode=$routingPreference")

        if (!keyPresent) {
            Log.w("ConnectionManager", "[SECURITY_GATE] Gemini API Key is missing. Connection blocked. User must configure key in Settings or Onboarding.")
            onMessageReceived("Gemini Live needs your Gemini API key. Open MAX Settings, save the key, then reconnect.")
            handleConnectionStateChange(ConnectionState.DISCONNECTED)
            return
        }

        handleConnectionStateChange(ConnectionState.CONNECTING)

        scope.launch {
            // Memory refresh is independent of the connection/audio startup critical path.
            val markdown = currentMemoriesMarkdown

            synchronized(this@ConnectionManager) {
                // Ensure we only proceed if another connection wasn't started in the meantime
                if (webSocketClient != null || currentGen != connectionGeneration || isExplicitlyDisconnected) return@launch

                val currentEmotion = emotionEngine?.getCurrentState()
                webSocketClient = GeminiWebSocketClient(
                    apiKey = apiKey,
                    voiceName = savedVoice,
                    responseLanguage = savedLanguage,
                    preferredModel = resolvedModel,
                    enableCameraProactivity = cameraProactivity,
                    thinkingLevel = level,
                    sessionState = liveSessionState,
                    memoriesMarkdown = markdown,
                    isNewSession = isNew,
                    emotionState = currentEmotion,
                    handoffContext = handoff ?: activeHandoffContext,
                    onMessageReceived = { msg -> 
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onMessageReceived(msg)
                            }
                        }
                    },
                    onAudioReceived = { audio -> 
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onAudioReceived(audio)
                            }
                        }
                    },
                    onConnectionError = { err ->
                        Log.e("ConnectionManager", "Connection error: ${err.message}")
                    },
                    onConnectionStateChanged = { state ->
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                handleConnectionStateChange(state)
                            }
                        }
                    },
                    onExecuteAutomation = onExecuteAutomation,
                    onInterimTranscription = { interim ->
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onInterimTranscription?.invoke(interim)
                            }
                        }
                    },
                    onUserTranscription = { transcription ->
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onUserTranscription?.invoke(transcription)
                            }
                        }
                    },
                    onInterrupted = { if (currentGen == connectionGeneration) onInterrupted?.invoke() },
                    onTurnComplete = {
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onTurnComplete?.invoke()
                            }
                        }
                    },
                    onThoughtSummaryDelta = { delta, fullSummary ->
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onThoughtSummaryDelta?.invoke(delta, fullSummary)
                            }
                        }
                    },
                    onInteractionStatusChanged = { status ->
                        synchronized(this@ConnectionManager) {
                            if (currentGen == connectionGeneration) {
                                onInteractionStatusChanged?.invoke(status)
                            }
                        }
                    },
                    applicationContext = context.applicationContext
                )
                webSocketClient?.connect()
                webSocketClient?.let { client ->
                    while (pendingTextMessages.isNotEmpty()) client.sendText(pendingTextMessages.removeFirst())
                    while (pendingAudioChunks.isNotEmpty()) client.sendAudio(pendingAudioChunks.removeFirst())
                    if (pendingAudioStreamEnd) {
                        client.sendAudioStreamEnd()
                        pendingAudioStreamEnd = false
                    }
                }
            }
        }
    }

    @Synchronized
    private fun destroyOldConnection() {
        // Invalidate callbacks before closing; close callbacks can be synchronous.
        connectionGeneration++
        webSocketClient?.disconnect()
        webSocketClient = null
    }

    @Synchronized
    private fun handleConnectionStateChange(state: ConnectionState) {
        if (this.connectionState == state) return
        this.connectionState = state
        LiveVision.network(state == ConnectionState.CONNECTED)
        onConnectionStateChanged(state)

        if (state == ConnectionState.CONNECTED) {
            configuredModel = activeModel ?: configuredModel
            reconnectDelayMs = 1000L
            reconnectInProgress = false
            cancelReconnectJob()
        } else if (state == ConnectionState.FAILED || state == ConnectionState.DISCONNECTED) {
            if (!isExplicitlyDisconnected) {
                startReconnectJob()
            }
        }
    }

    private fun startReconnectJob() {
        synchronized(this) {
            if (reconnectInProgress) return
            reconnectInProgress = true
        }

        val settings = com.example.data.preferences.SettingsManager(context)
        if (!settings.hasValidGeminiApiKey()) {
            reconnectInProgress = false
            Log.d("ConnectionManager", "[SECURITY_GATE] Reconnect aborted: No Gemini API Key configured.")
            handleConnectionStateChange(ConnectionState.DISCONNECTED)
            return
        }

        reconnectJob = scope.launch {
            delay(reconnectDelayMs)
            Log.d("ConnectionManager", "Attempting automatic reconnect...")
            
            synchronized(this@ConnectionManager) {
                if (isExplicitlyDisconnected) return@launch
                // Double backoff
                reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(MAX_RECONNECT_DELAY_MS)
                // Unlock the guard right before connection creation
                reconnectInProgress = false
                LiveMetrics.reconnects.incrementAndGet()
                createNewConnection(isNew = false, forcedModel = configuredModel)
            }
        }
    }

    private fun cancelReconnectJob() {
        reconnectJob?.cancel()
        reconnectJob = null
    }

    @Synchronized
    fun sendText(text: String) {
        if (webSocketClient == null) {
            Log.d("ConnectionManager", "WebSocket not connected. Initiating connection for sendText...")
            pendingTextMessages.addLast(text)
            connect()
            return
        }
        webSocketClient?.sendText(text)
    }

    @Synchronized
    fun sendAudio(audio: ByteArray) {
        val client = webSocketClient
        if (client == null) {
            if (pendingAudioChunks.size >= maxPendingAudioChunks) pendingAudioChunks.removeFirst()
            pendingAudioChunks.addLast(audio)
            connect()
            return
        }
        client.sendAudio(audio)
    }

    @Synchronized
    fun sendAudioStreamEnd() {
        val client = webSocketClient
        if (client == null) {
            pendingAudioStreamEnd = true
            connect()
            return
        }
        client.sendAudioStreamEnd()
    }

    @Synchronized
    fun commitAudioTurn() {
        webSocketClient?.commitAudioTurn()
    }

    @Synchronized
    fun sendInterruptionSignal() {
        webSocketClient?.sendInterruptionSignalToServer()
    }

    @Volatile private var cameraProactivity = false
    val activeModel get() = webSocketClient?.connectedModelName

    @Synchronized fun cameraMode(enabled: Boolean) {
        if (cameraProactivity == enabled || isExplicitlyDisconnected) return
        cameraProactivity = enabled
        liveSessionState.invalidateResumption()
        createNewConnection(isNew = false)
    }

    @Synchronized fun sendProjectionFrame(id: Long, jpeg: ByteArray): Boolean =
        LiveVision.publish(id, jpeg) { webSocketClient?.sendVideoFrame(jpeg) == true }

    @Synchronized fun requestScreenObservation(id: Long): Boolean =
        LiveVision.owns(id) && webSocketClient?.requestObservation() == true

    fun noteVoiceActivity() { webSocketClient?.noteVoiceActivity() }

    fun currentTurnIdentity(): String = webSocketClient?.currentTurnIdentity() ?: "${liveSessionState.resumptionVersion()}:0"

    fun supportsProactiveVideo() = webSocketClient?.connectedModelName == com.example.network.model.GeminiLiveModels.FAST

    fun sendVideoFrame(jpegBytes: ByteArray) {
        webSocketClient?.sendVideoFrame(jpegBytes)
    }


    @Synchronized
    fun sendToolResponse(id: String, name: String, responseJsonStr: String, scheduling: String? = null) {
        webSocketClient?.sendToolResponse(id, name, responseJsonStr, scheduling)
    }

    @Synchronized
    fun disconnect() {
        isExplicitlyDisconnected = true
        LiveVision.stop(context)
        cameraProactivity = false
        cancelReconnectJob()
        reconnectInProgress = false
        destroyOldConnection()
        pendingTextMessages.clear()
        pendingAudioChunks.clear()
        pendingAudioStreamEnd = false
        unregisterNetworkCallback()
        handleConnectionStateChange(ConnectionState.DISCONNECTED)
    }

    @Synchronized
    fun suspendForWorkerMode() {
        disconnect()
        Log.i("ConnectionManager", "[WorkerMode] GEMINI_SUSPENDED")
    }

    @Synchronized
    fun resumeFromWorkerMode() {
        isExplicitlyDisconnected = false
        Log.i("ConnectionManager", "[WorkerMode] GEMINI_RESUMED")
        if (connectionState != ConnectionState.CONNECTED && webSocketClient == null) {
            registerNetworkCallback()
            createNewConnection(isNew = false)
        }
    }

    fun destroy() {
        disconnect()
        memoryJob?.cancel()
        memoryJob = null
        scope.cancel()
    }


    private fun registerNetworkCallback() {
        if (isNetworkCallbackRegistered) return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
            isNetworkCallbackRegistered = true
            Log.d("ConnectionManager", "ConnectivityManager.NetworkCallback registered")
        } catch (e: Exception) {
            Log.e("ConnectionManager", "Failed to register network callback", e)
        }
    }

    private fun unregisterNetworkCallback() {
        if (!isNetworkCallbackRegistered) return
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
            isNetworkCallbackRegistered = false
            Log.d("ConnectionManager", "ConnectivityManager.NetworkCallback unregistered")
        } catch (e: Exception) {
            Log.e("ConnectionManager", "Failed to unregister network callback", e)
        }
    }

    fun isConnected(): Boolean {
        return connectionState == ConnectionState.CONNECTED
    }
}
