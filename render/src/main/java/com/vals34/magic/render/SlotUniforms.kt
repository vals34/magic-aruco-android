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
 * Calcul pur (testé en JVM) des uniformes du shader pour une frame. Pour chaque couche
 * (un marqueur : prédiction + effacement, ou effacement seul) :
 * - [Slot.toPlane] : coordonnée de texture de la frame (s,t ; t vers le haut) → plan du marqueur
 *   (marqueur = carré unité, v vers le bas, ordre ArUco TL,TR,BR,BL) — homographie inverse par pixel ;
 * - [Slot.toTex] : plan du marqueur → texture (échantillonnage du papier autour du marqueur) ;
 * - [Slot.rect] : rectangle de la prédiction dans le plan (gauche, haut, largeur, hauteur) ;
 * - [Slot.params] : opacité, encre présente (1/0), flou de bougé (dans le plan du marqueur).
 * Matrices en colonne-major (format GLSL).
 */
object SlotUniforms {
    const val MAX_SLOTS: Int = 4

    /** Fraction de l'intervalle entre deux images pendant laquelle l'obturateur est ouvert (flou). */
    const val SHUTTER: Float = 0.5f
    /** Flou de bougé max, en côtés de marqueur. */
    const val MAX_BLUR: Float = 0.25f

    /** Une couche = un marqueur. [inkIndex] = indice de l'overlay (prédiction), -1 = effacement seul. */
    data class Layer(val placement: SlotPlacement, val inkIndex: Int) {
        val markerId: Int get() = placement.markerId
    }

    class Slot(val toPlane: FloatArray, val toTex: FloatArray, val rect: FloatArray, val params: FloatArray) {
        val opacity: Float get() = params[0]
    }

    /**
     * Couches à dessiner : une par marqueur. Les prédictions d'abord (si deux prédictions visent le
     * même marqueur, seule la première est gardée — l'app empêche ce cas en amont), puis, si
     * [eraseUnassigned], tous les autres marqueurs présents dans [track] sont effacés (papier seul).
     */
    fun plan(track: TrackData, overlays: List<SlotPlacement>, eraseUnassigned: Boolean = true): List<Layer> {
        val out = ArrayList<Layer>()
        val used = HashSet<Int>()
        overlays.forEachIndexed { i, p -> if (used.add(p.markerId) && out.size < MAX_SLOTS) out += Layer(p, i) }
        if (eraseUnassigned) {
            for (id in track.markerIds().sorted()) {
                if (out.size >= MAX_SLOTS) break
                if (used.add(id)) out += Layer(SlotPlacement(id), -1)
            }
        }
        return out
    }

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
        return if (track.rotationDegrees == 90) {
            floatArrayOf(0f, w, 0f, h, 0f, 0f, 0f, 0f, 1f)
        } else {
            floatArrayOf(0f, -w, w, -h, 0f, h, 0f, 0f, 1f)
        }
    }

    fun compute(
        track: TrackData,
        frame: FrameTrack?,
        next: FrameTrack?,
        layers: List<Layer>,
        texWidth: Int,
        texHeight: Int,
    ): List<Slot?> {
        require(layers.size <= MAX_SLOTS) { "au plus $MAX_SLOTS couches" }
        if (frame == null) return layers.map { null }
        val t2p = texToTrack(track, texWidth, texHeight)
        val p2t = Homography.invert(t2p)
        return layers.map { layer ->
            val m = frame.marker(layer.markerId)
            if (m == null || m.opacity <= 0f) return@map null
            val planeToImg = runCatching { Homography.fromQuads(Quad.UNIT, m.corners) }.getOrNull() ?: return@map null
            val imgToPlane = runCatching { Homography.invert(planeToImg) }.getOrNull() ?: return@map null
            val toPlane = Homography.multiply(imgToPlane, t2p)
            val toTex = Homography.multiply(p2t, planeToImg)
            val r = SlotGeometry.slotRectInMarkerPlane(layer.placement)
            val rect = floatArrayOf(r.tl.x, r.tl.y, r.tr.x - r.tl.x, r.bl.y - r.tl.y)
            var bu = 0f
            var bv = 0f
            val n = next?.marker(layer.markerId)
            if (n != null && n.opacity > 0f) {
                val c = Homography.apply(imgToPlane, n.corners.center())
                bu = (c.x - 0.5f) * SHUTTER
                bv = (c.y - 0.5f) * SHUTTER
                val len = hypot(bu, bv)
                if (len > MAX_BLUR) {
                    bu *= MAX_BLUR / len
                    bv *= MAX_BLUR / len
                }
            }
            Slot(toColumnMajor(toPlane), toColumnMajor(toTex), rect, floatArrayOf(m.opacity, if (layer.inkIndex >= 0) 1f else 0f, bu, bv))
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
