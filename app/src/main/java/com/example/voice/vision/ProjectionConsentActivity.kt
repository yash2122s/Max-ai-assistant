package com.example.voice.vision

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class ProjectionConsentActivity : ComponentActivity() {
    private var lease = -1L
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val grant = result.data
        if (result.resultCode == Activity.RESULT_OK && grant != null && LiveVision.transition(lease, SharePhase.STARTING)) {
            try {
                ContextCompat.startForegroundService(this, Intent(this, LiveProjectionService::class.java)
                    .putExtra("lease", lease).putExtra("grant", grant))
            } catch (_: RuntimeException) { LiveVision.transition(lease, SharePhase.ERROR) }
        } else LiveVision.transition(lease, SharePhase.STOPPED)
        finish()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        lease = intent.getLongExtra("lease", -1)
        if (!LiveVision.owns(lease)) { finish(); return }
        if (state == null) try {
            consent.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        } catch (_: RuntimeException) { LiveVision.transition(lease, SharePhase.ERROR); finish() }
    }
}
