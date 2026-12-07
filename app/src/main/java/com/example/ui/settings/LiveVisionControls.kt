package com.example.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.core.registry.ServiceRegistry
import com.example.core.registry.ServiceType
import com.example.voice.assistant.ConnectionManager
import com.example.voice.vision.*
import kotlinx.coroutines.delay

@Composable
fun ScreenShareButton(modifier: Modifier = Modifier, enabled: Boolean = true) {
    val ctx = LocalContext.current
    val phase by LiveVision.phase.collectAsState()
    var message by remember { mutableStateOf("") }
    Column(modifier) {
        FilledTonalButton(enabled = enabled || phase.sharing, onClick = {
            message = ""
            if (phase.sharing) LiveVision.stop(ctx)
            else if (!com.example.core.lifecycle.MaxRuntimeManager.isMaxEnabled(ctx)) {
                message = "Turn on MAX to share your screen."
            } else if (com.example.voice.assistant.AssistantLifecycleManager.mode.value != com.example.voice.assistant.AssistantMode.STANDALONE) {
                message = "Screen sharing requires standalone mode."
            } else if ((ctx.applicationContext as? com.example.MyApplication)?.entitlementGate?.canStartVoiceSession()?.isAllowed != true) {
                message = "A signed-in MAX voice session is required."
            } else if (!com.example.data.preferences.SettingsManager(ctx).hasValidGeminiApiKey()) {
                message = "Set a Gemini API key in Settings to use Live Vision."
            } else LiveVision.begin()?.let { lease ->
                try {
                    com.example.voice.assistant.AssistantSessionManager.getEngine(ctx).start()
                    ctx.startActivity(Intent(ctx, ProjectionConsentActivity::class.java)
                        .putExtra("lease", lease).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: RuntimeException) { LiveVision.transition(lease, SharePhase.ERROR) }
            }
        }) { Text(if (phase.sharing) "Stop sharing · " + phase.label else "Share screen with Gemini") }
        if (message.isNotEmpty()) Text(message)
        else if (phase == SharePhase.ERROR || phase == SharePhase.STOPPED) Text(phase.label)
    }
}

@Composable
internal fun LiveVisionOptions() {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("live_vision", Context.MODE_PRIVATE) }
    var proactive by remember { mutableStateOf(prefs.getBoolean("observations", true)) }
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text("Live Vision settings") }
    if (expanded) {
        Text("Proactive observations")
        Switch(checked = proactive, onCheckedChange = {
            proactive = it
            prefs.edit().putBoolean("observations", it).apply()
        })
        VisionChoice("Quality", listOf("Auto", "Low", "Standard", "High"), prefs.getString("quality", "Auto") ?: "Auto") {
            prefs.edit().putString("quality", it).apply()
        }
        val sensitivities = mapOf("Low" to 10, "Standard" to 4, "High" to 1)
        VisionChoice("Sensitivity", sensitivities.keys.toList(), sensitivities.entries.firstOrNull {
            it.value == prefs.getInt("threshold", 4) }?.key ?: "Standard") {
            prefs.edit().putInt("threshold", sensitivities.getValue(it)).apply()
        }
        VisionChoice("Cooldown (seconds)", listOf("15", "30", "60", "120"), prefs.getInt("cooldown", 30).toString()) {
            prefs.edit().putInt("cooldown", it.toInt()).apply()
        }
    }
    var diagnostics by remember { mutableStateOf(false) }
    TextButton(onClick = { diagnostics = !diagnostics }) { Text("Live diagnostics") }
    if (diagnostics) {
        val phase by LiveVision.phase.collectAsState()
        val report by produceState("", phase) {
            fun ms(n: Long) = if (n < 0) "—" else "$n ms"
            while (true) {
                val model = ServiceRegistry.get<ConnectionManager>(ServiceType.LIVE_CONNECTION)?.activeModel
                val heap = Runtime.getRuntime()
                value = listOf(
                    model ?: "Disconnected", phase.label,
                    "Thinking · " + when (model) { null -> "—"; "gemini-4-live" -> "Minimal (default)"; else -> "Model default" },
                    "Connection · " + ms(LiveMetrics.connectMs.get()),
                    "Speech end to audio · " + ms(LiveMetrics.audioMs.get()),
                    "Tool · " + ms(LiveMetrics.toolMs.get()),
                    "Capture and encode · " + ms(LiveMetrics.encodeMs.get()),
                    "Frames · " + LiveMetrics.frames.get() + " sent, " + LiveMetrics.skipped.get() + " unchanged, " + LiveMetrics.dropped.get() + " dropped",
                    "Video payload · " + LiveMetrics.videoBytes.get() + " base64 bytes",
                    "Duplicate events · " + LiveMetrics.duplicates.get(),
                    "Reconnects · " + LiveMetrics.reconnects.get() + "   Interruptions · " + LiveMetrics.interruptions.get(),
                    "App heap · " + (heap.totalMemory() - heap.freeMemory()) / 1048576 + " MiB"
                ).joinToString("\n")
                delay(1000)
            }
        }
        Text(report, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun VisionChoice(label: String, choices: List<String>, initial: String, save: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(initial) }
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { open = true }) { Text("$label · $value") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { choice -> DropdownMenuItem(text = { Text(choice) }, onClick = {
                value = choice
                open = false
                save(choice)
            }) }
        }
    }
}
