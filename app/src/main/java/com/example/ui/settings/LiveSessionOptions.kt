package com.example.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.registry.ServiceRegistry
import com.example.core.registry.ServiceType
import com.example.voice.assistant.ConnectionManager
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@Composable
internal fun LiveSessionOptions(state: SettingsUiState, vm: SettingsViewModel) {
    val ctx = LocalContext.current
    var voice by remember(state.liveVoiceName) { mutableStateOf(state.liveVoiceName) }
    Text("Gemini 4 Live")
    Row {
        listOf("AUTO", "FAST", "DEEP").forEach { mode ->
            FilterChip(selected = state.modelRoutingMode == mode, onClick = { vm.updateModelRoutingMode(mode) }, label = { Text(mode) })
        }
    }
    if (state.modelRoutingMode == "DEEP") {
        Row {
            listOf("LOW", "MEDIUM", "HIGH").forEach { level ->
                FilterChip(selected = state.thinkingLevel == level, onClick = { vm.updateThinkingLevel(level) }, label = { Text(level) })
            }
        }
    }
    OutlinedTextField(value = voice, onValueChange = { voice = it }, singleLine = true,
        label = { Text("Preset name or replicated voice ID") })
    Row {
        TextButton(onClick = { vm.updateLiveVoiceName(voice.trim()) }, enabled = voice.isNotBlank() && voice.trim() != state.liveVoiceName) { Text("Save voice") }
        TextButton(onClick = { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
            Uri.parse("https://aistudio.google.com/live?model=gemini-4-live"))) }) { Text("Browse voices") }
    }
    Text("Voice and thinking settings apply on the next connection.")
    ReplicateVoice(state.geminiApiKey, vm::updateLiveVoiceName)
    var manager by remember { mutableStateOf(ServiceRegistry.get<ConnectionManager>(ServiceType.LIVE_CONNECTION)) }
    var message by remember { mutableStateOf("") }
    var camera by remember { mutableStateOf(false) }
    val sharing = manager?.sharingScreen?.collectAsState()?.value == true
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        camera = granted && manager?.supportsProactiveVideo() == true
        if (!granted) message = "Camera permission is required."
    }
    fun connection(): ConnectionManager? {
        manager = ServiceRegistry.get<ConnectionManager>(ServiceType.LIVE_CONNECTION)
        return manager?.takeIf { it.supportsProactiveVideo() }.also {
            message = if (it == null) "Start a Gemini 4 Live voice session first." else ""
        }
    }
    Text("Proactive video sends shared frames to Google during your Live session.")
    TextButton(enabled = !camera, onClick = {
        if (sharing) manager?.stopScreenSharing()
        else connection()?.let { if (!it.startScreenSharing()) message = "Screen sharing could not start." }
    }) { Text(if (sharing) "Stop screen sharing" else "Share screen for 60 seconds") }
    TextButton(enabled = !sharing, onClick = {
        if (camera) camera = false
        else if (connection() != null) {
            if (ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true
            else permission.launch(Manifest.permission.CAMERA)
        }
    }) { Text(if (camera) "Stop camera" else "Share camera preview") }
    if (camera) manager?.let { LiveCamera(it) { camera = false } }
    if (message.isNotEmpty()) Text(message)
}

@Composable
private fun LiveCamera(manager: ConnectionManager, stop: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember(ctx) { LifecycleCameraController(ctx).apply { setEnabledUseCases(0) } }
    val preview = remember(ctx) { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(owner, controller) {
        controller.bindToLifecycle(owner)
        preview.controller = controller
        onDispose { preview.controller = null; controller.unbind() }
    }
    AndroidView(factory = { preview }, modifier = Modifier.fillMaxWidth().height(180.dp))
    LaunchedEffect(manager, preview) {
        while (manager.supportsProactiveVideo() && owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            preview.bitmap?.let { bitmap ->
                val frame = withContext(Dispatchers.Default) {
                    ByteArrayOutputStream().use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 75, stream)
                        stream.toByteArray()
                    }
                }
                if (owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) manager.sendVideoFrame(frame)
            }
            delay(1000)
        }
        stop()
    }
}
