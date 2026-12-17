package com.vals34.magic.vision

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Image ARGB 8888 (non prémultipliée), indépendante d'Android (Bitmap côté app). */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height))

/**
 * Compositeur CPU de référence : mêmes maths que le shader GL du module render
 * (homographie image → overlay, échantillonnage bilinéaire, opacité, gain de luminosité).
 * Sert aux tests JVM sur vraies vidéos et de base au rendu de secours.
 */
object CpuCompositor {
    data class Layer(val placement: SlotPlacement, val image: ArgbImage)

    /** Dessine dans [frame] (ARGB, width × height) chaque overlay dont le marqueur est présent dans [track]. */
    fun composite(frame: IntArray, width: Int, height: Int, track: FrameTrack?, layers: List<Layer>) {
        if (track == null) return
        for (layer in layers) {
            val m = track.marker(layer.placement.markerId) ?: continue
            if (m.opacity <= 0f) continue
            drawLayer(frame, width, height, m, layer)
        }
    }

    private fun drawLayer(frame: IntArray, width: Int, height: Int, m: MarkerSample, layer: Layer) {
        val quad = SlotGeometry.overlayQuad(m.corners, layer.placement)
        val h = Homography.fromQuads(quad, Quad.UNIT)
        val pts = quad.points()
        val x0 = max(0, floor(pts.minOf { it.x }).toInt())
        val x1 = min(width - 1, ceil(pts.maxOf { it.x }).toInt())
        val y0 = max(0, floor(pts.minOf { it.y }).toInt())
        val y1 = min(height - 1, ceil(pts.maxOf { it.y }).toInt())
        val img = layer.image
        val gain = m.lumaGain
        for (y in y0..y1) {
            for (x in x0..x1) {
                val px = x + 0.5f
                val py = y + 0.5f
                val w = h[6] * px + h[7] * py + h[8]
                val u = (h[0] * px + h[1] * py + h[2]) / w
                val v = (h[3] * px + h[4] * py + h[5]) / w
                if (u < 0f || u > 1f || v < 0f || v > 1f) continue
                val s = sampleBilinear(img, u * img.width - 0.5f, v * img.height - 0.5f)
                val a = ((s ushr 24) and 0xFF) / 255f * m.opacity
                if (a <= 0f) continue
                val idx = y * width + x
                val d = frame[idx]
                val r = blend((d shr 16) and 0xFF, (((s shr 16) and 0xFF) * gain), a)
                val g = blend((d shr 8) and 0xFF, (((s shr 8) and 0xFF) * gain), a)
                val b = blend(d and 0xFF, ((s and 0xFF) * gain), a)
                frame[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun blend(dst: Int, src: Float, a: Float): Int = (dst + (min(255f, src) - dst) * a + 0.5f).toInt().coerceIn(0, 255)

    private fun sampleBilinear(img: ArgbImage, fx: Float, fy: Float): Int {
        val x = fx.coerceIn(0f, (img.width - 1).toFloat())
        val y = fy.coerceIn(0f, (img.height - 1).toFloat())
        val xi = x.toInt()
        val yi = y.toInt()
        val xj = min(xi + 1, img.width - 1)
        val yj = min(yi + 1, img.height - 1)
        val tx = x - xi
        val ty = y - yi
        val p = img.pixels
        val c00 = p[yi * img.width + xi]
        val c10 = p[yi * img.width + xj]
        val c01 = p[yj * img.width + xi]
        val c11 = p[yj * img.width + xj]
        var out = 0
        for (shift in intArrayOf(24, 16, 8, 0)) {
            val a = ((c00 shr shift) and 0xFF) * (1 - tx) + ((c10 shr shift) and 0xFF) * tx
            val b = ((c01 shr shift) and 0xFF) * (1 - tx) + ((c11 shr shift) and 0xFF) * tx
            out = out or (((a * (1 - ty) + b * ty) + 0.5f).toInt().coerceIn(0, 255) shl shift)
        }
        return out
    }
}
