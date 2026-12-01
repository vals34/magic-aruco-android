package com.vals34.magic.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class MotionBlurTest {
    @Test
    fun streakFollowsShutterAndFps() {
        // 600 px/s, 30 i/s, obturateur 180° → 10 px.
        val (dx, dy) = MotionBlur.streak(600f, 0f, 30f)
        assertEquals(10f, dx, 1e-4f)
        assertEquals(0f, dy, 0f)
    }

    @Test
    fun streakIsClamped() {
        val (dx, dy) = MotionBlur.streak(1e6f, 1e6f, 30f)
        assertEquals(MotionBlur.MAX_LENGTH_PX, hypot(dx, dy), 1e-3f)
    }

    @Test
    fun tinyMotionHasNoKernel() {
        assertNull(MotionBlur.kernel(0.3f, 0.2f))
    }

    @Test
    fun kernelIsNormalizedOddAndOriented() {
        val k = MotionBlur.kernel(8f, 0f)!!
        assertEquals(1, k.size % 2)
        assertEquals(1f, k.values.sum(), 1e-4f)
        val c = k.size / 2
        // Horizontal : toute l'énergie sur la ligne centrale.
        val row = (0 until k.size).sumOf { k.values[c * k.size + it].toDouble() }
        assertEquals(1.0, row, 1e-4)
        // Symétrique gauche/droite.
        for (x in 0 until k.size) {
            assertEquals(k.values[c * k.size + x], k.values[c * k.size + (k.size - 1 - x)], 1e-5f)
        }
    }

    @Test
    fun diagonalKernelSpreadsOnDiagonal() {
        val k = MotionBlur.kernel(6f, 6f)!!
        val n = k.size
        val diag = (0 until n).sumOf { k.values[it * n + it].toDouble() }
        val anti = (0 until n).sumOf { k.values[it * n + (n - 1 - it)].toDouble() }
        assertTrue(diag > 0.5)
        assertTrue(anti < diag)
    }
}
