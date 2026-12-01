package com.vals34.magic.overlay

import kotlin.math.min

/**
 * Composition alpha en Kotlin pur, sur des tableaux RGBA 8 bits (ordre OpenCV
 * `CV_8UC4` après `Utils.bitmapToMat` / `COLOR_YUV2RGBA_I420`).
 *
 * L'overlay est stocké en **alpha prémultiplié** : l'interpolation bilinéaire
 * du warp et le flou de mouvement peuvent alors moyenner les pixels sans
 * halo sombre sur les bords (problème classique de l'alpha « droit »).
 */
object AlphaBlend {

    /** Arrondi exact de v/255 pour v ∈ [0, 255·255]. */
    fun div255(v: Int): Int = (v + 128 + ((v + 128) shr 8)) shr 8

    /**
     * `dst = src·o + dst·(1 − αsrc·o)` pour [pixelCount] pixels.
     * [dst] : vidéo RGBA (alpha ignoré, laissé opaque). [src] : overlay prémultiplié.
     * [opacity] ∈ [0,1] : fondu global (perte de tracking).
     */
    fun blendPremultiplied(dst: ByteArray, src: ByteArray, pixelCount: Int, opacity: Float = 1f) {
        val o = (opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        if (o == 0) return
        var i = 0
        val end = pixelCount * 4
        while (i < end) {
            var a = src[i + 3].toInt() and 0xFF
            if (a != 0) {
                if (o != 255) a = div255(a * o)
                val inv = 255 - a
                for (c in 0 until 3) {
                    var s = src[i + c].toInt() and 0xFF
                    if (o != 255) s = div255(s * o)
                    val d = dst[i + c].toInt() and 0xFF
                    dst[i + c] = min(255, s + div255(d * inv)).toByte()
                }
                dst[i + 3] = 0xFF.toByte()
            }
            i += 4
        }
    }

    /**
     * Facteur de fondu de bord (0 au bord → 1 à [featherPx] pixels du bord),
     * courbe smoothstep pour un dégradé sans cassure visible.
     */
    fun featherFactor(x: Int, y: Int, width: Int, height: Int, featherPx: Float): Float {
        if (featherPx <= 0f) return 1f
        val dx = min(x + 0.5f, width - x - 0.5f)
        val dy = min(y + 0.5f, height - y - 0.5f)
        val t = (min(dx, dy) / featherPx).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Pixels Android ARGB (non prémultipliés, `Bitmap.getPixels`) → RGBA
     * prémultiplié avec bords adoucis de [featherPx].
     */
    fun premultiplyArgb(pixels: IntArray, width: Int, height: Int, featherPx: Float, out: ByteArray) {
        require(pixels.size >= width * height && out.size >= width * height * 4)
        var p = 0
        var o = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val c = pixels[p++]
                val f = featherFactor(x, y, width, height, featherPx)
                val a = (((c ushr 24) and 0xFF) * f + 0.5f).toInt()
                out[o] = div255(((c shr 16) and 0xFF) * a).toByte()
                out[o + 1] = div255(((c shr 8) and 0xFF) * a).toByte()
                out[o + 2] = div255((c and 0xFF) * a).toByte()
                out[o + 3] = a.toByte()
                o += 4
            }
        }
    }
}
