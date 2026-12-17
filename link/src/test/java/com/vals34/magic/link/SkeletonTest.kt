package com.vals34.magic.link

import org.junit.Assert.assertEquals
import org.junit.Test

class SkeletonTest {
    @Test
    fun modelIsPlainData() {
        val p = Prediction("1", listOf(SlotContent(0, ContentType.CARD, "QH")))
        assertEquals("QH", p.slots.single().value)
    }
}
