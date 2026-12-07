package com.example.network

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.preferences.SettingsManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class FastLiveDeviceTest {
    @Test fun configuredAccountReturnsNativeAudio() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val key = SettingsManager(ctx).geminiApiKey
        assertTrue("Configure the Gemini key in MAX Settings", key.isNotBlank())
        val connected = CountDownLatch(1)
        val audio = CountDownLatch(1)
        val first = AtomicLong()
        val started = System.nanoTime()
        val client = GeminiWebSocketClient(key, onMessageReceived = {}, onAudioReceived = {
            if (it.isNotEmpty()) { first.compareAndSet(0, System.nanoTime()); audio.countDown() }
        }, onConnectionError = {}, onConnectionStateChanged = { if (it == ConnectionState.CONNECTED) connected.countDown() },
            onExecuteAutomation = { """{"success":false,"status":"blocked"}""" })
        client.promptProvider = { "You are a voice connectivity test. Answer the user briefly. Do not use tools." }
        try {
            client.connect()
            assertTrue("No Live setup acknowledgement", connected.await(35, TimeUnit.SECONDS))
            val sent = System.nanoTime()
            Log.i("MaxFastTest", "model=" + client.connectedModelName + " setup_ms=" + (sent - started) / 1_000_000)
            client.sendText("Say hello in Telugu.")
            assertTrue("No native PCM response", audio.await(35, TimeUnit.SECONDS))
            Log.i("MaxFastTest", "text_to_audio_ms=" + (first.get() - sent) / 1_000_000)
        } finally { client.disconnect() }
    }
}
