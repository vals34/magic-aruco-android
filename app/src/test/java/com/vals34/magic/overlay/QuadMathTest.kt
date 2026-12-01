package com.vals34.magic.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadMathTest {
    private val square = floatArrayOf(100f, 100f, 200f, 100f, 200f, 200f, 100f, 200f)
    private val persp = floatArrayOf(100f, 100f, 300f, 120f, 280f, 260f, 120f, 220f)

    @Test
    fun homographyMapsUnitCorners() {
        for (q in listOf(square, persp)) {
            val hm = QuadMath.unitSquareToQuad(q)!!
            val out = FloatArray(2)
            val uv = listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
            uv.forEachIndexed { i, (u, v) ->
                QuadMath.project(hm, u, v, out, 0)
                assertEquals(q[i * 2], out[0], 1e-3f)
                assertEquals(q[i * 2 + 1], out[1], 1e-3f)
            }
        }
    }

    @Test
    fun degenerateQuadRejected() {
        assertNull(QuadMath.unitSquareToQuad(floatArrayOf(0f, 0f, 10f, 0f, 20f, 0f, 30f, 0f)))
    }

    @Test
    fun scaleOnSquareIsCentred() {
        val out = FloatArray(8)
        assertTrue(QuadMath.slotQuad(square, 2f, 0f, 0f, out))
        assertEquals(listOf(50f, 50f, 250f, 50f, 250f, 250f, 50f, 250f), out.toList().map { Math.round(it).toFloat() })
        QuadMath.slotQuad(square, 1f, 0.5f, 0f, out) // décalé d'une demi-largeur
        assertEquals(150f, out[0], 1e-3f); assertEquals(250f, out[2], 1e-3f)
    }

    @Test
    fun perspectiveCentreIsDiagonalIntersectionNotCentroid() {
        val out = FloatArray(8)
        QuadMath.slotQuad(persp, 0.01f, 0f, 0f, out)
        val cx = (out[0] + out[4]) / 2; val cy = (out[1] + out[5]) / 2
        // Intersection des diagonales (0)-(2) et (1)-(3).
        val (x0, y0, x2, y2) = listOf(persp[0], persp[1], persp[4], persp[5])
        val (x1, y1, x3, y3) = listOf(persp[2], persp[3], persp[6], persp[7])
        val d = (x0 - x2) * (y1 - y3) - (y0 - y2) * (x1 - x3)
        val t = ((x0 - x1) * (y1 - y3) - (y0 - y1) * (x1 - x3)) / d
        val ix = x0 + t * (x2 - x0); val iy = y0 + t * (y2 - y0)
        assertEquals(ix, cx, 0.5f); assertEquals(iy, cy, 0.5f)
        val centroidX = (persp[0] + persp[2] + persp[4] + persp[6]) / 4
        assertTrue(kotlin.math.abs(centroidX - cx) > 1f)
    }

    @Test
    fun streaksScaleWithSlotSize() {
        val quad = FloatArray(8); val streak = FloatArray(8)
        // Rotation pure autour du centre (150,150) : coins se déplacent tangentiellement.
        val ms = floatArrayOf(10f, -10f, 10f, 10f, -10f, 10f, -10f, -10f)
        QuadMath.slotQuadAndStreaks(square, ms, 1f, 0f, 0f, quad, streak)
        assertEquals(10f, streak[0], 1e-3f)
        QuadMath.slotQuadAndStreaks(square, ms, 2f, 0f, 0f, quad, streak)
        assertEquals(20f, streak[0], 0.1f)
    }
}
