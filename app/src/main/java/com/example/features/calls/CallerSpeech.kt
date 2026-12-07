package com.example.features.calls

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun speakCaller(context: Context, prompt: String): Boolean {
    val ready = CompletableDeferred<Int>()
    val finished = CompletableDeferred<Boolean>()
    val speech = TextToSpeech(context.applicationContext) { ready.complete(it) }
    try {
        return withTimeoutOrNull(8000L) {
            if (ready.await() != TextToSpeech.SUCCESS) return@withTimeoutOrNull false
            speech.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { finished.complete(true) }
                override fun onError(id: String?) { finished.complete(false) }
            })
            speech.speak(prompt, TextToSpeech.QUEUE_FLUSH, null, "incoming-call") == TextToSpeech.SUCCESS && finished.await()
        } ?: false
    } finally {
        speech.stop()
        speech.shutdown()
    }
}
