package com.vals34.magic.sheet

import com.vals34.magic.vision.MarkerSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetLayoutTest {
    @Test
    fun fourCellsFitOnA4WithoutOverlapAndRightSize() {
        val cells = SheetLayout.cells()
        assertEquals(listOf(0, 1, 2, 3), cells.map { it.id })
        for (c in cells) {
            assertTrue(c.left >= 0 && c.top >= 0)
            assertTrue(c.left + c.size <= SheetLayout.A4_W && c.top + c.size <= SheetLayout.A4_H)
            assertEquals(6f * 72f / 2.54f, c.markerSide, 0.01f)
            assertEquals(c.markerSide * MarkerSheet.QUIET_ZONE_RATIO, c.markerLeft - c.left, 0.01f)
        }
        for (a in cells) for (b in cells) if (a !== b) {
            val overlap = a.left < b.left + b.size && b.left < a.left + a.size && a.top < b.top + b.size && b.top < a.top + a.size
            assertTrue("chevauchement ${a.id}/${b.id}", !overlap)
        }
    }
}
