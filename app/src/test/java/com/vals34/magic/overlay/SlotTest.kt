package com.vals34.magic.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotTest {

    @Test
    fun acceptsValidIndexAndContent() {
        val slot = Slot(0, 0, SlotType.TEXT, "As de pique")
        assertTrue(slot.isFilled)
        assertNull(Slot.validate(0, 0, "As de pique"))
    }

    @Test
    fun blankContentIsNotFilled() {
        val slot = Slot(1, 1, SlotType.CARD, null)
        assertFalse(slot.isFilled)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsIndexTooHigh() {
        Slot(Slot.MAX_SLOTS, 4, SlotType.TEXT, "x")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeIndex() {
        Slot(-1, 0, SlotType.TEXT, "x")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeMarkerId() {
        Slot(0, -1, SlotType.TEXT, "x")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsContentTooLong() {
        Slot(0, 0, SlotType.TEXT, "a".repeat(Slot.MAX_CONTENT_LENGTH + 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsControlCharacters() {
        Slot(0, 0, SlotType.TEXT, "hello\u0000world")
    }

    @Test
    fun ofReturnsNullWhenInvalid() {
        assertNull(Slot.of(9, 0, SlotType.TEXT, "ok"))
        assertNotNull(Slot.of(2, 2, SlotType.CARD, "Roi"))
    }

    @Test
    fun readyForRenderRequiresFilledDistinctSlots() {
        val empty = List(Slot.MAX_SLOTS) { i -> Slot(i, i, SlotType.TEXT, null) }
        assertNull(Slot.readyForRender(empty))

        val one = empty.toMutableList()
        one[0] = Slot(0, 0, SlotType.TEXT, "Ada")
        val ready = Slot.readyForRender(one)
        assertNotNull(ready)
        assertEquals(1, ready!!.size)

        val dup = listOf(
            Slot(0, 0, SlotType.TEXT, "A"),
            Slot(0, 1, SlotType.TEXT, "B"),
        )
        assertNull(Slot.readyForRender(dup))
    }

    @Test
    fun readyForRenderRejectsDuplicateMarkerIds() {
        val slots = listOf(
            Slot(0, 7, SlotType.TEXT, "A"),
            Slot(1, 7, SlotType.TEXT, "B"),
        )
        assertNull(Slot.readyForRender(slots))
    }

    @Test
    fun placementValidated() {
        org.junit.Assert.assertNull(Slot.validatePlacement(1.5f, -0.5f, 2f))
        org.junit.Assert.assertNotNull(Slot.validatePlacement(0.1f, 0f, 0f))
        org.junit.Assert.assertNotNull(Slot.validatePlacement(1f, 9f, 0f))
        org.junit.Assert.assertNotNull(Slot.validatePlacement(Float.NaN, 0f, 0f))
    }

    @Test(expected = IllegalArgumentException::class)
    fun slotRejectsHugeScale() {
        Slot(0, 0, SlotType.TEXT, "x", scale = 10f)
    }
}
