package com.vals34.magic.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTimingTest {
    @Test
    fun decimates60To30() {
        val d = FrameDecimator(60f, 30f)
        val kept = (0 until 60).map { (it * 1_000_000L / 60) }.count { d.shouldKeep(it) }
        assertEquals(30, kept)
    }

    @Test
    fun keepsAllWhenTargetNotLower() {
        val d = FrameDecimator(30f, 30f)
        assertTrue((0 until 30).all { d.shouldKeep(it * 33_333L) })
    }

    @Test
    fun decimationToleratesJitter() {
        val d = FrameDecimator(30f, 15f)
        val pts = listOf(0L, 34_000L, 66_000L, 101_000L, 133_000L, 166_000L)
        assertEquals(listOf(true, false, true, false, true, false), pts.map { d.shouldKeep(it) })
    }

    @Test
    fun ptsStrictlyIncreasing() {
        val m = MonotonicPts()
        assertEquals(0L, m.next(0L))
        assertEquals(1L, m.next(0L))
        assertEquals(2L, m.next(1L))
        assertEquals(1000L, m.next(1000L))
        assertEquals(1000L, m.lastUs)
    }

    @Test
    fun progressThrottle() {
        val t = ProgressThrottle(0.1f)
        assertEquals(0.0f, t.offer(0f))
        assertNull(t.offer(0.05f))
        assertEquals(0.12f, t.offer(0.12f))
        assertEquals(1f, t.offer(1f))
        assertEquals(0.5f, ProgressThrottle.fraction(500, 1000), 1e-6f)
        assertEquals(0.02f, ProgressThrottle.fraction(5, 0), 0f)
    }

    @Test
    fun fitOutputKeepsAspectAnyOrientation() {
        assertEquals(1280 to 720, FrameGeometry.fitOutput(1920, 1080, 1280, 720))
        assertEquals(720 to 1280, FrameGeometry.fitOutput(1080, 1920, 1280, 720)) // portrait, plan paysage
        assertEquals(640 to 480, FrameGeometry.fitOutput(640, 480, 1920, 1080)) // pas d'agrandissement
        assertEquals(1918 to 1078, FrameGeometry.fitOutput(1919, 1079, null, null)) // impair → pair
        val (w, h) = FrameGeometry.fitOutput(1001, 777, 640, 360)
        assertEquals(0, w % 2); assertEquals(0, h % 2)
    }

    @Test
    fun rotationNormalized() {
        assertEquals(90, FrameGeometry.normalizeRotation(90))
        assertEquals(270, FrameGeometry.normalizeRotation(-90))
        assertEquals(0, FrameGeometry.normalizeRotation(45))
        assertEquals(180, FrameGeometry.normalizeRotation(540))
    }

    @Test
    fun quadBoundsClipAndPad() {
        val q = floatArrayOf(10f, 10f, 50f, 12f, 48f, 40f, 12f, 38f)
        val r = FrameGeometry.quadBounds(q, 100, 100, 2)!!
        assertEquals(listOf(8, 8, 45, 35), r.toList())
        val clipped = FrameGeometry.quadBounds(floatArrayOf(-20f, -20f, 5f, -20f, 5f, 5f, -20f, 5f), 100, 100, 0)!!
        assertEquals(0, clipped[0]); assertEquals(6, clipped[2])
        assertNull(FrameGeometry.quadBounds(floatArrayOf(200f, 200f, 210f, 200f, 210f, 210f, 200f, 210f), 100, 100, 0))
    }

    @Test
    fun quadValidity() {
        assertTrue(FrameGeometry.isUsableQuad(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f)))
        assertFalse(FrameGeometry.isUsableQuad(floatArrayOf(0f, 0f, 10f, 10f, 10f, 0f, 0f, 10f))) // croisé
        assertFalse(FrameGeometry.isUsableQuad(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f))) // trop petit
        assertFalse(FrameGeometry.isUsableQuad(floatArrayOf(0f, 0f, 5f, 0f, 10f, 0f, 0f, 10f))) // dégénéré
    }

    @Test
    fun alignEvenCoversRoi() {
        val r = FrameGeometry.alignEven(intArrayOf(3, 5, 7, 4), 100, 100)
        assertEquals(listOf(2, 4, 8, 6), r.toList())
        val edge = FrameGeometry.alignEven(intArrayOf(95, 0, 5, 3), 100, 100)
        assertEquals(100, edge[0] + edge[2])
        r.forEach { assertEquals(0, it % 2) }
    }

    @Test
    fun cropSanitized() {
        assertEquals(listOf(0, 0, 1920, 1080), FrameGeometry.sanitizeCrop(0, 0, 1919, 1079, 1920, 1088).toList())
        assertEquals(listOf(0, 0, 1920, 1088), FrameGeometry.sanitizeCrop(-4, -1, 5000, 9000, 1920, 1088).toList())
        val bad = FrameGeometry.sanitizeCrop(100, 50, 10, 5, 640, 480) // right < left
        assertTrue(bad[2] >= 2 && bad[3] >= 2)
        assertEquals(listOf(0, 0, 2, 2), FrameGeometry.sanitizeCrop(0, 0, 0, 0, 1, 1).toList()) // buffer minuscule
    }
}
