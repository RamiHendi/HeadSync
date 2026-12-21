package com.rhartworks.headsync

import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Range
import android.util.Size
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class TrackingService : LifecycleService() {
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var tracker: FaceTracker
    private lateinit var udp: UdpSender
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var preview: Preview? = null
    private var hidePreview = false
    private var cameraRunning = false
    private var fastMode = true

    companion object {
        const val CH_ID = "Tracking"
        const val N_ID = 1
        const val A_START = "START"
        const val A_STOP = "STOP"
        const val A_CENTER = "CENTER"
        const val A_UPDATE = "UPDATE"
        const val E_IP = "IP"
        const val E_PORT = "PORT"
        const val E_ECO = "ECO"
        const val E_HIDE_PREVIEW = "HIDE_PREVIEW"
        const val E_USE_GPU = "USE_GPU"
        const val E_FAST_MODE = "FAST_MODE"
        const val E_REBIND = "REBIND"
        var onMeshUpdate: ((List<NormalizedLandmark>) -> Unit)? = null
        var onFpsUpdate: ((Int) -> Unit)? = null
        var surfaceProvider: Preview.SurfaceProvider? = null
        var onCameraStopped: (() -> Unit)? = null
        @Volatile var isServiceRunning = false
    }

    override fun onCreate() {
        super.onCreate()
        cameraExecutor = Executors.newSingleThreadExecutor()
        udp = UdpSender()
        tracker = FaceTracker(
            this,
            { udp.send(it) },
            { onMeshUpdate?.invoke(it) },
            { onFpsUpdate?.invoke(it) }
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val c = NotificationChannel(CH_ID, "Tracking", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(c)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            A_START -> {
                val ip = intent.getStringExtra(E_IP) ?: "127.0.0.1"
                val port = intent.getIntExtra(E_PORT, 4242)
                tracker.setBatterySaverMode(intent.getBooleanExtra(E_ECO, false))
                tracker.setUseGpu(intent.getBooleanExtra(E_USE_GPU, true))
                fastMode = intent.getBooleanExtra(E_FAST_MODE, true)
                tracker.setFastMode(fastMode)
                hidePreview = intent.getBooleanExtra(E_HIDE_PREVIEW, false)
                tracker.meshEnabled = !hidePreview
                startForeground(N_ID, createNotification())
                releaseLocks()
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HeadSync:WLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(wifiMode, "HeadSync:WiFiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                udp.start(ip, port)
                isServiceRunning = true
                tracker.startTracking()
                startCamera()
            }
            A_STOP -> stopTracking()
            A_CENTER -> if (isServiceRunning) tracker.resetCenter()
            A_UPDATE -> {
                if (intent.getBooleanExtra(E_REBIND, false) && cameraRunning) startCamera()
                if (intent.hasExtra(E_ECO)) tracker.setBatterySaverMode(intent.getBooleanExtra(E_ECO, false))
                if (intent.hasExtra(E_USE_GPU)) tracker.setUseGpu(intent.getBooleanExtra(E_USE_GPU, true))
                if (intent.hasExtra(E_FAST_MODE)) {
                    val fm = intent.getBooleanExtra(E_FAST_MODE, true)
                    if (fm != fastMode) {
                        fastMode = fm
                        tracker.setFastMode(fm)
                        if (cameraRunning) startCamera()
                    }
                }
                if (intent.hasExtra(E_HIDE_PREVIEW)) {
                    val hide = intent.getBooleanExtra(E_HIDE_PREVIEW, false)
                    if (hide != hidePreview) {
                        hidePreview = hide
                        tracker.meshEnabled = !hide
                        if (cameraRunning) startCamera()
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun pickFpsRange(): Range<Int> {
        val fallback = Range(30, 30)
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_FRONT
            } ?: return fallback
            val ranges = cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return fallback
            ranges.firstOrNull { it.lower == 30 && it.upper == 30 }?.let { return it }
            return ranges.filter { it.upper == 30 }.maxByOrNull { it.lower } ?: fallback
        } catch (ex: Exception) {
            return fallback
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val analysisBuilder = ImageAnalysis.Builder()
                .setTargetRotation(android.view.Surface.ROTATION_90)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(320, 240), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                )
                .setOutputImageFormat(
                    if (fastMode) ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888
                    else ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            Camera2Interop.Extender(analysisBuilder)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, pickFpsRange())
            val analysis = analysisBuilder.build()
            analysis.setAnalyzer(cameraExecutor, FaceTracker.FaceAnalyzer(tracker))
            val useCases = mutableListOf<UseCase>(analysis)
            val sp = surfaceProvider
            preview = null
            if (!hidePreview && sp != null) {
                val pv = Preview.Builder().setTargetRotation(android.view.Surface.ROTATION_90).build()
                pv.setSurfaceProvider(sp)
                preview = pv
                useCases.add(pv)
            }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, *useCases.toTypedArray())
                cameraRunning = true
            } catch (ex: Exception) {
                android.util.Log.e("HeadSync", "Camera bind failed", ex)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun stopTracking() {
        tracker.stopTracking()
        udp.stop()
        releaseLocks()
        cameraRunning = false
        isServiceRunning = false
        surfaceProvider = null
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try { future.get().unbindAll() } catch (ex: Exception) {}
            onCameraStopped?.invoke()
        }, ContextCompat.getMainExecutor(this))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotification(): Notification {
        val i = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CH_ID)
            .setContentTitle("HeadSync")
            .setContentText("Tracking active")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        releaseLocks()
        udp.release()
        cameraExecutor.shutdown()
        tracker.release()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }
}
