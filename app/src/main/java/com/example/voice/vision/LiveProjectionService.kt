package com.example.voice.vision

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.core.registry.ServiceRegistry
import com.example.core.registry.ServiceType
import com.example.voice.assistant.ConnectionManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

class LiveProjectionService : Service() {
    private val thread = HandlerThread("MAX screen frames")
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var bitmap: Bitmap? = null
    private var pixels: ByteBuffer? = null
    private var lease = -1L
    @Volatile private var visible = true
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var sampleScheduled = false
    private var lastSample = -1000L
    private val sample = IntArray(32 * 32)
    private val filter = FrameChangeFilter()
    private val policy = ObservationPolicy()
    private val recognizer = lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var recognizing = false
    private var frameSequence = 0L
    private val stream = ByteArrayOutputStream(128 * 1024)
    private val prefs by lazy { getSharedPreferences("live_vision", MODE_PRIVATE) }
    private lateinit var manager: ConnectionManager

    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
    }

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            LiveVision.transition(lease, SharePhase.STOPPED)
            stopSelf()
        }
        override fun onCapturedContentResize(width: Int, height: Int) {
            worker.post { if (LiveVision.owns(lease)) safely { resize(width, height) } }
        }
        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            if (!isVisible) LiveVision.transition(lease, SharePhase.PAUSED)
            worker.post {
                filter.reset()
                if (isVisible && LiveVision.owns(lease)) safely { resize(sourceWidth, sourceHeight, true) }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            if (intent.getLongExtra("lease", -1) == lease) LiveVision.stop(this)
            if (lease < 0) stopSelf()
            return START_NOT_STICKY
        }
        val id = intent?.getLongExtra("lease", -1) ?: -1
        if (!LiveVision.owns(id) || projection != null) {
            if (projection == null) stopSelf()
            return START_NOT_STICKY
        }
        lease = id
        safely {
            val channel = "max_live_screen"
            if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(channel, "Live screen sharing", NotificationManager.IMPORTANCE_LOW))
            val stop = PendingIntent.getService(this, id.toInt(), Intent(this, LiveProjectionService::class.java)
                .setAction("stop").putExtra("lease", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = NotificationCompat.Builder(this, channel)
                .setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("MAX is sharing your screen with Gemini")
                .setOngoing(true).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(0, "Stop sharing", stop).build()
            ServiceCompat.startForeground(this, 17402, notification,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
            manager = requireNotNull(ServiceRegistry.get<ConnectionManager>(ServiceType.LIVE_CONNECTION))
            val grant = requireNotNull(intent?.getParcelableExtra<Intent>("grant"))
            val session = requireNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, grant))
            projection = session
            session.registerCallback(callback, Handler(Looper.getMainLooper()))
            LiveVision.onRefresh(id) {
                worker.post { if (LiveVision.owns(id)) safely { resize(sourceWidth, sourceHeight, true) } }
            }
            val metrics = resources.displayMetrics
            worker.post { if (LiveVision.owns(id)) safely { resize(metrics.widthPixels, metrics.heightPixels) } }
        }
        return START_NOT_STICKY
    }

    private inline fun safely(block: () -> Unit) {
        try { block() } catch (_: RuntimeException) {
            LiveVision.transition(lease, SharePhase.ERROR)
            stopSelf()
        }
    }

    private fun resize(sourceWidth: Int, sourceHeight: Int, force: Boolean = false) {
        if (sourceWidth <= 0 || sourceHeight <= 0) return
        this.sourceWidth = sourceWidth
        this.sourceHeight = sourceHeight
        val maxEdge = when (prefs.getString("quality", "Auto")) { "Low" -> 800; "High" -> 1600; else -> 1280 }
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(sourceWidth, sourceHeight))
        val w = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        if (!force && reader?.width == w && reader?.height == h) return
        val old = reader
        val next = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = next
        try {
            val density = resources.displayMetrics.densityDpi
            if (display == null) {
                display = requireNotNull(projection?.createVirtualDisplay("MAX Live Vision", w, h, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, next.surface, null, worker))
            } else {
                display?.resize(w, h, density)
                display?.surface = next.surface
            }
            bitmap?.recycle()
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            pixels = ByteBuffer.allocateDirect(w * h * 4)
            filter.reset()
            next.setOnImageAvailableListener({ source ->
                if (source === reader && LiveVision.owns(lease) && !sampleScheduled) {
                    sampleScheduled = true
                    worker.postAtTime({
                        sampleScheduled = false
                        if (LiveVision.owns(lease)) reader?.let { safely { consume(it) } }
                    }, maxOf(SystemClock.uptimeMillis(), lastSample + 1000))
                }
            }, worker)
        } finally { old?.close() }
    }

    private fun consume(source: ImageReader) {
        val now = SystemClock.uptimeMillis()
        source.acquireLatestImage()?.use { image ->
            lastSample = now
            val next = when {
                !visible -> SharePhase.PAUSED
                !manager.isConnected() -> SharePhase.RECONNECTING
                else -> SharePhase.ACTIVE
            }
            if (LiveVision.phase.value != next) filter.reset()
            if (!LiveVision.transition(lease, next) || next != SharePhase.ACTIVE) return
            val plane = image.planes.first()
            val buf = plane.buffer
            val w = image.width
            val h = image.height
            for (i in sample.indices) {
                val off = ((i / 32) * h / 32) * plane.rowStride + ((i % 32) * w / 32) * plane.pixelStride
                sample[i] = ((buf.get(off).toInt() and 255) shl 16) or
                    ((buf.get(off + 1).toInt() and 255) shl 8) or (buf.get(off + 2).toInt() and 255)
            }
            val detail = LiveVision.takeDetail()
            if (!detail && !filter.changed(sample, prefs.getInt("threshold", 4))) {
                LiveMetrics.skipped.incrementAndGet()
                return
            }
            val target = bitmap ?: return
            val packed = pixels ?: return
            packed.clear()
            for (row in 0 until h) {
                val start = row * plane.rowStride
                buf.limit(start + w * 4)
                buf.position(start)
                packed.put(buf)
            }
            packed.flip()
            target.copyPixelsFromBuffer(packed)
            val previousBytes = stream.size()
            stream.reset()
            val quality = when {
                detail -> 85
                prefs.getString("quality", "Auto") == "Low" -> 60
                prefs.getString("quality", "Auto") == "High" -> 80
                previousBytes > 256_000 -> 60
                else -> 72
            }
            if (!target.compress(Bitmap.CompressFormat.JPEG, quality, stream)) return
            val jpeg = stream.toByteArray()
            LiveMetrics.encodeMs.set(SystemClock.uptimeMillis() - now)
            if (manager.sendProjectionFrame(lease, jpeg)) {
                filter.accepted(sample)
                frameSequence++
                LiveMetrics.frames.incrementAndGet()
                LiveMetrics.videoBytes.addAndGet(((jpeg.size + 2L) / 3) * 4)
                if (!recognizing && prefs.getBoolean("observations", true)) observe(target, frameSequence)
            } else LiveMetrics.dropped.incrementAndGet()
        }
    }

    private fun observe(source: Bitmap, sequence: Long) {
        // ML Kit owns this immutable copy until its asynchronous task completes.
        val copy = source.copy(Bitmap.Config.ARGB_8888, false)
        recognizing = true
        recognizer.value.process(InputImage.fromBitmap(copy, 0)).addOnCompleteListener { result ->
            copy.recycle()
            worker.post {
                recognizing = false
                if (!result.isSuccessful || LiveVision.phase.value != SharePhase.ACTIVE ||
                    !LiveVision.owns(lease) || !prefs.getBoolean("observations", true)) return@post
                val event = policy.event(result.result.text)
                val now = SystemClock.elapsedRealtime()
                if (policy.eligible(event, now, prefs.getInt("cooldown", 30) * 1000L) && event != null &&
                    manager.requestScreenObservation(lease)) policy.announced(event, now)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) {
            LiveVision.stop(this)
            stopSelf()
        }
    }

    override fun onDestroy() {
        LiveVision.transition(lease, SharePhase.STOPPED)
        projection?.unregisterCallback(callback)
        worker.post {
            display?.release()
            reader?.close()
            bitmap?.recycle()
            pixels = null
            if (recognizer.isInitialized()) recognizer.value.close()
            projection?.stop()
            thread.quitSafely()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
