package com.vals34.magic.vision

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Image ARGB 8888 (non prémultipliée), indépendante d'Android (Bitmap côté app). */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height))

/**
 * Réglages du « papier imité » (v0.7), partagés par le compositeur CPU et le shader GL.
 *
 * Idée (inpainting par interpolation de bord, « Coons patch » / interpolation transfinie) :
 * la zone du marqueur + [FILL_MARGIN] est remplacée, image par image, par une interpolation
 * des pixels RÉELS du papier pris juste autour (anneau entre [RING_START] et
 * RING_START + 2 × [RING_STEP], dans la marge blanche imprimée de 0,25 côté ; on garde le plus clair
 * des 3 échantillons : le papier est clair, ce qui écarte le flou du bord noir et les marqueurs voisins). La lumière,
 * l'ombre, le flou et la teinte du papier viennent donc de la vidéo elle-même, à chaque image.
 * La prédiction est ensuite « imprimée » dessus en mode produit (multiply) : le blanc de la
 * carte ou du fond devient le papier filmé, l'encre suit l'éclairage.
 * Un marqueur sans prédiction est simplement effacé (même remplissage, sans encre).
 */
object PaperFill {
    /** Demi-marge (en côtés de marqueur) de la zone remplacée autour du marqueur. */
    const val FILL_MARGIN: Float = 0.10f
    /** Fondu du bord de la zone remplacée vers l'image d'origine (raccord invisible). */
    const val FEATHER: Float = 0.03f
    /** Anneau d'échantillonnage du papier : 3 distances (le plus clair), dans la marge blanche 0,25. */
    const val RING_START: Float = 0.14f
    const val RING_STEP: Float = 0.04f
    /** Force de l'encre (1 = noir absolu ; < 1 = encre réelle qui renvoie un peu de lumière). */
    const val INK_STRENGTH: Float = 0.9f
    /** Grain ajouté au remplissage (en niveaux 0..255, ± la moitié). */
    const val GRAIN: Float = 3f

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Distance signée au bord de la zone remplacée (> 0 dedans), en côtés de marqueur. */
    fun fillDistance(u: Float, v: Float): Float {
        val f = FILL_MARGIN
        return min(min(u + f, 1f + f - u), min(v + f, 1f + f - v))
    }

    /** Bruit déterministe 0..1 (même hachage que le shader). */
    fun hash(x: Float, y: Float, seed: Float): Float {
        val d = (x + seed * 0.618f) * 12.9898f + (y - seed * 0.371f) * 78.233f
        val s = kotlin.math.sin(d.toDouble()).toFloat() * 43758.547f
        return s - floor(s)
    }
}

/**
 * Compositeur CPU de référence : mêmes maths que le shader GL du module render
 * (homographie, remplissage « papier » par interpolation de bord, encre en multiply).
 * Sert aux tests JVM sur vraies vidéos et de base au rendu de secours.
 */
object CpuCompositor {
    /** [image] null = marqueur sans prédiction : effacé (papier seul). */
    data class Layer(val placement: SlotPlacement, val image: ArgbImage?)

    /** Dessine dans [frame] (ARGB, width × height) chaque couche dont le marqueur est présent dans [track]. */
    fun composite(frame: IntArray, width: Int, height: Int, track: FrameTrack?, layers: List<Layer>, seed: Float = 0f) {
        if (track == null) return
        val src = frame.copyOf()
        for (layer in layers) {
            val m = track.marker(layer.placement.markerId) ?: continue
            if (m.opacity <= 0f) continue
            drawLayer(frame, src, width, height, m, layer, seed)
        }
    }

