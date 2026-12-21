package com.rhartworks.headsync

import kotlin.math.PI
import kotlin.math.abs

class OneEuroFilter(
    private val mincutoff: Double = 1.0,
    private val beta: Double = 0.0,
    private val dcutoff: Double = 1.0
) {
    private var xPrev: Double? = null
    private var dxPrev: Double = 0.0

    private fun lowPass(alpha: Double, x: Double, prev: Double): Double =
        alpha * x + (1.0 - alpha) * prev

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2.0 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }

    fun filter(x: Double, dt: Double): Double {
        val prev = xPrev
        if (prev == null) {
            xPrev = x
            return x
        }
        val safeDt = dt.coerceIn(1.0 / 120.0, 0.25)
        val dx = (x - prev) / safeDt
        val edx = lowPass(alpha(dcutoff, safeDt), dx, dxPrev)
        dxPrev = edx
        val cutoff = mincutoff + beta * abs(edx)
        val filtered = lowPass(alpha(cutoff, safeDt), x, prev)
        xPrev = filtered
        return filtered
    }

    fun reset() {
        xPrev = null
        dxPrev = 0.0
    }
}
