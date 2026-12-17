package com.vals34.magic.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityRulesTest {
    @Test
    fun grades() {
        assertEquals(Grade.GREEN, SlotQuality(0, 0.97f, 120, 80f).grade)
        assertEquals(Grade.ORANGE, SlotQuality(0, 0.75f, 300, 80f).grade)
        assertEquals(Grade.ORANGE, SlotQuality(0, 0.95f, 900, 60f).grade)
        assertEquals(Grade.RED, SlotQuality(0, 0.4f, 2000, 80f).grade)
        assertEquals(Grade.RED, SlotQuality(0, 0.99f, 0, 15f).grade)
        assertEquals(Grade.RED, SlotQuality.missing(2).grade)
    }

    @Test
    fun adviceExplainsTheCause() {
        assertNull(SlotQuality(0, 0.97f, 120, 80f).advice)
        assertTrue(SlotQuality.missing(2).advice!!.contains("jamais vu"))
        assertTrue(SlotQuality(1, 0.99f, 0, 15f).advice!!.contains("trop petit"))
        assertTrue(SlotQuality(1, 0.4f, 0, 80f).advice!!.contains("40 %"))
        assertTrue(SlotQuality(1, 0.95f, 900, 80f).advice!!.contains("900 ms"))
    }
}
