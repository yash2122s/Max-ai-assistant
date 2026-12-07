package com.example.utils

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object AudioPlaybackManager {
    private const val TAG = "AudioPlaybackManager"
    private var globalAudioTrack: AudioTrack? = null
    private val _isPlayingFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isPlayingFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _isPlayingFlow.asStateFlow()
    var onPlaybackStateChanged: ((Boolean) -> Unit)? = null

    private data class Chunk(val generation: Long, val bytes: ByteArray)
    private var generation = 0L
    private val audioQueue = java.util.concurrent.LinkedBlockingQueue<Chunk>(64)
    private var workerThread: Thread? = null
    private val lock = Any()

    private fun ensureWorkerRunning() {
        synchronized(lock) {
            if (workerThread == null || !workerThread!!.isAlive) {
                workerThread = Thread({
                    runPlaybackLoop()
                }, "MAX-AudioPlaybackWorker").apply {
                    isDaemon = true
                    priority = Thread.MAX_PRIORITY
                    start()
                }
            }
        }
    }

    private fun runPlaybackLoop() {
        Log.d(TAG, "AudioPlaybackWorker started")
        while (true) {
            try {
                val chunk = audioQueue.poll(if (_isPlayingFlow.value) 400L else 5000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    val wasPlaying = _isPlayingFlow.value
                    synchronized(lock) {
                        if (audioQueue.isEmpty()) {
                            _isPlayingFlow.value = false
                            if (!wasPlaying) {
                                globalAudioTrack?.release()
                                globalAudioTrack = null
                                workerThread = null
                                return
                            }
                        }
                    }
                    if (wasPlaying && !_isPlayingFlow.value) onPlaybackStateChanged?.invoke(false)
                    continue
                }
                var offset = 0
                while (offset < chunk.bytes.size) {
                    var started = false
                    val count = synchronized(lock) {
                        if (chunk.generation != generation) return@synchronized 0
                        ensureAudioTrackInitialized()
                        val track = globalAudioTrack ?: return@synchronized 0
                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                        if (!_isPlayingFlow.value) {
                            _isPlayingFlow.value = true
                            started = true
                        }
                        // At most 20 ms of PCM per write so a barge-in can acquire the lock promptly.
                        track.write(chunk.bytes, offset, minOf(960, chunk.bytes.size - offset), AudioTrack.WRITE_BLOCKING)
                    }
                    if (started) onPlaybackStateChanged?.invoke(true)
                    if (count <= 0) break
                    offset += count
                }
            } catch (e: InterruptedException) {
                // Thread interrupted on stopAndFlush
                break
            } catch (e: Exception) {
                Log.e(TAG, "Error in audio playback loop", e)
            }
        }
        Log.d(TAG, "AudioPlaybackWorker exited")
    }

    private fun ensureAudioTrackInitialized() {
        if (globalAudioTrack == null || globalAudioTrack?.state != AudioTrack.STATE_INITIALIZED) {
            val minBufferSize = AudioTrack.getMinBufferSize(
                24000,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            // Low-latency ~100ms hardware buffer (4096-8192 bytes) prevents underflow without buffering delay
            val bufferSize = (minBufferSize * 2).coerceAtLeast(4096)

            Log.d(TAG, "Initializing AudioTrack at 24kHz mono 16-bit (bufferSize=$bufferSize)")
            globalAudioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(24000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }
    }

    fun play(audioData: ByteArray, onRmsChanged: (Float) -> Unit = {}) {
        if (audioData.isEmpty()) return

        try {
            // Fast RMS computation for visual HUD wave
            val shortsCount = audioData.size / 2
            if (shortsCount > 0) {
                var sum = 0.0
                for (i in 0 until shortsCount) {
                    val low = audioData[i * 2].toInt() and 0xFF
                    val high = audioData[i * 2 + 1].toInt()
                    val sample = ((high shl 8) or low).toShort()
                    sum += sample * sample
                }
                val rms = kotlin.math.sqrt(sum / shortsCount).toFloat()
                val normalizedRms = (rms / 32767f).coerceIn(0f, 1f)
                onRmsChanged(normalizedRms)
                com.example.viewmodel.ChatViewModel.updateRms(normalizedRms)
            }

            // Immediately enqueue PCM chunk for non-blocking asynchronous playback
            synchronized(lock) {
                val chunk = Chunk(generation, audioData)
                if (!audioQueue.offer(chunk)) {
                    audioQueue.poll()
                    audioQueue.offer(chunk)
                }
                ensureWorkerRunning()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error queuing audio chunk", e)
        }
    }

    fun stopAndFlush() {
        try {
            synchronized(lock) {
                generation++
                audioQueue.clear()
                _isPlayingFlow.value = false
                globalAudioTrack?.apply {
                    if (state == AudioTrack.STATE_INITIALIZED) {
                        try {
                            pause()
                            flush()
                        } catch (e: Exception) {
                            Log.w(TAG, "Error pausing/flushing AudioTrack: ${e.message}")
                        }
                    }
                }
            }
            onPlaybackStateChanged?.invoke(false)
            Log.d(TAG, "AudioPlaybackManager queue cleared and AudioTrack flushed")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping audio playback", e)
        }
    }

    fun isPlaying(): Boolean = _isPlayingFlow.value
}

fun playAudioResponse(audioData: ByteArray) {
    AudioPlaybackManager.play(audioData)
}

fun stopAudioResponse() {
    AudioPlaybackManager.stopAndFlush()
}

