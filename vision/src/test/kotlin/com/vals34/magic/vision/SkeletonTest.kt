package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Test

class SkeletonTest {
    @Test
    fun placementDefaultsCoverQuietZone() {
        assertEquals(MarkerSheet.QUIET_ZONE_RATIO, SlotPlacement(markerId = 0).coverMargin)
    }
}
