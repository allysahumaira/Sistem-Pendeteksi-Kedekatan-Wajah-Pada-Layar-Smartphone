package com.example.face_distance_warning

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Surface
import androidx.camera.core.Preview
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import io.flutter.view.TextureRegistry
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {

    companion object {
        private const val METHOD_CHANNEL = "com.example.face_distance_warning/service"
        private const val EVENT_CHANNEL = "com.example.face_distance_warning/events"
        private const val REQUEST_PERMISSIONS = 2001
    }

    private var eventSink: EventChannel.EventSink? = null
    private var surfaceEntry: TextureRegistry.SurfaceTextureEntry? = null
    private var previewSurface: Surface? = null
    private var pendingStartArgs: Map<String, Any?>? = null
    private var pendingStartResult: MethodChannel.Result? = null
    private val surfaceExecutor = Executors.newSingleThreadExecutor()

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, METHOD_CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "initPreview" -> {
                        val id = ensurePreviewTexture(flutterEngine)
                        result.success(id)
                    }
                    "startService" -> {
                        val args = call.arguments as? Map<String, Any?> ?: emptyMap()
                        if (hasRequiredPermissions()) {
                            ensurePreviewTexture(flutterEngine)
                            startMonitoringService(args)
                            result.success(true)
                        } else {
                            pendingStartArgs = args
                            pendingStartResult = result
                            requestRequiredPermissions()
                        }
                    }
                    "stopService" -> {
                        val intent = Intent(this, FaceDistanceService::class.java).apply {
                            action = FaceDistanceService.ACTION_STOP
                        }
                        startService(intent)
                        result.success(true)
                    }
                    "switchCamera" -> {
                        val intent = Intent(this, FaceDistanceService::class.java).apply {
                            action = FaceDistanceService.ACTION_SWITCH_CAMERA
                        }
                        startService(intent)
                        result.success(true)
                    }
                    "updateConfig" -> {
                        val args = call.arguments as? Map<String, Any?> ?: emptyMap()
                        if (FaceDistanceService.isServiceRunning) {
                            val intent = Intent(this, FaceDistanceService::class.java).apply {
                                action = FaceDistanceService.ACTION_UPDATE_CONFIG
                                putConfigExtras(this, args)
                            }
                            startService(intent)
                        }
                        result.success(true)
                    }
                    "getState" -> {
                        if (FaceDistanceService.isServiceRunning) {
                            ensurePreviewTexture(flutterEngine)
                        }
                        result.success(FaceDistanceService.lastState)
                    }
                    "canWriteSettings" -> {
                        val canWrite = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            Settings.System.canWrite(this)
                        } else {
                            true
                        }
                        result.success(canWrite)
                    }
                    "openWriteSettings" -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            startActivity(intent)
                        }
                        result.success(true)
                    }
                    else -> result.notImplemented()
                }
            }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENT_CHANNEL)
            .setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    eventSink = events
                    FaceDistanceService.stateListener = { state ->
                        eventSink?.success(state)
                    }
                    events?.success(FaceDistanceService.lastState)
                }

                override fun onCancel(arguments: Any?) {
                    eventSink = null
                    FaceDistanceService.stateListener = null
                }
            })
    }

    private fun ensurePreviewTexture(flutterEngine: FlutterEngine): Long {
        val existing = surfaceEntry
        if (existing != null) {
            attachProvider(existing)
            return existing.id()
        }

        val entry = flutterEngine.renderer.createSurfaceTexture()
        surfaceEntry = entry
        attachProvider(entry)
        return entry.id()
    }

    private fun attachProvider(entry: TextureRegistry.SurfaceTextureEntry) {
        val provider = Preview.SurfaceProvider { request ->
            val res = request.resolution
            val st = entry.surfaceTexture()
            st.setDefaultBufferSize(res.width, res.height)
            previewSurface?.release()
            val surface = Surface(st)
            previewSurface = surface
            request.provideSurface(surface, surfaceExecutor) { }
        }
        FaceDistanceService.attachPreviewProvider(provider)
    }

    private fun startMonitoringService(args: Map<String, Any?>) {
        val intent = Intent(this, FaceDistanceService::class.java).apply {
            action = FaceDistanceService.ACTION_START
            putConfigExtras(this, args)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun putConfigExtras(intent: Intent, args: Map<String, Any?>) {
        (args["safeDistance"] as? Number)?.toDouble()?.let {
            intent.putExtra(FaceDistanceService.EXTRA_SAFE_DISTANCE, it)
        }
        (args["warningDuration"] as? Number)?.toDouble()?.let {
            intent.putExtra(FaceDistanceService.EXTRA_WARNING_DURATION, it)
        }
        (args["knownFaceWidth"] as? Number)?.toDouble()?.let {
            intent.putExtra(FaceDistanceService.EXTRA_KNOWN_FACE_WIDTH, it)
        }
        (args["focalLength"] as? Number)?.toDouble()?.let {
            intent.putExtra(FaceDistanceService.EXTRA_FOCAL_LENGTH, it)
        }
    }

    private fun hasRequiredPermissions(): Boolean {
        val cameraGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return cameraGranted && notifGranted
    }

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), REQUEST_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            val cameraGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

            val result = pendingStartResult
            val args = pendingStartArgs
            pendingStartResult = null
            pendingStartArgs = null

            if (cameraGranted && args != null) {
                flutterEngine?.let { ensurePreviewTexture(it) }
                startMonitoringService(args)
                result?.success(true)
            } else {
                result?.success(false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val entry = surfaceEntry
        if (entry != null && FaceDistanceService.isServiceRunning) {
            attachProvider(entry)
        }
    }

    override fun onPause() {
        FaceDistanceService.attachPreviewProvider(null)
        super.onPause()
    }

    override fun onDestroy() {
        FaceDistanceService.attachPreviewProvider(null)
        FaceDistanceService.stateListener = null
        previewSurface?.release()
        previewSurface = null
        surfaceEntry?.release()
        surfaceEntry = null
        surfaceExecutor.shutdown()
        super.onDestroy()
    }
}
