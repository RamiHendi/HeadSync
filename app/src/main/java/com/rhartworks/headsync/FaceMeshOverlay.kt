package com.rhartworks.headsync

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark

class FaceMeshOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private var landmarks: List<NormalizedLandmark>? = null
    private var pointsBuffer = FloatArray(478 * 2)
    private val dotPaint = Paint().apply {
        color = Color.CYAN
        style = Paint.Style.FILL
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
        alpha = 140
    }

    fun setResults(landmarks: List<NormalizedLandmark>) {
        this.landmarks = landmarks
        postInvalidate()
    }

    fun clear() {
        this.landmarks = null
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val points = landmarks ?: return

        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()

        val imageAspect = 4f / 3f
        val viewAspect = viewWidth / viewHeight

        val scale: Float
        var offsetX = 0f
        var offsetY = 0f

        if (viewAspect > imageAspect) {
            scale = viewWidth
            offsetY = (viewWidth / imageAspect - viewHeight) / 2f
        } else {
            scale = viewHeight * imageAspect
            offsetX = (viewHeight * imageAspect - viewWidth) / 2f
        }

        val count = points.size
        if (count * 2 > pointsBuffer.size) pointsBuffer = FloatArray(count * 2)
        val yScale = scale / imageAspect
        for (i in 0 until count) {
            val p = points[i]
            pointsBuffer[i * 2] = (1f - p.x()) * scale - offsetX
            pointsBuffer[i * 2 + 1] = p.y() * yScale - offsetY
        }
        canvas.drawPoints(pointsBuffer, 0, count * 2, dotPaint)
    }
}
