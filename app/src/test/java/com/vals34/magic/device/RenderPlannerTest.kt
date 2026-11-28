package com.vals34.magic.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderPlannerTest {

    private val midRange = DeviceHints(
        memoryClassMb = 384,
        isLowRamDevice = false,
        cpuCores = 8,
        sdkInt = 30,
    )

    private val lowRam = DeviceHints(
        memoryClassMb = 128,
        isLowRamDevice = true,
        cpuCores = 4,
        sdkInt = 26,
    )

    private val hw1080 = EncoderSnapshot(
        name = "c2.qti.avc.encoder",
        hardware = true,
        baselineSupported = true,
        maxWidth = 1920,
        maxHeight = 1080,
        maxFpsAtMaxSize = 30,
    )

    private val hw720Only = EncoderSnapshot(
        name = "OMX.vendor.avc.encoder",
        hardware = true,
        baselineSupported = true,
        maxWidth = 1280,
        maxHeight = 720,
        maxFpsAtMaxSize = 30,
    )

    private val sw4k = EncoderSnapshot(
        name = "c2.android.avc.encoder",
        hardware = false,
        baselineSupported = true,
        maxWidth = 3840,
        maxHeight = 2160,
        maxFpsAtMaxSize = 30,
    )

    @Test
    fun midRangePicks1080pHardwareWhenSourceIs1080p() {
        val plan = RenderPlanner.plan(1920, 1080, 30, midRange, listOf(hw1080, sw4k))
        assertEquals(1920, plan.outputWidth)
        assertEquals(1080, plan.outputHeight)
        assertEquals(30, plan.frameRate)
        assertFalse(plan.useSoftwareEncoder)
        assertEquals("c2.qti.avc.encoder", plan.encoderName)
        assertEquals(4, plan.workerThreads)
        assertEquals(960, plan.detectMaxWidth)
    }

    @Test
    fun downscales4kSourceTo1080pLadder() {
        val plan = RenderPlanner.plan(3840, 2160, 30, midRange, listOf(hw1080))
        assertEquals(1920, plan.outputWidth)
        assertEquals(1080, plan.outputHeight)
        assertFalse(plan.useSoftwareEncoder)
    }

    @Test
    fun prefersHardwareAt720pOverSoftwareAt1080p() {
        val plan = RenderPlanner.plan(1920, 1080, 30, midRange, listOf(hw720Only, sw4k))
        assertEquals(1280, plan.outputWidth)
        assertEquals(720, plan.outputHeight)
        assertFalse(plan.useSoftwareEncoder)
        assertEquals("OMX.vendor.avc.encoder", plan.encoderName)
    }

    @Test
    fun softwareFallbackWhenNoHardwareEncoder() {
        val plan = RenderPlanner.plan(1920, 1080, 30, midRange, listOf(sw4k))
        assertTrue(plan.useSoftwareEncoder)
        assertEquals("c2.android.avc.encoder", plan.encoderName)
        assertEquals(1920, plan.outputWidth)
    }

    @Test
    fun lowRamCapsAt480pAnd24fpsAndSingleThread() {
        val plan = RenderPlanner.plan(1920, 1080, 30, lowRam, listOf(hw1080, sw4k))
        assertEquals(480, plan.outputHeight)
        assertEquals(0, plan.outputWidth % 2)
        assertTrue(plan.outputWidth in 848..854)
        assertEquals(24, plan.frameRate)
        assertEquals(1, plan.workerThreads)
        assertEquals(480, plan.detectMaxWidth)
        assertFalse(plan.useSoftwareEncoder)
    }

    @Test
    fun modestMemoryCapsAt720p() {
        val modest = midRange.copy(memoryClassMb = 192)
        val plan = RenderPlanner.plan(1920, 1080, 30, modest, listOf(hw1080))
        assertEquals(1280, plan.outputWidth)
        assertEquals(720, plan.outputHeight)
    }

    @Test
    fun keepsSourceWhenAlreadySmallerThanLadderStep() {
        val plan = RenderPlanner.plan(800, 480, 25, midRange, listOf(hw1080))
        assertEquals(800, plan.outputWidth)
        assertEquals(480, plan.outputHeight)
        assertEquals(25, plan.frameRate)
    }

    @Test
    fun oddSizesAreEvenForCodecCompatibility() {
        val (w, h) = RenderPlanner.fitInside(1001, 667, 1920, 1080)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
        assertEquals(1000, w)
        assertEquals(666, h)
    }

    @Test
    fun noEncoderStillYieldsASafePlan() {
        val plan = RenderPlanner.plan(1920, 1080, 30, midRange, emptyList())
        assertEquals(1920, plan.outputWidth)
        assertEquals(1080, plan.outputHeight)
        assertTrue(plan.useSoftwareEncoder)
        assertEquals(null, plan.encoderName)
    }

    @Test
    fun encoderWithoutBaselineIsIgnored() {
        val noBase = hw1080.copy(name = "odd", baselineSupported = false)
        val plan = RenderPlanner.plan(1920, 1080, 30, midRange, listOf(noBase, sw4k))
        assertTrue(plan.useSoftwareEncoder)
        assertEquals("c2.android.avc.encoder", plan.encoderName)
    }

    @Test
    fun softwareNameHeuristic() {
        assertTrue(RenderPlanner.isSoftwareEncoderName("c2.android.avc.encoder"))
        assertTrue(RenderPlanner.isSoftwareEncoderName("OMX.google.h264.encoder"))
        assertFalse(RenderPlanner.isSoftwareEncoderName("c2.qti.avc.encoder"))
        assertFalse(RenderPlanner.isSoftwareEncoderName("OMX.Exynos.AVC.Encoder"))
    }

    @Test
    fun threadCountScalesWithCores() {
        assertEquals(1, RenderPlanner.threadCount(midRange.copy(cpuCores = 2)))
        assertEquals(3, RenderPlanner.threadCount(midRange.copy(cpuCores = 4)))
        assertEquals(4, RenderPlanner.threadCount(midRange.copy(cpuCores = 16)))
    }
}
