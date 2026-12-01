package com.vals34.magic.overlay

import kotlin.math.abs

/**
 * Géométrie projective pure : homographie carré unité → quad du marqueur.
 *
 * Le placement d'un slot (échelle, décalage) est défini dans le **repère du
 * marqueur** : carré unité (0,0)–(1,1), centre (0.5, 0.5). Il est ensuite
 * projeté par l'homographie. Contrairement à un agrandissement autour du
 * centroïde 2D, ce placement reste cohérent en perspective : le centre du slot
 * est l'intersection des diagonales et le rapport des bords est respecté.
 */
object QuadMath {

    /**
     * Homographie (row-major, h33 = 1) envoyant (0,0),(1,0),(1,1),(0,1) sur
     * les coins TL,TR,BR,BL [cornersXy]. Formule de Heckbert (1989).
     * @return null si le quad est dégénéré.
     */
    fun unitSquareToQuad(cornersXy: FloatArray): DoubleArray? {
        val x0 = cornersXy[0].toDouble(); val y0 = cornersXy[1].toDouble()
        val x1 = cornersXy[2].toDouble(); val y1 = cornersXy[3].toDouble()
        val x2 = cornersXy[4].toDouble(); val y2 = cornersXy[5].toDouble()
        val x3 = cornersXy[6].toDouble(); val y3 = cornersXy[7].toDouble()
        val sx = x0 - x1 + x2 - x3
        val sy = y0 - y1 + y2 - y3
        val a: Double; val b: Double; val c: Double
        val d: Double; val e: Double; val f: Double
        val g: Double; val h: Double
        if (abs(sx) < 1e-9 && abs(sy) < 1e-9) {
            a = x1 - x0; b = x2 - x1; c = x0
            d = y1 - y0; e = y2 - y1; f = y0
            g = 0.0; h = 0.0
        } else {
            val dx1 = x1 - x2; val dx2 = x3 - x2
            val dy1 = y1 - y2; val dy2 = y3 - y2
            val den = dx1 * dy2 - dx2 * dy1
            if (abs(den) < 1e-12) return null
            g = (sx * dy2 - dx2 * sy) / den
            h = (dx1 * sy - sx * dy1) / den
            a = x1 - x0 + g * x1; b = x3 - x0 + h * x3; c = x0
            d = y1 - y0 + g * y1; e = y3 - y0 + h * y3; f = y0
        }
        return doubleArrayOf(a, b, c, d, e, f, g, h, 1.0)
    }

    /** Projette (u, v) ; écrit x, y dans [out] à [offset]. */
    fun project(hm: DoubleArray, u: Double, v: Double, out: FloatArray, offset: Int) {
        val w = hm[6] * u + hm[7] * v + hm[8]
        out[offset] = ((hm[0] * u + hm[1] * v + hm[2]) / w).toFloat()
        out[offset + 1] = ((hm[3] * u + hm[4] * v + hm[5]) / w).toFloat()
    }

    /**
     * Quad du slot : carré du marqueur mis à l'échelle [scale] autour de son
     * centre puis décalé de ([offsetX], [offsetY]) en largeurs de marqueur.
     * Écrit 8 floats dans [out]. @return false si le quad source est dégénéré.
     */
    fun slotQuad(cornersXy: FloatArray, scale: Float, offsetX: Float, offsetY: Float, out: FloatArray): Boolean {
        if (scale == 1f && offsetX == 0f && offsetY == 0f) {
            cornersXy.copyInto(out, 0, 0, 8)
            return true
        }
        val hm = unitSquareToQuad(cornersXy) ?: return false
        val half = scale / 2.0
        val cu = 0.5 + offsetX
        val cv = 0.5 + offsetY
        project(hm, cu - half, cv - half, out, 0)
        project(hm, cu + half, cv - half, out, 2)
        project(hm, cu + half, cv + half, out, 4)
        project(hm, cu - half, cv + half, out, 6)
        return true
    }

    /**
     * Quad du slot à la pose courante + traînée de chacun de ses coins.
     * La traînée est calculée en projetant les poses de début et de fin
     * d'obturation (coins marqueur ∓ traînée/2). Elle tient donc compte de
     * l'échelle et du décalage : un slot agrandi tourne « plus vite » sur ses bords.
     */
    fun slotQuadAndStreaks(
        markerCorners: FloatArray,
        markerStreaks: FloatArray,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        quadOut: FloatArray,
        streakOut: FloatArray,
    ): Boolean {
        if (!slotQuad(markerCorners, scale, offsetX, offsetY, quadOut)) return false
        val a = FloatArray(8) { markerCorners[it] - markerStreaks[it] / 2 }
        val b = FloatArray(8) { markerCorners[it] + markerStreaks[it] / 2 }
        val qa = FloatArray(8)
        val qb = FloatArray(8)
        if (!slotQuad(a, scale, offsetX, offsetY, qa) || !slotQuad(b, scale, offsetX, offsetY, qb)) {
            streakOut.fill(0f)
            return true
        }
        for (k in 0 until 8) streakOut[k] = qb[k] - qa[k]
        return true
    }
}
