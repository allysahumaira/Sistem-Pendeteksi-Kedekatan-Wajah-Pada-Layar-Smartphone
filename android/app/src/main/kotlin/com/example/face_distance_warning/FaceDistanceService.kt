package com.example.face_distance_warning

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.facemesh.FaceMesh
import com.google.mlkit.vision.facemesh.FaceMeshDetection
import com.google.mlkit.vision.facemesh.FaceMeshDetector
import com.google.mlkit.vision.facemesh.FaceMeshDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

class FaceDistanceService : LifecycleService() {

    companion object {
        const val ACTION_START = "com.example.face_distance_warning.ACTION_START"
        const val ACTION_STOP = "com.example.face_distance_warning.ACTION_STOP"
        const val ACTION_UPDATE_CONFIG = "com.example.face_distance_warning.ACTION_UPDATE_CONFIG"
        const val ACTION_SWITCH_CAMERA = "com.example.face_distance_warning.ACTION_SWITCH_CAMERA"

        const val EXTRA_SAFE_DISTANCE = "safeDistance"
        const val EXTRA_WARNING_DURATION = "warningDuration"
        const val EXTRA_KNOWN_FACE_WIDTH = "knownFaceWidth"
        const val EXTRA_FOCAL_LENGTH = "focalLength"

        private const val CHANNEL_ID = "face_distance_monitoring"
        private const val NOTIFICATION_ID = 1001
        private const val LEFT_FACE_INDEX = 234
        private const val RIGHT_FACE_INDEX = 454

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        var currentLensFacing: Int = CameraSelector.LENS_FACING_FRONT
            private set

        @Volatile
        var lastState: Map<String, Any?> = mapOf(
            "isRunning" to false,
            "status" to "stopped",
            "distanceCm" to 0.0,
            "durationSec" to 0.0,
            "isFrontCamera" to true
        )
            private set

        var stateListener: ((Map<String, Any?>) -> Unit)? = null
        private var activeInstance: FaceDistanceService? = null
        private var pendingPreviewProvider: Preview.SurfaceProvider? = null

        fun attachPreviewProvider(provider: Preview.SurfaceProvider?) {
            pendingPreviewProvider = provider
            activeInstance?.rebindCamera()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var faceMeshDetector: FaceMeshDetector

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null

    private var safeDistance: Double = 40.0
    private var warningDuration: Double = 3.0
    private var knownFaceWidth: Double = 14.0
    private var focalLength: Double = 500.0

    private var tooCloseStartMs: Long? = null
    private var initialBeepPlayed: Boolean = false
    private var isProcessingFrame: Boolean = false
    private var lastNotificationUpdateMs: Long = 0L

    private var alarmActive: Boolean = false
    private var alarmThread: Thread? = null
    private var initialBeepThread: Thread? = null

    private var isScreenDimmed: Boolean = false
    private var savedBrightness: Int? = null
    private var savedBrightnessMode: Int? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        cameraExecutor = Executors.newSingleThreadExecutor()
        faceMeshDetector = FaceMeshDetection.getClient(
            FaceMeshDetectorOptions.Builder()
                .setUseCase(FaceMeshDetectorOptions.FACE_MESH)
                .build()
        )
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_CONFIG -> {
                readConfigFromIntent(intent)
            }
            ACTION_SWITCH_CAMERA -> {
                currentLensFacing = if (currentLensFacing == CameraSelector.LENS_FACING_FRONT) {
                    CameraSelector.LENS_FACING_BACK
                } else {
                    CameraSelector.LENS_FACING_FRONT
                }
                if (isServiceRunning) {
                    rebindCamera()
                }
            }
            ACTION_START, null -> {
                readConfigFromIntent(intent)
                startMonitoring()
            }
        }
        return START_STICKY
    }

