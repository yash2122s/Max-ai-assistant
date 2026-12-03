package com.example.ui.settings

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

@Composable
internal fun ReplicateVoice(apiKey: String, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Uri?>(null) }
    var consent by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pickSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { source = it }
    val pickConsent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { consent = it }
    TextButton(enabled = !busy, onClick = { expanded = !expanded }) { Text("Replicate my voice (Tier 3)") }
    if (!expanded) return
    Text("For your own adult voice, choose a 10–30 second speech sample and a separate recording of Google's consent statement. Creating a voice uploads both WAV files and stores the voice in your Google project.")
    TextButton(onClick = {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
            Uri.parse("https://ai.google.dev/gemini-api/docs/voice-replication#consent-phrases-by-language")))
    }) { Text("Read the required consent statement") }
    TextButton(enabled = !busy, onClick = { pickSource.launch(arrayOf("audio/*")) }) {
        Text(if (source == null) "Choose reference WAV" else "Replace reference WAV")
    }
    TextButton(enabled = !busy, onClick = { pickConsent.launch(arrayOf("audio/*")) }) {
        Text(if (consent == null) "Choose consent WAV" else "Replace consent WAV")
    }
    Button(enabled = !busy && apiKey.isNotBlank() && source != null && consent != null && source != consent,
        onClick = {
            val reference = source ?: return@Button
            val agreement = consent ?: return@Button
            busy = true
            status = "Creating voice…"
            scope.launch {
                try {
                    val id = withContext(Dispatchers.IO) { createVoice(context, apiKey, reference, agreement) }
                    select(id)
                    source = null
                    consent = null
                    status = "Voice saved. Reconnect to use it."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status = e.message ?: "Voice creation failed."
                } finally { busy = false }
            }
        }) { Text("Upload recordings and create voice") }
    if (status.isNotEmpty()) Text(status)
}

private fun createVoice(context: Context, key: String, reference: Uri, consent: Uri): String {
    fun audio(uri: Uri): JSONObject {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= 8 * 1024 * 1024) { "Choose a WAV file under 8 MiB." }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: error("Could not read the recording.")
        require(bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "Choose a WAV recording." }
        return JSONObject().put("mime_type", "audio/wav").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
    }
    val voice = JSONObject().put("model", "gemini-3.8-flash-tts").put("type", "replicated")
        .put("display_name", "MAX personal voice")
        .put("replicated", JSONObject().put("source_audio", audio(reference)).put("consent_audio", audio(consent)))
    val body = JSONObject().put("store", true).put("voice", voice)
    val conn = URL("https://generativelanguage.googleapis.com/v1beta/voices").openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 15000
        conn.readTimeout = 90000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body.toString()) }
        val code = conn.responseCode
        check(code in 200..299) { "Google returned HTTP $code. Check project eligibility and both recordings." }
        val result = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val id = result.optString("id").ifBlank { result.optJSONObject("voice")?.optString("id").orEmpty() }
        check(id.startsWith("voice_")) { "Google returned no voice ID. Check your project's voices before retrying." }
        return id
    } finally { conn.disconnect() }
}
