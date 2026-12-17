package com.vals34.magic.vision

import kotlin.math.PI
import kotlin.math.abs

/**
 * Filtre One Euro (Casiez, Roussel, Vogel, CHI 2012). Repris de
 * app/src/main/java/com/vals34/magic/video/OneEuroFilter.kt (ce dépôt, v0.5.1, testé).
 * Ici utilisé hors ligne, dans les deux sens, pour un lissage sans retard.
 */
class OneEuroFilter(
    var minCutoff: Double = 1.0,
    var beta: Double = 0.007,
    var dCutoff: Double = 1.0,
) {
    private var initialized = false
    private var prevHatX = 0.0
    private var prevHatDx = 0.0
    private var prevTimestampSec = 0.0

    fun reset() {
        initialized = false
        prevHatX = 0.0
        prevHatDx = 0.0
        prevTimestampSec = 0.0
    }

    /** [timestampSec] doit être monotone (croissant OU décroissant : seul |dt| compte). */
    fun filter(value: Double, timestampSec: Double): Double {
        if (!initialized) {
            initialized = true
            prevHatX = value
            prevHatDx = 0.0
            prevTimestampSec = timestampSec
            return value
        }
        val dt = abs(timestampSec - prevTimestampSec).coerceAtLeast(MIN_DT)
        val dx = (value - prevHatX) / dt
        val hatDx = lowpass(dx, prevHatDx, alpha(dCutoff, dt))
        val cutoff = minCutoff + beta * abs(hatDx)
        val hatX = lowpass(value, prevHatX, alpha(cutoff, dt))
        prevHatX = hatX
        prevHatDx = hatDx
        prevTimestampSec = timestampSec
        return hatX
    }

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2.0 * PI * cutoff.coerceAtLeast(1e-6))
        return 1.0 / (1.0 + tau / dt)
    }

    private fun lowpass(value: Double, previous: Double, a: Double): Double {
        val alpha = a.coerceIn(0.0, 1.0)
        return alpha * value + (1.0 - alpha) * previous
    }

    private companion object {
        const val MIN_DT = 1e-6
    }
}
