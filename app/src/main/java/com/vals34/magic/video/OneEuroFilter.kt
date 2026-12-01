package com.vals34.magic.video

import kotlin.math.PI
import kotlin.math.abs

/**
 * Filtre One Euro : lissage à faible décalage, adapté au suivi de coins.
 * Voir Casiez, Roussel, Vogel (CHI 2012).
 *
 * [minCutoff] : lissage au repos (plus bas = plus lisse, plus de latence).
 * [beta] : relâchement du lissage quand la vitesse augmente.
 * [dCutoff] : lissage de l'estimée de dérivée.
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

    fun filter(value: Double, timestampSec: Double): Double {
        if (!initialized) {
            initialized = true
            prevHatX = value
            prevHatDx = 0.0
            prevTimestampSec = timestampSec
            return value
        }
        val dt = (timestampSec - prevTimestampSec).coerceAtLeast(MIN_DT)
        val dx = (value - prevHatX) / dt
        val hatDx = lowpass(dx, prevHatDx, alpha(dCutoff, dt))
        val cutoff = minCutoff + beta * abs(hatDx)
        val hatX = lowpass(value, prevHatX, alpha(cutoff, dt))
        prevHatX = hatX
        prevHatDx = hatDx
        prevTimestampSec = timestampSec
        return hatX
    }

    /** Dernière dérivée lissée (unités / seconde), 0 si pas encore initialisé. */
    fun lastDerivative(): Double = if (initialized) prevHatDx else 0.0

    fun lastValue(): Double? = if (initialized) prevHatX else null

    fun lastTimestamp(): Double? = if (initialized) prevTimestampSec else null

    val isInitialized: Boolean get() = initialized

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2.0 * PI * cutoff.coerceAtLeast(1e-6))
        return 1.0 / (1.0 + tau / dt)
    }

    private fun lowpass(value: Double, previous: Double, a: Double): Double {
        val alpha = a.coerceIn(0.0, 1.0)
        return alpha * value + (1.0 - alpha) * previous
    }

    companion object {
        private const val MIN_DT = 1e-6
    }
}

/**
 * Huit filtres One Euro (4 coins × x,y) plus conservation / extrapolation
 * pendant une brève perte de marqueur.
 */
class CornerSmoother(
    minCutoff: Double = 1.0,
    beta: Double = 0.007,
    private val holdSeconds: Double = 0.25,
) {
    private val filters: List<OneEuroFilter> = List(8) { OneEuroFilter(minCutoff, beta) }
    private var lastSmoothed: List<Float>? = null
    private var lostSinceSec: Double? = null

    fun reset() {
        filters.forEach { it.reset() }
        lastSmoothed = null
        lostSinceSec = null
    }

    fun observe(cornersXy: List<Float>, timestampSec: Double): List<Float> {
        require(cornersXy.size == 8) { "4 coins attendus (8 floats)" }
        val smoothed = cornersXy.mapIndexed { i, value ->
            filters[i].filter(value.toDouble(), timestampSec).toFloat()
        }
        lastSmoothed = smoothed
        lostSinceSec = null
        return smoothed
    }

    /**
     * Pendant une perte courte : extrapolation linéaire à partir de la
     * dérivée One Euro, tant que [holdSeconds] n'est pas dépassé.
     * Au-delà, `null` (marqueur réellement perdu). La vitesse d'extrapolation
     * est bornée à [MAX_EXTRAPOLATION_PX_PER_SEC] pour qu'un pic de bruit au
     * moment de la perte ne projette pas l'overlay hors champ.
     */
    fun holdOrInterpolate(timestampSec: Double): List<Float>? {
        val last = lastSmoothed ?: return null
        val t0 = filters[0].lastTimestamp() ?: return null
        val dt = timestampSec - t0
        if (dt < 0.0) return last
        if (dt > holdSeconds) return null
        if (lostSinceSec == null) lostSinceSec = timestampSec
        return last.mapIndexed { i, value ->
            val v = filters[i].lastDerivative().coerceIn(-MAX_EXTRAPOLATION_PX_PER_SEC, MAX_EXTRAPOLATION_PX_PER_SEC)
            (value + v * dt).toFloat()
        }
    }

    /**
     * Opacité de l'overlay : 1 tant que le marqueur est vu, puis fondu linéaire
     * vers 0 sur la seconde moitié de la fenêtre de hold. Évite qu'une
     * incrustation « saute » quand la main cache brièvement le marqueur.
     */
    fun opacityAt(timestampSec: Double): Float {
        val t0 = filters[0].lastTimestamp() ?: return 0f
        val dt = timestampSec - t0
        if (dt <= holdSeconds / 2) return 1f
        if (dt >= holdSeconds) return 0f
        return (1.0 - (dt - holdSeconds / 2) / (holdSeconds / 2)).toFloat()
    }

    /** Vitesse moyenne des 4 coins (px/s) en x et y, pour le flou de mouvement. */
    fun velocity(): Pair<Float, Float> {
        var vx = 0.0
        var vy = 0.0
        for (c in 0 until 4) {
            vx += filters[c * 2].lastDerivative()
            vy += filters[c * 2 + 1].lastDerivative()
        }
        return (vx / 4).toFloat() to (vy / 4).toFloat()
    }

    /** Vitesse de chaque coin (8 floats x0,y0..x3,y3 en px/s) : rotation et zoom compris. */
    fun cornerVelocities(): List<Float> = List(8) { filters[it].lastDerivative().toFloat() }

    companion object {
        const val MAX_EXTRAPOLATION_PX_PER_SEC: Double = 3000.0
    }
}