    private fun readConfigFromIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.hasExtra(EXTRA_SAFE_DISTANCE)) {
            safeDistance = intent.getDoubleExtra(EXTRA_SAFE_DISTANCE, safeDistance)
        }
        if (intent.hasExtra(EXTRA_WARNING_DURATION)) {
            warningDuration = intent.getDoubleExtra(EXTRA_WARNING_DURATION, warningDuration)
        }
        if (intent.hasExtra(EXTRA_KNOWN_FACE_WIDTH)) {
            knownFaceWidth = intent.getDoubleExtra(EXTRA_KNOWN_FACE_WIDTH, knownFaceWidth)
        }
        if (intent.hasExtra(EXTRA_FOCAL_LENGTH)) {
            focalLength = intent.getDoubleExtra(EXTRA_FOCAL_LENGTH, focalLength)
        }
    }

    private fun startMonitoring() {
        val notification = buildNotification("Memulai kamera...", "Monitoring aktif di background")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (isServiceRunning) {
            rebindCamera()
            return
        }

        isServiceRunning = true
        tooCloseStartMs = null
        initialBeepPlayed = false
        emitState(
            status = "starting",
            distanceCm = 0.0,
            durationSec = 0.0,
            faceWidthPixels = null,
            overlay = null
        )

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                cameraProvider = providerFuture.get()
                rebindCamera()
            } catch (_: Exception) {
                emitState(
                    status = "cameraError",
                    distanceCm = 0.0,
                    durationSec = 0.0,
                    faceWidthPixels = null,
                    overlay = null
                )
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun rebindCamera() {
        val provider = cameraProvider ?: return
        if (!isServiceRunning) return

        mainHandler.post {
            try {
                provider.unbindAll()

                val selector = CameraSelector.Builder()
                    .requireLensFacing(currentLensFacing)
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also {
                        it.setAnalyzer(cameraExecutor, ::analyzeImage)
                    }
                analysisUseCase = analysis

                val surfaceProvider = pendingPreviewProvider
                if (surfaceProvider != null) {
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = surfaceProvider
                    }
                    previewUseCase = preview
                    provider.bindToLifecycle(this, selector, preview, analysis)
                } else {
                    previewUseCase = null
                    provider.bindToLifecycle(this, selector, analysis)
                }
            } catch (_: Exception) {
                emitState(
                    status = "cameraError",
                    distanceCm = 0.0,
                    durationSec = 0.0,
                    faceWidthPixels = null,
                    overlay = null
                )
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeImage(imageProxy: ImageProxy) {
        if (!isServiceRunning || isProcessingFrame) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        isProcessingFrame = true
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val imgWidth = imageProxy.width.toDouble()
        val imgHeight = imageProxy.height.toDouble()
        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)

        faceMeshDetector.process(inputImage)
            .addOnSuccessListener { meshes ->
                if (!isServiceRunning) return@addOnSuccessListener
                handleMeshes(meshes, imgWidth, imgHeight, rotationDegrees)
            }
            .addOnFailureListener {
                // Abaikan error per-frame agar stream tetap berjalan.
            }
            .addOnCompleteListener {
                isProcessingFrame = false
                imageProxy.close()
            }
    }

    private fun handleMeshes(
        meshes: List<FaceMesh>,
        imgWidth: Double,
        imgHeight: Double,
        rotationDegrees: Int
    ) {
        if (meshes.isEmpty()) {
            tooCloseStartMs = null
            initialBeepPlayed = false
            stopInitialBeep()
            stopAlarm()
            restoreScreenBrightness()
            emitState(
                status = "noFace",
                distanceCm = 0.0,
                durationSec = 0.0,
                faceWidthPixels = null,
                overlay = null
            )
            maybeUpdateNotification("Wajah tidak terdeteksi", "Monitoring aktif")
            return
        }

        val mesh = meshes.first()
        val points = extractFaceWidthPoints(mesh)
        if (points == null) {
            tooCloseStartMs = null
            initialBeepPlayed = false
            stopInitialBeep()
            stopAlarm()
            restoreScreenBrightness()
            emitState(
                status = "noFace",
                distanceCm = 0.0,
                durationSec = 0.0,
                faceWidthPixels = null,
                overlay = null
            )
            return
        }

        val (lx, ly, rx, ry) = points
        val faceWidth = hypot(lx - rx, ly - ry)
        val distance = if (faceWidth > 0) (knownFaceWidth * focalLength) / faceWidth else 0.0

        val now = System.currentTimeMillis()
        val status: String
        var durationSec = 0.0

        if (distance <= safeDistance) {
            if (tooCloseStartMs == null) {
                tooCloseStartMs = now
            }
            durationSec = (now - (tooCloseStartMs ?: now)) / 1000.0
            if (durationSec >= warningDuration) {
                status = "warning"
                stopInitialBeep()
                startAlarm()
                dimScreen()
            } else {
                status = "tooClose"
                if (!initialBeepPlayed) {
                    initialBeepPlayed = true
                    playInitialBeep()
                }
            }
        } else {
            status = "safe"
            tooCloseStartMs = null
            initialBeepPlayed = false
            durationSec = 0.0
            stopInitialBeep()
            stopAlarm()
            restoreScreenBrightness()
        }

        val overlayMap = mapOf(
            "leftX" to lx,
            "leftY" to ly,
            "rightX" to rx,
            "rightY" to ry,
            "imageWidth" to imgWidth,
            "imageHeight" to imgHeight,
            "rotation" to rotationDegrees,
            "isFrontCamera" to (currentLensFacing == CameraSelector.LENS_FACING_FRONT)
        )

        emitState(
            status = status,
            distanceCm = distance,
            durationSec = durationSec,
            faceWidthPixels = faceWidth,
            overlay = overlayMap
        )

        val statusLabel = when (status) {
            "safe" -> "AMAN"
            "tooClose" -> "TERLALU DEKAT"
            "warning" -> "PERINGATAN! JAUHKAN WAJAH!"
            else -> "MENDETEKSI"
        }
        maybeUpdateNotification(
            "Jarak: ${String.format("%.1f", distance)} cm • $statusLabel",
            "Batas aman ${safeDistance.toInt()} cm"
        )
    }

    private data class Quad(val lx: Double, val ly: Double, val rx: Double, val ry: Double)

    private fun extractFaceWidthPoints(mesh: FaceMesh): Quad? {
        var leftX: Double? = null
        var leftY: Double? = null
        var rightX: Double? = null
        var rightY: Double? = null

        for (pt in mesh.allPoints) {
            if (pt.index == LEFT_FACE_INDEX) {
                leftX = pt.position.x.toDouble()
                leftY = pt.position.y.toDouble()
            } else if (pt.index == RIGHT_FACE_INDEX) {
                rightX = pt.position.x.toDouble()
                rightY = pt.position.y.toDouble()
            }
            if (leftX != null && rightX != null) break
        }

        if (leftX != null && leftY != null && rightX != null && rightY != null) {
            return Quad(leftX, leftY, rightX, rightY)
        }

        val box = mesh.boundingBox
        if (box.width() <= 0) return null
        val midY = box.top + box.height() * 0.5
        return Quad(box.left.toDouble(), midY, box.right.toDouble(), midY)
    }

    private fun buildToneSamples(durationSec: Double, frequencyHz: Double = 1200.0): ShortArray {
        val sampleRate = 44100
        val numSamples = (sampleRate * durationSec).toInt()
        val samples = ShortArray(numSamples)
        for (i in 0 until numSamples) {
            val fade = when {
                i < 441 -> i / 441.0
                i > numSamples - 441 -> (numSamples - i) / 441.0
                else -> 1.0
            }
            samples[i] = (sin(2.0 * PI * frequencyHz * i / sampleRate) * 16000 * fade).toInt().toShort()
        }
        return samples
    }

    private fun playToneBuffer(samples: ShortArray, pauseAfterMs: Long) {
        val sampleRate = 44100
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(pauseAfterMs)
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {}
        }
    }

    private fun playInitialBeep() {
        stopInitialBeep()
        initialBeepThread = Thread {
            val shortBeep = buildToneSamples(0.15)
            try {
                for (i in 0 until 3) {
                    if (!isServiceRunning || alarmActive || Thread.currentThread().isInterrupted) break
                    playToneBuffer(shortBeep, 270)
                }
            } catch (_: InterruptedException) {
                // Dihentikan saat wajah menjauh atau masuk alarm penuh.
            } catch (_: Exception) {}
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun stopInitialBeep() {
        initialBeepThread?.interrupt()
        initialBeepThread = null
    }

    private fun startAlarm() {
        if (alarmActive) return
        alarmActive = true
        alarmThread = Thread {
            val longBeep = buildToneSamples(0.4)
            while (alarmActive) {
                try {
                    playToneBuffer(longBeep, 550)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    break
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun stopAlarm() {
        alarmActive = false
        alarmThread?.interrupt()
        alarmThread = null
    }

    private fun dimScreen() {
        if (isScreenDimmed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            return
        }
        try {
            savedBrightnessMode = Settings.System.getInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            )
            savedBrightness = Settings.System.getInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                128
            )
            Settings.System.putInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                15
            )
            isScreenDimmed = true
        } catch (_: Exception) {}
    }

    private fun restoreScreenBrightness() {
        if (!isScreenDimmed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            isScreenDimmed = false
            return
        }
        try {
            savedBrightness?.let {
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    it
                )
            }
            savedBrightnessMode?.let {
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    it
                )
            }
        } catch (_: Exception) {
        } finally {
            isScreenDimmed = false
            savedBrightness = null
            savedBrightnessMode = null
        }
    }

    private fun emitState(
        status: String,
        distanceCm: Double,
        durationSec: Double,
        faceWidthPixels: Double?,
        overlay: Map<String, Any?>?
    ) {
        val map = HashMap<String, Any?>()
        map["isRunning"] = isServiceRunning
        map["status"] = status
        map["distanceCm"] = distanceCm
        map["durationSec"] = durationSec
        map["faceWidthPixels"] = faceWidthPixels
        map["isFrontCamera"] = (currentLensFacing == CameraSelector.LENS_FACING_FRONT)
        map["overlay"] = overlay
        lastState = map

        mainHandler.post {
            stateListener?.invoke(map)
        }
    }

    private fun maybeUpdateNotification(title: String, content: String) {
        val now = System.currentTimeMillis()
        if (now - lastNotificationUpdateMs < 900L) return
        lastNotificationUpdateMs = now
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(title, content))
    }

    private fun buildNotification(title: String, content: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FaceDistanceService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Face Distance Monitoring",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga deteksi jarak wajah tetap berjalan di belakang layar"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun stopMonitoring() {
        isServiceRunning = false
        tooCloseStartMs = null
        initialBeepPlayed = false
        stopInitialBeep()
        stopAlarm()
        restoreScreenBrightness()
        mainHandler.post {
            cameraProvider?.unbindAll()
        }
        emitState(
            status = "stopped",
            distanceCm = 0.0,
            durationSec = 0.0,
            faceWidthPixels = null,
            overlay = null
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isServiceRunning = false
        stopInitialBeep()
        stopAlarm()
        restoreScreenBrightness()
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {}
        try {
            faceMeshDetector.close()
        } catch (_: Exception) {}
        cameraExecutor.shutdown()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }
}
