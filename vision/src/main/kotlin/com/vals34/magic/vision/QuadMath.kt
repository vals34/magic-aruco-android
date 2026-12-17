package com.vals34.magic.vision

import kotlin.math.abs

/**
 * Repris tel quel de app/src/main/java/com/vals34/magic/overlay/QuadMath.kt (ce dépôt, v0.5.1,
 * testé) : homographie carré unité → quad, formule de Heckbert (1989).
 */
internal object QuadMath {
    /**
     * Homographie (row-major, h33 = 1) envoyant (0,0),(1,0),(1,1),(0,1) sur
     * les coins TL,TR,BR,BL [cornersXy]. @return null si le quad est dégénéré.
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
}
