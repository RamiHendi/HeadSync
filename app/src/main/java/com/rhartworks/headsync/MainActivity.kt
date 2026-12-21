package com.rhartworks.headsync

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.rhartworks.headsync.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private var isTracking = false
    private var lastFps = -1
    private lateinit var sm: SettingsManager

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) startPreview()
        else Toast.makeText(this, "Permission required", Toast.LENGTH_SHORT).show()
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        sm = SettingsManager(this)

        TrackingService.onMeshUpdate = { landmarks ->
            if (!b.hidePreviewSwitch.isChecked) b.faceMeshOverlay.setResults(landmarks)
        }
        TrackingService.onFpsUpdate = { fps ->
            if (fps != lastFps) {
                lastFps = fps
                runOnUiThread { b.fpsText.text = getString(R.string.fps_display, fps) }
            }
        }
        TrackingService.onCameraStopped = { if (!isTracking && !isFinishing && !isDestroyed) startPreview() }

        b.ipInput.setText(sm.getIp())
        b.portInput.setText(sm.getPort().toString())
        b.batterySaverSwitch.isChecked = sm.isBatterySaverEnabled()
        b.usbModeSwitch.isChecked = sm.isUsbModeEnabled()
        b.hidePreviewSwitch.isChecked = sm.isHidePreviewEnabled()
        b.gpuSwitch.isChecked = sm.isGpuDelegateEnabled()
        b.fastModeSwitch.isChecked = sm.isFastModeEnabled()
        b.gpuSwitch.isEnabled = !b.fastModeSwitch.isChecked
        b.usbInstructions.visibility = if (sm.isUsbModeEnabled()) View.VISIBLE else View.GONE

        b.startButton.setOnClickListener { start() }
        b.stopButton.setOnClickListener { stop() }
        b.centerButton.setOnClickListener { center() }
        b.menuButton.setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle("About HeadSync")
                .setMessage("HeadSync v2.0\nAuthor: Rami Hendi (ReBeL)\nCopyright © 2026 HeadSync.\nDual-engine 6-DOF head tracking sensor for flight & racing sims.")
                .setPositiveButton("OK", null)
                .show()
        }

        b.batterySaverSwitch.setOnCheckedChangeListener { _, v ->
            sm.setBatterySaverEnabled(v)
            sendUpdate { putExtra(TrackingService.E_ECO, v) }
        }
        b.usbModeSwitch.setOnCheckedChangeListener { _, v ->
            sm.setUsbModeEnabled(v)
            b.usbInstructions.visibility = if (v) View.VISIBLE else View.GONE
        }
        b.hidePreviewSwitch.setOnCheckedChangeListener { _, v ->
            sm.setHidePreviewEnabled(v)
            if (v) b.faceMeshOverlay.clear()
            applyPreviewVisibility()
            sendUpdate { putExtra(TrackingService.E_HIDE_PREVIEW, v) }
        }
        b.fastModeSwitch.setOnCheckedChangeListener { _, v ->
            sm.setFastModeEnabled(v)
            b.gpuSwitch.isEnabled = !v
            if (v) b.faceMeshOverlay.clear()
            sendUpdate { putExtra(TrackingService.E_FAST_MODE, v) }
        }
        b.gpuSwitch.setOnCheckedChangeListener { _, v ->
            sm.setGpuDelegateEnabled(v)
            sendUpdate { putExtra(TrackingService.E_USE_GPU, v) }
        }

        if (TrackingService.isServiceRunning) {
            isTracking = true
            b.statusText.text = "● Tracking"
            b.statusText.setTextColor(0xFF00FF00.toInt())
            b.startButton.isEnabled = false
            b.stopButton.isEnabled = true
            b.centerButton.isEnabled = true
            updateKeepScreenOn()
            applyPreviewVisibility()
            TrackingService.surfaceProvider = b.previewView.surfaceProvider
            sendUpdate { putExtra(TrackingService.E_REBIND, true) }
        } else {
            b.centerButton.isEnabled = false
            updateKeepScreenOn()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startPreview()
            else cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        updateKeepScreenOn()
    }

    private fun updateKeepScreenOn() {
        if (isTracking) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun applyPreviewVisibility() {
        val hide = isTracking && b.hidePreviewSwitch.isChecked
        b.previewView.visibility = if (hide) View.INVISIBLE else View.VISIBLE
        b.faceMeshOverlay.visibility = if (hide) View.INVISIBLE else View.VISIBLE
    }

    private fun sendUpdate(extras: Intent.() -> Unit) {
        if (!isTracking) return
        startService(Intent(this, TrackingService::class.java).apply {
            action = TrackingService.A_UPDATE
            extras()
        })
    }

    private fun startPreview() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = future.get()
            val pr = Preview.Builder().setTargetRotation(android.view.Surface.ROTATION_90).build()
                .also { it.setSurfaceProvider(b.previewView.surfaceProvider) }
            try {
                p.unbindAll()
                p.bindToLifecycle(this, androidx.camera.core.CameraSelector.DEFAULT_FRONT_CAMERA, pr)
            } catch (ex: Exception) {}
        }, ContextCompat.getMainExecutor(this))
    }

    private fun start() {
        val ip = b.ipInput.text.toString().trim()
        val port = b.portInput.text.toString().trim().toIntOrNull() ?: 4242
        if (ip.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        sm.saveSettings(ip, port, b.batterySaverSwitch.isChecked, b.usbModeSwitch.isChecked)
        TrackingService.surfaceProvider = b.previewView.surfaceProvider
        ContextCompat.startForegroundService(this, Intent(this, TrackingService::class.java).apply {
            action = TrackingService.A_START
            putExtra(TrackingService.E_IP, ip)
            putExtra(TrackingService.E_PORT, port)
            putExtra(TrackingService.E_ECO, b.batterySaverSwitch.isChecked)
            putExtra(TrackingService.E_HIDE_PREVIEW, b.hidePreviewSwitch.isChecked)
            putExtra(TrackingService.E_USE_GPU, b.gpuSwitch.isChecked)
            putExtra(TrackingService.E_FAST_MODE, b.fastModeSwitch.isChecked)
        })
        isTracking = true
        updateKeepScreenOn()
        applyPreviewVisibility()
        b.statusText.text = "● Tracking"
        b.statusText.setTextColor(0xFF00FF00.toInt())
        b.startButton.isEnabled = false
        b.stopButton.isEnabled = true
        b.centerButton.isEnabled = true
    }

    private fun stop() {
        startService(Intent(this, TrackingService::class.java).apply { action = TrackingService.A_STOP })
        isTracking = false
        updateKeepScreenOn()
        applyPreviewVisibility()
        lastFps = -1
        b.statusText.text = "● Idle"
        b.statusText.setTextColor(0xFFFFFFFF.toInt())
        b.startButton.isEnabled = true
        b.stopButton.isEnabled = false
        b.centerButton.isEnabled = false
        b.faceMeshOverlay.clear()
        b.fpsText.text = "FPS: 0"
    }

    private fun center() {
        if (!isTracking) return
        b.centerButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        startService(Intent(this, TrackingService::class.java).apply { action = TrackingService.A_CENTER })
        b.statusText.text = "🎯 Centered"
        b.statusText.setTextColor(0xFF00E5FF.toInt())
        b.statusText.removeCallbacks(restoreStatusRunnable)
        b.statusText.postDelayed(restoreStatusRunnable, 1200L)
    }

    private val restoreStatusRunnable = Runnable {
        if (isTracking) {
            b.statusText.text = "● Tracking"
            b.statusText.setTextColor(0xFF00FF00.toInt())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        b.statusText.removeCallbacks(restoreStatusRunnable)
        TrackingService.onMeshUpdate = null
        TrackingService.onFpsUpdate = null
        TrackingService.onCameraStopped = null
        TrackingService.surfaceProvider = null
    }
}
