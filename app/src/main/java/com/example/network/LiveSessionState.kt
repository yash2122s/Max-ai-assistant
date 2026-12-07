package com.example.network

/** In-memory transport continuity only. Durable task/approval truth belongs to AgentTaskStore. */
class LiveSessionState {
    private var model: String? = null
    private var handle: String? = null
    private var resumptionVersion = 0L
    private val history = ArrayDeque<String>()
    private var turnSequence = 0L

    @Synchronized fun nextTurn(): Long = ++turnSequence

    @Synchronized fun remember(role: String, content: String) {
        if (content.isBlank()) return
        if (history.size == 16) history.removeFirst()
        history.addLast(role + " " + content.take(450).replace('\n', ' '))
    }

    @Synchronized fun historyForFreshConnection(): String = history.joinToString("\n")

    private val calls = linkedMapOf<String, String>()
    private val results = mutableMapOf<String, String>()

    @Synchronized
    fun updateResumption(modelName: String, update: SessionResumptionUpdate) {
        model = modelName
        handle = update.newHandle?.takeIf { update.resumable && it.isNotBlank() }
    }

    @Synchronized
    fun resumptionVersion(): Long = resumptionVersion

    /** A late update from a socket created before a configuration change must not restore its handle. */
    @Synchronized
    fun updateResumptionIfCurrent(version: Long, modelName: String, update: SessionResumptionUpdate) {
        if (version == resumptionVersion) updateResumption(modelName, update)
    }

    /** Keep executed-call IDs/results across configuration changes to avoid replaying side effects. */
    @Synchronized
    fun invalidateResumption() {
        resumptionVersion++
        model = null
        handle = null
    }

    @Synchronized
    fun resumptionHandle(modelName: String): String? = handle?.takeIf { model == modelName }

    /** Never evict an executed call to make room: that could replay an irreversible action. */
    @Synchronized
    fun reserveCall(id: String, signature: String): Boolean {
        if (id.isBlank() || calls.containsKey(id) || calls.size >= MAX_CALLS) return false
        calls[id] = signature
        return true
    }

    @Synchronized
    fun resultFor(id: String, signature: String): String? = results[id]?.takeIf { calls[id] == signature }

    @Synchronized
    fun recordResult(id: String, result: String) {
        if (id in calls) results[id] = result
    }

    @Synchronized
    fun reset() {
        resumptionVersion++
        model = null
        handle = null
        history.clear()
        calls.clear()
        results.clear()
    }

    companion object { private const val MAX_CALLS = 512 }
}
