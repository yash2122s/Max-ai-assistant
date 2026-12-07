package com.example.voice.vision

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class SharePhase(val label: String, val sharing: Boolean = false) {
    OFF("Screen Share off"), REQUESTING("Requesting permission", true), STARTING("Starting screen sharing", true),
    ACTIVE("Observing shared screen", true), PAUSED("Sharing paused", true), RECONNECTING("Reconnecting", true),
    STOPPED("Screen sharing stopped"), ERROR("Screen sharing failed")
}

/** Each consent grant belongs to one generation. Reject callbacks from older sessions. */
object LiveVision {
    private val mutablePhase = MutableStateFlow(SharePhase.OFF)
    val phase = mutablePhase.asStateFlow()
    private var generation = 0L
    private var latest: ByteArray? = null
    private var detail = false
    private var refresh: (() -> Unit)? = null

    @Synchronized fun onRefresh(id: Long, action: () -> Unit) {
        if (owns(id)) refresh = action
    }

    @Synchronized fun network(connected: Boolean) {
        if (phase.value !in setOf(SharePhase.ACTIVE, SharePhase.PAUSED, SharePhase.RECONNECTING)) return
        if (!connected) transition(generation, SharePhase.RECONNECTING) else refresh?.invoke()
    }

    @Synchronized fun begin(): Long? {
        if (phase.value.sharing) return null
        generation++
        detail = false
        mutablePhase.value = SharePhase.REQUESTING
        return generation
    }
    @Synchronized fun owns(id: Long) = generation == id && phase.value.sharing
    @Synchronized fun transition(id: Long, next: SharePhase): Boolean {
        if (!owns(id)) return false
        if (next != SharePhase.ACTIVE) latest = null
        if (!next.sharing) refresh = null
        mutablePhase.value = next
        return true
    }
    @Synchronized fun publish(id: Long, jpeg: ByteArray, send: () -> Boolean): Boolean {
        if (!owns(id) || phase.value != SharePhase.ACTIVE) return false
        if (!send()) return false
        latest = jpeg
        return true
    }
    @Synchronized fun requestDetail(): ByteArray? {
        if (!detail && phase.value == SharePhase.ACTIVE) refresh?.invoke()
        detail = true
        return latest
    }
    @Synchronized fun takeDetail(): Boolean = detail.also { detail = false }
    @Synchronized fun stop(context: Context) {
        if (!phase.value.sharing) return
        generation++
        refresh = null
        latest = null
        mutablePhase.value = SharePhase.STOPPED
        context.stopService(Intent(context, LiveProjectionService::class.java))
    }
}

object LiveMetrics {
    val frames = AtomicLong()
    val skipped = AtomicLong()
    val dropped = AtomicLong()
    val videoBytes = AtomicLong()
    val encodeMs = AtomicLong(-1)
    val connectMs = AtomicLong(-1)
    val audioMs = AtomicLong(-1)
    val toolMs = AtomicLong(-1)
    val duplicates = AtomicLong()
    val reconnects = AtomicLong()
    val interruptions = AtomicLong()
}

internal class FrameChangeFilter {
    private var previous: IntArray? = null
    fun changed(sample: IntArray, threshold: Int): Boolean {
        val last = previous ?: return true
        var changed = 0
        for (i in sample.indices) {
            val a = sample[i]
            val b = last[i]
            val delta = kotlin.math.abs((a shr 16 and 255) - (b shr 16 and 255)) +
                kotlin.math.abs((a shr 8 and 255) - (b shr 8 and 255)) + kotlin.math.abs((a and 255) - (b and 255))
            if (delta > 64 && ++changed >= threshold) return true
        }
        return false
    }
    fun accepted(sample: IntArray) { previous = sample.copyOf() }
    fun reset() { previous = null }
}

internal class ObservationPolicy {
    private var previous: String? = null
    private var lastNotice = -1L
    private val signals = listOf(
        Regex("(?i)\\b(not installed|installation failed|failed|error|denied|unavailable|timed out|conflict|something went wrong|try again|no internet|cannot install|problem parsing|keeps stopping)\\b"),
        Regex("(?i)\\b(warning|permission required|allow .+ to|requires permission|low battery|storage full)\\b"),
        Regex("(?i)\\b(successfully|completed|installation complete)\\b")
    )
    fun event(text: String): String? = signals.firstNotNullOfOrNull { regex ->
        text.lineSequence().firstOrNull(regex::containsMatchIn)?.trim()?.lowercase()?.take(140)
    }
    fun eligible(event: String?, now: Long, cooldown: Long): Boolean {
        if (event == null) previous = null
        return event != null && event != previous && (lastNotice < 0 || now - lastNotice >= cooldown)
    }
    fun announced(event: String, now: Long) { previous = event; lastNotice = now }
}
