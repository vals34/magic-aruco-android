package com.vals34.magic.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OneEuroFilterTest {

    @Test
    fun firstSampleIsReturnedUnchanged() {
        val filter = OneEuroFilter()
        assertEquals(10.0, filter.filter(10.0, 0.0), 0.0)
        assertTrue(filter.isInitialized)
    }

    @Test
    fun dampsIsolatedSpikeMoreThanARamp() {
        val filter = OneEuroFilter(minCutoff = 1.0, beta = 0.007)
        filter.filter(0.0, 0.0)
        var t = 0.0
        repeat(20) {
            t += 0.016
            filter.filter(0.0, t)
        }
        t += 0.016
        val afterSpike = filter.filter(20.0, t)
        assertTrue("spike should be smoothed, got $afterSpike", afterSpike < 8.0)

        val ramp = OneEuroFilter(minCutoff = 1.0, beta = 0.3)
        ramp.filter(0.0, 0.0)
        var last = 0.0
        for (i in 1..30) {
            last = ramp.filter(i.toDouble(), i * 0.016)
        }
        assertTrue("ramp should be followed closely, last=$last", abs(last - 30.0) < 5.0)
    }

    @Test
    fun resetClearsState() {
        val filter = OneEuroFilter()
        filter.filter(5.0, 1.0)
        filter.reset()
        assertEquals(42.0, filter.filter(42.0, 2.0), 0.0)
    }

    @Test
    fun cornerSmootherSmoothsAndHoldsBriefly() {
        val smoother = CornerSmoother(holdSeconds = 0.25)
        val first = listOf(10f, 10f, 20f, 10f, 20f, 20f, 10f, 20f)
        val observed = smoother.observe(first, 1.0)
        assertEquals(8, observed.size)
        assertEquals(10f, observed[0], 0.01f)

        val held = smoother.holdOrInterpolate(1.10)
        assertEquals(8, held!!.size)

        assertNull(smoother.holdOrInterpolate(1.40))
    }

    @Test
    fun holdWithoutObservationReturnsNull() {
        val smoother = CornerSmoother()
        assertNull(smoother.holdOrInterpolate(0.5))
    }

    @Test
    fun dropoutFadesOutOverSecondHalfOfHold() {
        val smoother = CornerSmoother(holdSeconds = 0.2)
        smoother.observe(List(8) { 5f }, 1.0)
        assertEquals(1f, smoother.opacityAt(1.0), 0f)
        assertEquals(1f, smoother.opacityAt(1.1), 1e-4f)
        assertEquals(0.5f, smoother.opacityAt(1.15), 1e-3f)
        assertEquals(0f, smoother.opacityAt(1.25), 0f)
    }

    @Test
    fun velocityTracksMotionAndExtrapolationIsBounded() {
        val smoother = CornerSmoother(minCutoff = 50.0, beta = 0.0)
        // Translation de 10 px par frame à 30 i/s ≈ 300 px/s.
        for (f in 0..60) {
            val x = 10f * f
            smoother.observe(listOf(x, 0f, x + 10, 0f, x + 10, 10f, x, 10f), f / 30.0)
        }
        val (vx, vy) = smoother.velocity()
        assertEquals(300f, vx, 30f)
        assertEquals(0f, vy, 1f)
        val held = smoother.holdOrInterpolate(2.0 + 0.1)!!
        val maxJump = CornerSmoother.MAX_EXTRAPOLATION_PX_PER_SEC * 0.1 + 1
        assert(held[0] - 600f <= maxJump)
    }
}
