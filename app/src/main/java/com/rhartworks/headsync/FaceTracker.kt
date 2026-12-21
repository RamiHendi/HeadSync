package com.rhartworks.headsync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean

class FaceTracker(
    private val context: Context,
    private val onPose: (FloatArray) -> Unit,
    private val onMesh: (List<NormalizedLandmark>) -> Unit,
    private val onFps: (Int) -> Unit
) {
    private val engineLock = Any()
    private var faceLandmarker: FaceLandmarker? = null
    private var mlKitDetector: FaceDetector? = null
    private val isTracking = AtomicBoolean(false)
    @Volatile private var skipLimit = 1
    private var skipCounter = 0
    @Volatile private var useGpu = true
    @Volatile private var fastMode = false
    @Volatile var meshEnabled = true
    private val poseEstimator = PoseEstimator()
    private var lastFpsTime = SystemClock.uptimeMillis()
    private var frameCount = 0
    private var fps = 0
    private var lastFrameTimestamp = 0L
    private var reusableBitmap: Bitmap? = null
    @Volatile private var activeDelegateName = "NONE"
    private var camFrames = 0
    private var lastCamFpsTime = SystemClock.uptimeMillis()
    @Volatile private var camFps = 0
    @Volatile private var lastWidth = 0
    @Volatile private var lastHeight = 0
    @Volatile private var usedFastCopy = false
    @Volatile private var lastCopyMs = 0L
    @Volatile private var lastFaceCount = 0

    fun initialize() {
        synchronized(engineLock) { initializeLocked() }
    }

    private fun initializeLocked() {
        if (fastMode) {
            if (mlKitDetector != null) return
            mlKitDetector = FaceDetection.getClient(
                FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                    .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                    .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                    .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                    .setMinFaceSize(0.15f)
                    .enableTracking()
                    .build()
            )
            activeDelegateName = "MLKIT"
            return
        }
        if (faceLandmarker != null) return
        faceLandmarker = if (useGpu) {
            try {
                create(Delegate.GPU)
            } catch (ex: Exception) {
                Log.w("HeadSync", "GPU delegate failed, falling back to CPU", ex)
                tryCpu()
            }
        } else tryCpu()
    }

    private fun tryCpu(): FaceLandmarker? = try {
        create(Delegate.CPU)
    } catch (ex: Exception) {
        Log.e("HeadSync", "Failed to init FaceLandmarker", ex)
        null
    }

    private fun create(delegate: Delegate): FaceLandmarker {
        val base = BaseOptions.builder()
            .setModelAssetPath("face_landmarker.task")
            .setDelegate(delegate)
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputFaceBlendshapes(false)
            .setOutputFacialTransformationMatrixes(true)
            .setResultListener { result, _ -> onResult(result) }
            .setErrorListener { e -> Log.e("HeadSync", "MediaPipe error", e) }
            .build()
        val lm = FaceLandmarker.createFromOptions(context, options)
        activeDelegateName = if (delegate == Delegate.GPU) "GPU" else "CPU"
        return lm
    }

    fun startTracking() {
        isTracking.set(true)
        skipCounter = 0
        poseEstimator.resetCenter()
        resetCounters()
        initialize()
    }

    private fun resetCounters() {
        val now = SystemClock.uptimeMillis()
        frameCount = 0
        camFrames = 0
        lastFpsTime = now
        lastCamFpsTime = now
    }

    fun stopTracking() = isTracking.set(false)
    fun setBatterySaverMode(enabled: Boolean) { skipLimit = if (enabled) 2 else 1 }

    fun setUseGpu(enabled: Boolean) {
        synchronized(engineLock) {
            if (useGpu == enabled) return
            useGpu = enabled
            if (faceLandmarker != null) {
                releaseLocked()
                initializeLocked()
            }
        }
    }

    fun setFastMode(enabled: Boolean) {
        synchronized(engineLock) {
            if (fastMode == enabled) return
            fastMode = enabled
            poseEstimator.resetCenter()
            resetCounters()
            val wasActive = faceLandmarker != null || mlKitDetector != null
            releaseLocked()
            if (wasActive || isTracking.get()) initializeLocked()
        }
    }

    fun resetCenter() {
        poseEstimator.resetCenter()
        onPose(FloatArray(6) { 0f })
        Log.i("HeadSync", "Center reset")
    }

    fun release() {
        synchronized(engineLock) { releaseLocked() }
    }

    private fun releaseLocked() {
        faceLandmarker?.close()
        faceLandmarker = null
        mlKitDetector?.close()
        mlKitDetector = null
        reusableBitmap = null
        lastFrameTimestamp = 0L
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    fun processImage(imageProxy: ImageProxy) {
        camFrames++
        val camNow = SystemClock.uptimeMillis()
        if (camNow - lastCamFpsTime >= 1000) {
            camFps = camFrames
            camFrames = 0
            lastCamFpsTime = camNow
        }
        if (!isTracking.get() || ++skipCounter < skipLimit) {
            imageProxy.close()
            return
        }
        skipCounter = 0
        if (fastMode) {
            processMlKit(imageProxy)
            return
        }
        try {
            synchronized(engineLock) {
                val landmarker = faceLandmarker
                if (landmarker == null) {
                    imageProxy.close()
                    return
                }
                val rotation = imageProxy.imageInfo.rotationDegrees
                val t0 = SystemClock.elapsedRealtime()
                lastWidth = imageProxy.width
                lastHeight = imageProxy.height
                val bitmap = toBitmap(imageProxy)
                lastCopyMs = SystemClock.elapsedRealtime() - t0
                imageProxy.close()
                val now = SystemClock.uptimeMillis()
                val ts = if (now <= lastFrameTimestamp) lastFrameTimestamp + 1 else now
                lastFrameTimestamp = ts
                val opts = ImageProcessingOptions.builder().setRotationDegrees(rotation).build()
                landmarker.detectAsync(BitmapImageBuilder(bitmap).build(), opts, ts)
            }
        } catch (ex: Exception) {
            Log.e("HeadSync", "processImage failed", ex)
        }
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun processMlKit(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        val detector = synchronized(engineLock) { mlKitDetector }
        if (mediaImage == null || detector == null) {
            imageProxy.close()
            return
        }
        val w = imageProxy.width
        val h = imageProxy.height
        val rotation = imageProxy.imageInfo.rotationDegrees
        lastWidth = w
        lastHeight = h
        usedFastCopy = true
        lastCopyMs = 0L
        try {
            val input = InputImage.fromMediaImage(mediaImage, rotation)
            detector.process(input)
                .addOnSuccessListener { faces -> onMlKitResult(faces, w, h, rotation) }
                .addOnFailureListener { e -> Log.e("HeadSync", "MLKit error", e) }
                .addOnCompleteListener { imageProxy.close() }
        } catch (ex: Exception) {
            Log.e("HeadSync", "MLKit process failed", ex)
            imageProxy.close()
        }
    }

    private fun toBitmap(proxy: ImageProxy): Bitmap {
        val w = proxy.width
        val h = proxy.height
        if (proxy.format == PixelFormat.RGBA_8888) {
            val plane = proxy.planes[0]
            if (plane.rowStride == w * plane.pixelStride) {
                var bmp = reusableBitmap
                if (bmp == null || bmp.width != w || bmp.height != h) {
                    bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    reusableBitmap = bmp
                }
                val buf = plane.buffer
                buf.rewind()
                bmp!!.copyPixelsFromBuffer(buf)
                usedFastCopy = true
                return bmp
            }
        }
        usedFastCopy = false
        return proxy.toBitmap()
    }

    private fun tickFps(now: Long) {
        frameCount++
        if (now - lastFpsTime >= 1000) {
            fps = frameCount
            frameCount = 0
            lastFpsTime = now
            onFps(fps)
        }
    }

    private fun onMlKitResult(faces: List<Face>, width: Int, height: Int, rotation: Int) {
        if (!isTracking.get()) return
        val now = SystemClock.uptimeMillis()
        tickFps(now)
        lastFaceCount = faces.size
        if (faces.isEmpty()) return
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: faces[0]
        val rotated = rotation == 90 || rotation == 270
        val imgW = (if (rotated) height else width).toFloat()
        val imgH = (if (rotated) width else height).toFloat()
        val box = face.boundingBox
        val tx = (box.exactCenterX() / imgW - 0.5f) * 40f
        val ty = -(box.exactCenterY() / imgH - 0.5f) * 30f
        val sizeRatio = (box.width().toFloat() / imgW).coerceAtLeast(0.05f)
        val tz = 15f / sizeRatio
        onPose(poseEstimator.estimateFromEuler(tx, ty, tz, face.headEulerAngleY, face.headEulerAngleX, face.headEulerAngleZ, now))
    }

    private fun onResult(result: FaceLandmarkerResult) {
        if (!isTracking.get()) return
        val now = SystemClock.uptimeMillis()
        lastFaceCount = result.faceLandmarks().size
        tickFps(now)
        if (result.faceLandmarks().isNotEmpty()) {
            if (meshEnabled) onMesh(result.faceLandmarks()[0])
            result.facialTransformationMatrixes().ifPresent {
                if (it.isNotEmpty()) onPose(poseEstimator.estimate(it[0], now))
            }
        }
    }

    class FaceAnalyzer(private val tracker: FaceTracker) : ImageAnalysis.Analyzer {
        override fun analyze(imageProxy: ImageProxy) = tracker.processImage(imageProxy)
    }
}