    /** Rendu « v0.6 » (overlay opaque couleur papier fixe) : gardé pour comparer avant / après. */
    fun compositeLegacy(frame: IntArray, width: Int, height: Int, track: FrameTrack?, layers: List<Layer>) {
        if (track == null) return
        for (layer in layers) {
            val img = layer.image ?: continue
            val m = track.marker(layer.placement.markerId) ?: continue
            if (m.opacity <= 0f) continue
            val quad = SlotGeometry.overlayQuad(m.corners, layer.placement)
            val h = Homography.fromQuads(quad, Quad.UNIT)
            forBox(quad.points(), width, height) { x, y ->
                val px = x + 0.5f
                val py = y + 0.5f
                val w = h[6] * px + h[7] * py + h[8]
                val u = (h[0] * px + h[1] * py + h[2]) / w
                val v = (h[3] * px + h[4] * py + h[5]) / w
                if (u < 0f || u > 1f || v < 0f || v > 1f) return@forBox
                val s = sampleBilinear(img.pixels, img.width, img.height, u * img.width - 0.5f, v * img.height - 0.5f)
                val a = ((s ushr 24) and 0xFF) / 255f * m.opacity
                if (a <= 0f) return@forBox
                val idx = y * width + x
                val d = frame[idx]
                val r = blend((d shr 16) and 0xFF, ((s shr 16) and 0xFF) * m.lumaGain, a)
                val g = blend((d shr 8) and 0xFF, ((s shr 8) and 0xFF) * m.lumaGain, a)
                val b = blend(d and 0xFF, (s and 0xFF) * m.lumaGain, a)
                frame[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun drawLayer(frame: IntArray, src: IntArray, width: Int, height: Int, m: MarkerSample, layer: Layer, seed: Float) {
        val toImg = Homography.fromQuads(Quad.UNIT, m.corners)
        val toPlane = Homography.invert(toImg)
        val rect = SlotGeometry.slotRectInMarkerPlane(layer.placement)
        val f = PaperFill.FILL_MARGIN
        val fillRect = Quad.rect(-f, -f, 1f + f, 1f + f)
        val box = (fillRect.points() + (if (layer.image != null) rect.points() else emptyList())).map { Homography.apply(toImg, it) }
        val img = layer.image
        // Échantillons de bord pré-calculés le long de chaque côté (mêmes valeurs que le shader, qui les
        // recalcule par pixel) : 64 pas par côté suffisent à l'échelle d'un marqueur.
        val n = 64
        val top = Array(n + 1) { i -> ring(src, width, height, toImg, -f + (1 + 2 * f) * i / n, -PaperFill.RING_START, 0f, -1f) }
        val bottom = Array(n + 1) { i -> ring(src, width, height, toImg, -f + (1 + 2 * f) * i / n, 1f + PaperFill.RING_START, 0f, 1f) }
        val left = Array(n + 1) { i -> ring(src, width, height, toImg, -PaperFill.RING_START, -f + (1 + 2 * f) * i / n, -1f, 0f) }
        val right = Array(n + 1) { i -> ring(src, width, height, toImg, 1f + PaperFill.RING_START, -f + (1 + 2 * f) * i / n, 1f, 0f) }
        val r = PaperFill.RING_START
        val c00 = ring(src, width, height, toImg, -r, -r, -0.7071f, -0.7071f)
        val c10 = ring(src, width, height, toImg, 1 + r, -r, 0.7071f, -0.7071f)
        val c11 = ring(src, width, height, toImg, 1 + r, 1 + r, 0.7071f, 0.7071f)
        val c01 = ring(src, width, height, toImg, -r, 1 + r, -0.7071f, 0.7071f)
        val side = Array(4) { FloatArray(4) }
        val corner = arrayOf(c00, c10, c01, c11)
        val comp = FloatArray(3)
        forBox(box, width, height) { x, y ->
            val p = Homography.apply(toPlane, Pt(x + 0.5f, y + 0.5f))
            val u = p.x
            val v = p.y
            val idx = y * width + x
            val d = frame[idx]
            comp[0] = ((d shr 16) and 0xFF).toFloat(); comp[1] = ((d shr 8) and 0xFF).toFloat(); comp[2] = (d and 0xFF).toFloat()
            var touched = false
            val dist = PaperFill.fillDistance(u, v)
            if (dist > 0f) {
                val a = ((u + f) / (1 + 2 * f)).coerceIn(0f, 1f)
                val b = ((v + f) / (1 + 2 * f)).coerceIn(0f, 1f)
                val ia = a * n
                val ib = b * n
                val wF = PaperFill.smoothstep(0f, PaperFill.FEATHER, dist)
                val g = (PaperFill.hash(x + 0.5f, y + 0.5f, seed) - 0.5f) * PaperFill.GRAIN
                for (k in 0 until 4) {
                    side[0][k] = lerpArr(top, ia, k); side[1][k] = lerpArr(bottom, ia, k)
                    side[2][k] = lerpArr(left, ib, k); side[3][k] = lerpArr(right, ib, k)
                }
                // Échantillon hors de l'image (marqueur coupé par le bord) : remplacé par la moyenne des valides.
                val fb = FloatArray(3)
                var nv = 0f
                for (sd in side) if (sd[3] >= 1f) { for (k in 0 until 3) fb[k] += sd[k]; nv += 1f }
                for (k in 0 until 3) fb[k] = if (nv > 0f) fb[k] / nv else comp[k]
                for (k in 0 until 3) {
                    fun v(s: FloatArray) = if (s[3] >= 1f) s[k] else fb[k]
                    val coons = (1 - b) * v(side[0]) + b * v(side[1]) + (1 - a) * v(side[2]) + a * v(side[3]) -
                        ((1 - a) * (1 - b) * v(corner[0]) + a * (1 - b) * v(corner[1]) + (1 - a) * b * v(corner[2]) + a * b * v(corner[3]))
                    comp[k] += (coons + g - comp[k]) * wF
                }
                touched = true
            }
            if (img != null) {
                val iu = (u - rect.tl.x) / (rect.tr.x - rect.tl.x)
                val iv = (v - rect.tl.y) / (rect.bl.y - rect.tl.y)
                if (iu in 0f..1f && iv in 0f..1f) {
                    val s = sampleBilinear(img.pixels, img.width, img.height, iu * img.width - 0.5f, iv * img.height - 0.5f)
                    val al = ((s ushr 24) and 0xFF) / 255f
                    if (al > 0f) {
                        for (k in 0 until 3) {
                            val c = ((s shr (16 - 8 * k)) and 0xFF) / 255f * al
                            comp[k] *= 1f - PaperFill.INK_STRENGTH * (al - c)
                        }
                        touched = true
                    }
                }
            }
            if (!touched) return@forBox
            val o = m.opacity
            val rr = blend((d shr 16) and 0xFF, comp[0], o)
            val gg = blend((d shr 8) and 0xFF, comp[1], o)
            val bb = blend(d and 0xFF, comp[2], o)
            frame[idx] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
    }

    private fun lerpArr(a: Array<FloatArray>, fi: Float, k: Int): Float {
        val i = fi.toInt().coerceIn(0, a.size - 1)
        val j = min(i + 1, a.size - 1)
        val t = fi - i
        return a[i][k] * (1 - t) + a[j][k] * t
    }

    /** Papier autour du point (u,v) du plan du marqueur : le plus clair de 3 échantillons vers l'extérieur. */
    private fun ring(src: IntArray, w: Int, h: Int, toImg: FloatArray, u: Float, v: Float, du: Float, dv: Float): FloatArray {
        var best = 0
        var bestLuma = -1
        for (i in 0 until 3) {
            val p = Homography.apply(toImg, Pt(u + du * PaperFill.RING_STEP * i, v + dv * PaperFill.RING_STEP * i))
            if (p.x < 0f || p.y < 0f || p.x > w || p.y > h) continue
            val c = sampleBilinear(src, w, h, p.x - 0.5f, p.y - 0.5f)
            val l = lumaOf(c)
            if (l > bestLuma) { bestLuma = l; best = c }
        }
        // [3] = 1 si au moins un échantillon est dans l'image.
        return floatArrayOf(((best shr 16) and 0xFF).toFloat(), ((best shr 8) and 0xFF).toFloat(), (best and 0xFF).toFloat(), if (bestLuma >= 0) 1f else 0f)
    }

    private fun lumaOf(c: Int): Int = ((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29

    private inline fun forBox(pts: List<Pt>, width: Int, height: Int, body: (Int, Int) -> Unit) {
        val x0 = max(0, floor(pts.minOf { it.x }).toInt())
        val x1 = min(width - 1, ceil(pts.maxOf { it.x }).toInt())
        val y0 = max(0, floor(pts.minOf { it.y }).toInt())
        val y1 = min(height - 1, ceil(pts.maxOf { it.y }).toInt())
        for (y in y0..y1) for (x in x0..x1) body(x, y)
    }

    private fun blend(dst: Int, src: Float, a: Float): Int = (dst + (min(255f, max(0f, src)) - dst) * a + 0.5f).toInt().coerceIn(0, 255)

    internal fun sampleBilinear(p: IntArray, iw: Int, ih: Int, fx: Float, fy: Float): Int {
        val x = fx.coerceIn(0f, (iw - 1).toFloat())
        val y = fy.coerceIn(0f, (ih - 1).toFloat())
        val xi = x.toInt()
        val yi = y.toInt()
        val xj = min(xi + 1, iw - 1)
        val yj = min(yi + 1, ih - 1)
        val tx = x - xi
        val ty = y - yi
        val c00 = p[yi * iw + xi]
        val c10 = p[yi * iw + xj]
        val c01 = p[yj * iw + xi]
        val c11 = p[yj * iw + xj]
        var out = 0
        for (shift in intArrayOf(24, 16, 8, 0)) {
            val a = ((c00 shr shift) and 0xFF) * (1 - tx) + ((c10 shr shift) and 0xFF) * tx
            val b = ((c01 shr shift) and 0xFF) * (1 - tx) + ((c11 shr shift) and 0xFF) * tx
            out = out or (((a * (1 - ty) + b * ty) + 0.5f).toInt().coerceIn(0, 255) shl shift)
        }
        return out
    }
}
