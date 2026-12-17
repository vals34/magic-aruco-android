package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class MarkerSheetTest {
    companion object {
        @BeforeClass @JvmStatic fun load() = Footage.loadOpenCv()
    }

    @Test
    fun bitsHaveBlackBorderAndAreDistinct() {
        val all = MarkerSheet.DEFAULT_IDS.map { MarkerSheet.markerBits(it) }
        for (b in all) {
            assertEquals(8, b.size)
            for (i in 0 until 8) {
                assertTrue(b[0][i] && b[7][i] && b[i][0] && b[i][7])
            }
        }
        assertEquals(4, all.map { g -> g.joinToString("") { r -> r.joinToString("") { if (it) "1" else "0" } } }.toSet().size)
    }

    /** La feuille imprimée (bits + marge blanche) est relue par le détecteur avec le bon identifiant. */
    @Test
    fun printedMarkerIsDetectedWithItsId() {
        for (id in MarkerSheet.DEFAULT_IDS) {
            val bits = MarkerSheet.markerBits(id)
            val cell = 20
            val quiet = (8 * cell * MarkerSheet.QUIET_ZONE_RATIO).toInt()
            val side = 8 * cell + 2 * quiet
            val data = ByteArray(side * side) { 0xFF.toByte() }
            for (y in 0 until 8 * cell) for (x in 0 until 8 * cell) {
                if (bits[y / cell][x / cell]) data[(y + quiet) * side + x + quiet] = 0
            }
            val dets = OpenCvArucoDetector().detect(GrayFrame(side, side, data))
            assertEquals(listOf(id), dets.map { it.id })
            assertEquals(quiet.toFloat(), dets[0].corners.tl.x, 1.5f)
        }
    }

    @Test
    fun a4LayoutFitsWithQuietZones() {
        val cells = MarkerSheet.layoutA4()
        assertEquals(4, cells.size)
        for (c in cells) {
            val q = c.markerSideMm * MarkerSheet.QUIET_ZONE_RATIO
            assertTrue(c.markerLeftMm - q >= 0f && c.markerLeftMm + c.markerSideMm + q <= 210f)
            assertTrue(c.markerTopMm - q >= 0f && c.markerTopMm + c.markerSideMm + q <= 297f)
        }
    }
}
