package com.vals34.magic.render

import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.Homography
import com.vals34.magic.vision.Pt
import com.vals34.magic.vision.Quad
import com.vals34.magic.vision.SlotGeometry
import com.vals34.magic.vision.SlotPlacement
import com.vals34.magic.vision.TrackData
import kotlin.math.hypot

/**
 * Calcul pur (testé en JVM) des uniformes du shader pour une frame : pour chaque slot, la
 * matrice 3x3 (colonne par colonne, format GLSL) qui envoie la coordonnée de texture de la
 * frame (s,t ; t vers le haut) sur la coordonnée de l'overlay (u,v ; v vers le bas, comme le
 * Bitmap), plus opacité, gain de luminosité et vecteur de flou de bougé (en u,v).
 */
object SlotUniforms {
    const val MAX_SLOTS: Int = 4

    /** Fraction de l'intervalle entre deux images pendant laquelle l'obturateur est ouvert (flou). */
    const val SHUTTER: Float = 0.5f
    const val MAX_BLUR_UV: Float = 0.15f

    class Slot(val matrix: FloatArray, val opacity: Float, val gain: Float, val blurU: Float, val blurV: Float)

    /**
     * Matrice (row-major) coordonnée de texture → pixel de [track] (orientation d'affichage).
     * Cas normal : Media3 présente aux effets la frame déjà tournée (mêmes proportions que la
     * piste). Si la texture a les dimensions inversées (90/270° non appliqués), on applique la
     * rotation nous-mêmes.
     */
    fun texToTrack(track: TrackData, texWidth: Int, texHeight: Int): FloatArray {
        val w = track.width.toFloat()
        val h = track.height.toFloat()
        val swapped = track.width != track.height &&
            (texWidth > texHeight) != (track.width > track.height) &&
            (track.rotationDegrees == 90 || track.rotationDegrees == 270)
        if (!swapped) {
            // x = s * W ; y = (1 - t) * H
            return floatArrayOf(w, 0f, 0f, 0f, -h, h, 0f, 0f, 1f)
        }
        // Texture = image encodée (largeur encodée = H, hauteur encodée = W), t vers le haut.
        // ex = s * H ; ey = (1 - t) * W
        return if (track.rotationDegrees == 90) {
            // affichage = encodée tournée de 90° horaire : x = W - ey, y = ex
            // x = W - (1 - t) W = t W ; y = s H
            floatArrayOf(0f, w, 0f, h, 0f, 0f, 0f, 0f, 1f)
        } else {
            // 270° : x = ey, y = H - ex → x = (1 - t) W ; y = H - s H
            floatArrayOf(0f, -w, w, -h, 0f, h, 0f, 0f, 1f)
        }
    }

    fun compute(
        track: TrackData,
        frame: FrameTrack?,
        next: FrameTrack?,
        placements: List<SlotPlacement>,
        texWidth: Int,
        texHeight: Int,
    ): List<Slot?> {
        require(placements.size <= MAX_SLOTS) { "au plus $MAX_SLOTS slots" }
        if (frame == null) return placements.map { null }
        val t2p = texToTrack(track, texWidth, texHeight)
        return placements.map { placement ->
            val m = frame.marker(placement.markerId)
            if (m == null || m.opacity <= 0f) return@map null
            val img2ov = runCatching { SlotGeometry.imageToOverlay(m.corners, placement) }.getOrNull() ?: return@map null
            val rowMajor = Homography.multiply(img2ov, t2p)
            var bu = 0f
            var bv = 0f
            val n = next?.marker(placement.markerId)
            if (n != null && n.opacity > 0f) {
                runCatching {
                    val c = SlotGeometry.overlayQuad(n.corners, placement).center()
                    val uv = Homography.apply(img2ov, c)
                    bu = (uv.x - 0.5f) * SHUTTER
                    bv = (uv.y - 0.5f) * SHUTTER
                    val len = hypot(bu, bv)
                    if (len > MAX_BLUR_UV) {
                        bu *= MAX_BLUR_UV / len
                        bv *= MAX_BLUR_UV / len
                    }
                }
            }
            Slot(toColumnMajor(rowMajor), m.opacity, m.lumaGain, bu, bv)
        }
    }

    /** Indice de la frame de [track] la plus proche de [ptsUs] (comme TrackData.at), -1 si vide. */
    fun indexAt(track: TrackData, ptsUs: Long): Int {
        val f = track.frames
        if (f.isEmpty()) return -1
        var lo = 0
        var hi = f.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (f[mid].ptsUs < ptsUs) lo = mid + 1 else hi = mid
        }
        if (lo > 0 && kotlin.math.abs(f[lo - 1].ptsUs - ptsUs) <= kotlin.math.abs(f[lo].ptsUs - ptsUs)) return lo - 1
        return lo
    }

    fun toColumnMajor(m: FloatArray): FloatArray = floatArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8])

    /** Applique une matrice colonne-major à (s,t) : même calcul que le shader (pour les tests). */
    fun applyColumnMajor(c: FloatArray, s: Float, t: Float): Pt {
        val x = c[0] * s + c[3] * t + c[6]
        val y = c[1] * s + c[4] * t + c[7]
        val z = c[2] * s + c[5] * t + c[8]
        return Pt(x / z, y / z)
    }

    /** Quad de l'overlay pour un marqueur (aide de debug / aperçu). */
    fun overlayQuad(marker: Quad, placement: SlotPlacement): Quad = SlotGeometry.overlayQuad(marker, placement)
}
