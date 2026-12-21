package com.rhartworks.headsync

import android.util.Log
import kotlin.math.*

class PoseEstimator {
    private var refYaw = 0f
    private var refPitch = 0f
    private var refRoll = 0f
    private var refX = 0f
    private var refY = 0f
    private var refZ = 0f
    private var isCalibrated = false
    private var lastTimestampMs = -1L
    private val filters = Array(6) { OneEuroFilter(0.1, 0.005, 1.0) }

    @Synchronized
    fun resetCenter() {
        isCalibrated = false
        lastTimestampMs = -1L
        filters.forEach { it.reset() }
    }

    fun estimate(matrix: FloatArray, timestampMs: Long): FloatArray {
        val tx = matrix[12]
        val ty = matrix[13]
        val tz = matrix[14]

        val pitch = asin(-matrix[9].coerceIn(-1f, 1f))
        val yaw = atan2(matrix[8], matrix[10])
        val roll = atan2(matrix[1], matrix[5])

        val yawDeg = Math.toDegrees(yaw.toDouble()).toFloat()
        val pitchDeg = Math.toDegrees(pitch.toDouble()).toFloat()
        val rollDeg = Math.toDegrees(roll.toDouble()).toFloat()

        return estimateFromEuler(tx, ty, tz, yawDeg, pitchDeg, rollDeg, timestampMs)
    }

    private fun wrapAngle(deg: Float): Float {
        var d = deg
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        return d
    }

    @Synchronized
    fun estimateFromEuler(
        tx: Float, ty: Float, tz: Float,
        yawDeg: Float, pitchDeg: Float, rollDeg: Float,
        timestampMs: Long
    ): FloatArray {
        if (!isCalibrated) {
            refYaw = yawDeg
            refPitch = pitchDeg
            refRoll = rollDeg
            refX = tx
            refY = ty
            refZ = tz
            filters.forEach { it.reset() }
            isCalibrated = true
            lastTimestampMs = timestampMs
            Log.i("HeadSync", "Center calibrated: yaw=%.1f pitch=%.1f roll=%.1f".format(refYaw, refPitch, refRoll))
            return FloatArray(6) { 0f }
        }

        val dt = if (lastTimestampMs < 0L) 1.0 / 30.0 else (timestampMs - lastTimestampMs) / 1000.0
        lastTimestampMs = timestampMs

        val oYaw = filters[0].filter(wrapAngle(yawDeg - refYaw).toDouble(), dt).toFloat()
        val oPitch = filters[1].filter(wrapAngle(pitchDeg - refPitch).toDouble(), dt).toFloat()
        val oRoll = filters[2].filter(wrapAngle(rollDeg - refRoll).toDouble(), dt).toFloat()
        val oX = filters[3].filter((tx - refX).toDouble(), dt).toFloat()
        val oY = filters[4].filter((ty - refY).toDouble(), dt).toFloat()
        val oZ = filters[5].filter((tz - refZ).toDouble(), dt).toFloat()

        return floatArrayOf(-oX, oY, oZ, oYaw, oPitch, oRoll)
    }
}
