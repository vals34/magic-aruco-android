package com.vals34.magic.overlay

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Flou de mouvement calé sur la vitesse du marqueur (Kotlin pur).
 *
 * Une caméra réelle intègre la lumière pendant le temps d'obturation : un objet
 * qui se déplace de v px/s laisse une traînée de `v · shutter / fps` pixels.
 * L'overlay doit avoir la même traînée que le décor, sinon il « flotte ».
 * Le noyau est appliqué (filter2D) à l'overlay déjà warpé et prémultiplié.
 */
object MotionBlur {
    /** Obturateur 180° par défaut : exposition = moitié de la durée d'une frame. */
    const val DEFAULT_SHUTTER_FRACTION: Float = 0.5f

    /** Longueur max de traînée (px) : borne le coût et les valeurs aberrantes. */
    const val MAX_LENGTH_PX: Float = 48f

    /** En-dessous, pas de flou (invisible, et économise un filter2D). */
    const val MIN_LENGTH_PX: Float = 1.0f

    /** Vecteur de traînée (px) pour une vitesse (px/s). */
    fun streak(
        vx: Float,
        vy: Float,
        fps: Float,
        shutterFraction: Float = DEFAULT_SHUTTER_FRACTION,
    ): Pair<Float, Float> {
        if (fps <= 0f) return 0f to 0f
        val k = shutterFraction / fps
        var dx = vx * k
        var dy = vy * k
        val len = hypot(dx, dy)
        if (len > MAX_LENGTH_PX) {
            val s = MAX_LENGTH_PX / len
            dx *= s
            dy *= s
        }
        return dx to dy
    }

    /** Noyau carré impair `size×size`, somme 1, valeurs ligne par ligne. */
    class Kernel(val size: Int, val values: FloatArray)

    /**
     * Noyau linéaire le long de (dx, dy), centré, construit par échantillonnage
     * du segment avec dépôt bilinéaire (anticrénelé pour les angles obliques).
     * @return null si la traînée est trop courte pour être visible.
     */
    fun kernel(dx: Float, dy: Float): Kernel? {
        val len = hypot(dx, dy)
        if (len < MIN_LENGTH_PX) return null
        val half = ceil(maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) / 2f).toInt() + 1
        val size = half * 2 + 1
        val k = FloatArray(size * size)
        val samples = (ceil(len).toInt() * 2 + 1).coerceAtLeast(3)
        for (i in 0 until samples) {
            val t = i.toFloat() / (samples - 1) - 0.5f
            val x = half + t * dx
            val y = half + t * dy
            val x0 = floor(x).toInt()
            val y0 = floor(y).toInt()
            val fx = x - x0
            val fy = y - y0
            deposit(k, size, x0, y0, (1 - fx) * (1 - fy))
            deposit(k, size, x0 + 1, y0, fx * (1 - fy))
            deposit(k, size, x0, y0 + 1, (1 - fx) * fy)
            deposit(k, size, x0 + 1, y0 + 1, fx * fy)
        }
        val sum = k.sum()
        if (sum > 0f) for (i in k.indices) k[i] /= sum
        return Kernel(size, k)
    }

    /**
     * Traînée par coin (px) depuis les vitesses des 4 coins (8 floats, px/s).
     * Chaque traînée est bornée à [MAX_LENGTH_PX].
     */
    fun cornerStreaks(
        cornerVelocities: FloatArray,
        fps: Float,
        shutterFraction: Float = DEFAULT_SHUTTER_FRACTION,
        out: FloatArray = FloatArray(8),
    ): FloatArray {
        for (c in 0 until 4) {
            val (dx, dy) = streak(cornerVelocities[c * 2], cornerVelocities[c * 2 + 1], fps, shutterFraction)
            out[c * 2] = dx
            out[c * 2 + 1] = dy
        }
        return out
    }

    /** Traînée moyenne (translation pure). */
    fun meanStreak(streaks: FloatArray): Pair<Float, Float> {
        var x = 0f; var y = 0f
        for (c in 0 until 4) { x += streaks[c * 2]; y += streaks[c * 2 + 1] }
        return x / 4 to y / 4
    }

    /**
     * Écart max (px) entre la traînée d'un coin et la moyenne. Il est nul pour
     * une translation, et grand pour une rotation ou un zoom rapide (les coins
     * opposés vont alors dans des directions différentes).
     */
    fun nonTranslationalPx(streaks: FloatArray): Float {
        val (mx, my) = meanStreak(streaks)
        var worst = 0f
        for (c in 0 until 4) worst = maxOf(worst, hypot(streaks[c * 2] - mx, streaks[c * 2 + 1] - my))
        return worst
    }

    /** Seuil au-delà duquel on passe du noyau 2D à l'accumulation de poses. */
    const val ROTATION_THRESHOLD_PX: Float = 1.5f

    /** Nombre de poses sous-frame : ≈ 1 pose / 1.5 px de la plus longue traînée, borné [3, 12]. */
    fun subframeSamples(streaks: FloatArray): Int {
        var longest = 0f
        for (c in 0 until 4) longest = maxOf(longest, hypot(streaks[c * 2], streaks[c * 2 + 1]))
        return (ceil(longest / 1.5f).toInt() + 1).coerceIn(3, 12)
    }

    /**
     * Pose sous-frame [i] sur [n], centrée sur la pose courante : coins
     * décalés de s·traînée avec s ∈ [−0.5, 0.5] (fenêtre d'obturation).
     */
    fun subframeCorners(corners: FloatArray, streaks: FloatArray, i: Int, n: Int, out: FloatArray) {
        val s = if (n <= 1) 0f else i.toFloat() / (n - 1) - 0.5f
        for (k in 0 until 8) out[k] = corners[k] + s * streaks[k]
    }

    private fun deposit(k: FloatArray, size: Int, x: Int, y: Int, w: Float) {
        if (x in 0 until size && y in 0 until size) k[y * size + x] += w
    }
}
