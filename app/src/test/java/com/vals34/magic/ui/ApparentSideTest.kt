package com.vals34.magic.ui

import com.vals34.magic.ui.receiver.apparentSide1080
import com.vals34.magic.vision.Pt
import com.vals34.magic.vision.Quad
import org.junit.Assert.assertEquals
import org.junit.Test

class ApparentSideTest {
    @Test
    fun scalesAnalysisPixelsTo1080p() {
        val q = Quad(Pt(0f, 0f), Pt(20f, 0f), Pt(20f, 20f), Pt(0f, 20f))
        assertEquals(45f, apparentSide1080(q, 640, 480), 0.01f)
        assertEquals(20f, apparentSide1080(q, 1920, 1080), 0.01f)
    }
}
