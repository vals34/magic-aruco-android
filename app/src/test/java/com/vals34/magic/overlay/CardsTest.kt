package com.vals34.magic.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardsTest {
    @Test
    fun codes() {
        assertEquals(52, Cards.ALL.size)
        assertEquals("Dame de cœur", Cards.frenchName("QH"))
        assertEquals("10 de pique", Cards.frenchName("10s"))
        assertEquals("10S", Cards.normalize("TS"))
        assertEquals("A♣", Cards.short("AC"))
        assertTrue(Cards.isRed("KD"))
        assertFalse(Cards.isValid("1H"))
    }

    @Test
    fun everyCardHasACc0FaceInAssets() {
        val dir = java.io.File("src/main/assets/cards")
        for (c in Cards.ALL) assertTrue("face manquante $c", java.io.File(dir, "$c.webp").isFile)
    }
}
