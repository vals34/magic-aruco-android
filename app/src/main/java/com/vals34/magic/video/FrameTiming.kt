package com.vals34.magic.video

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Décimation de cadence : garde les frames source qui tombent au plus près
 * d'une grille à [targetFps]. Si la cible ≥ source, tout est gardé.
 * Les timestamps d'origine sont conservés (pas de dérive audio/vidéo).
 */
class FrameDecimator(sourceFps: Float, targetFps: Float) {
    private val intervalUs: Long =
        if (targetFps <= 0f || targetFps >= sourceFps - 0.5f) 0L else (1_000_000.0 / targetFps).toLong()
    private val toleranceUs = intervalUs / 4
    private var nextUs: Long? = null

    fun shouldKeep(ptsUs: Long): Boolean {
        if (intervalUs <= 0L) return true
        val next = nextUs
        if (next == null) {
            nextUs = ptsUs + intervalUs
            return true
        }
        if (ptsUs + toleranceUs < next) return false
        var n = next
        while (n <= ptsUs + toleranceUs) n += intervalUs
        nextUs = n
        return true
    }
}

/**
 * Garantit des PTS strictement croissants pour l'encodeur/muxer (certains
 * fichiers ont des doublons ou des B-frames mal horodatées → MediaMuxer refuse).
 */
class MonotonicPts {
    private var last = Long.MIN_VALUE

    fun next(ptsUs: Long): Long {
        val out = if (last != Long.MIN_VALUE && ptsUs <= last) last + 1 else ptsUs
        last = out
        return out
    }

    val lastUs: Long get() = if (last == Long.MIN_VALUE) 0L else last
}

/** Limite le débit des callbacks de progression (notification, StateFlow). */
class ProgressThrottle(private val step: Float = 0.005f) {
    private var lastEmitted = -1f

    /** @return la valeur à émettre, ou null si le changement est trop faible. */
    fun offer(value: Float): Float? {
        val v = value.coerceIn(0f, 1f)
        if (lastEmitted < 0f || v >= 1f || abs(v - lastEmitted) >= step) {
            lastEmitted = v
            return v
        }
        return null
    }

    companion object {
        /** Progression vidéo d'après le PTS ; fourchette [0.02, 0.98] réservée aux frames. */
        fun fraction(ptsUs: Long, durationUs: Long): Float {
            if (durationUs <= 0L) return 0.02f
            return (0.02f + 0.96f * (ptsUs.toFloat() / durationUs)).coerceIn(0.02f, 0.98f)
        }
    }
}

/** Géométrie pure : taille de sortie, rotation, zone d'intérêt d'un quad. */
object FrameGeometry {

    /**
     * Inscrit la source dans le cadre du plan, **quelle que soit l'orientation**
     * (un plan 1920×1080 accepte une source portrait 1080×1920 sans déformation).
     * Jamais d'agrandissement ; dimensions paires.
     */
    fun fitOutput(srcWidth: Int, srcHeight: Int, capWidth: Int?, capHeight: Int?): Pair<Int, Int> {
        val w = YuvConverter.evenFloor(srcWidth)
        val h = YuvConverter.evenFloor(srcHeight)
        if (capWidth == null || capHeight == null || capWidth <= 0 || capHeight <= 0) return w to h
        val capLong = max(capWidth, capHeight).toDouble()
        val capShort = min(capWidth, capHeight).toDouble()
        val scale = min(1.0, min(capLong / max(w, h), capShort / min(w, h)))
        if (scale >= 1.0) return w to h
        return YuvConverter.evenFloor((w * scale).roundToInt()) to YuvConverter.evenFloor((h * scale).roundToInt())
    }

    /** Rotation conteneur normalisée à 0/90/180/270 (autre → 0). */
    fun normalizeRotation(degrees: Int): Int {
        val d = ((degrees % 360) + 360) % 360
        return if (d % 90 == 0) d else 0
    }

    /**
     * Rectangle englobant (x, y, w, h) d'un quad de 8 floats, élargi de [pad]
     * et rogné au cadre. null si vide / hors cadre.
     */
    fun quadBounds(cornersXy: FloatArray, frameWidth: Int, frameHeight: Int, pad: Int): IntArray? {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val x = cornersXy[i * 2]
            val y = cornersXy[i * 2 + 1]
            if (!x.isFinite() || !y.isFinite()) return null
            minX = min(minX, x); maxX = max(maxX, x)
            minY = min(minY, y); maxY = max(maxY, y)
        }
        val x0 = max(0, kotlin.math.floor(minX).toInt() - pad)
        val y0 = max(0, kotlin.math.floor(minY).toInt() - pad)
        val x1 = min(frameWidth, kotlin.math.ceil(maxX).toInt() + pad + 1)
        val y1 = min(frameHeight, kotlin.math.ceil(maxY).toInt() + pad + 1)
        if (x1 - x0 < 2 || y1 - y0 < 2) return null
        return intArrayOf(x0, y0, x1 - x0, y1 - y0)
    }

    /**
     * Quad convexe, non dégénéré (aire ≥ [minArea]) : rejette les détections
     * aberrantes qui donneraient une homographie explosive.
     */
    fun isUsableQuad(cornersXy: FloatArray, minArea: Float = 16f): Boolean {
        var sign = 0
        var area2 = 0f
        for (i in 0 until 4) {
            val ax = cornersXy[i * 2]; val ay = cornersXy[i * 2 + 1]
            val j = (i + 1) % 4; val k = (i + 2) % 4
            val bx = cornersXy[j * 2]; val by = cornersXy[j * 2 + 1]
            val cx = cornersXy[k * 2]; val cy = cornersXy[k * 2 + 1]
            val cross = (bx - ax) * (cy - by) - (by - ay) * (cx - bx)
            val s = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
            if (s == 0) return false
            if (sign == 0) sign = s else if (s != sign) return false
            area2 += ax * by - bx * ay
        }
        return abs(area2) / 2f >= minArea
    }

    /**
     * Aligne une ROI (x, y, w, h) sur des coordonnées paires, pour qu'elle
     * recouvre des blocs chroma 2×2 entiers en I420. Le cadre doit être pair.
     */
    fun alignEven(roi: IntArray, frameWidth: Int, frameHeight: Int): IntArray {
        val x0 = roi[0] and 1.inv()
        val y0 = roi[1] and 1.inv()
        val x1 = min(frameWidth, (roi[0] + roi[2] + 1) and 1.inv())
        val y1 = min(frameHeight, (roi[1] + roi[3] + 1) and 1.inv())
        return intArrayOf(x0, y0, x1 - x0, y1 - y0)
    }

    /**
     * Rectangle de crop décodeur (bornes **inclusives** façon MediaFormat
     * crop-left/top/right/bottom) ramené dans le buffer [bufW]×[bufH].
     * Protège des crops incohérents (right < left, hors buffer) vus sur
     * certains décodeurs avec des flux abîmés.
     * @return (left, top, width, height), largeur/hauteur ≥ 2.
     */
    fun sanitizeCrop(left: Int, top: Int, right: Int, bottom: Int, bufWidth: Int, bufHeight: Int): IntArray {
        val bufW = bufWidth.coerceAtLeast(2)
        val bufH = bufHeight.coerceAtLeast(2)
        val l = left.coerceIn(0, max(0, bufW - 2))
        val t = top.coerceIn(0, max(0, bufH - 2))
        val r = right.coerceIn(l + 1, bufW - 1)
        val b = bottom.coerceIn(t + 1, bufH - 1)
        return intArrayOf(l, t, r - l + 1, b - t + 1)
    }
}
