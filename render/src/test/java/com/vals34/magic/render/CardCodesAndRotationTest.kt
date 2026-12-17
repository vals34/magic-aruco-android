package com.vals34.magic.render

import com.vals34.magic.vision.GrayFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CardCodesAndRotationTest {
    @Test
    fun cardCodes() {
        assertEquals("QH", CardCodes.normalize("qh"))
        assertEquals("TS", CardCodes.normalize("10S"))
        assertEquals("AD", CardCodes.normalize("1♦"))
        assertEquals("KC", CardCodes.normalize("R♣"))
        assertNull(CardCodes.normalize("ZZ"))
        assertEquals(52, CardCodes.ALL.size)
    }

    @Test
    fun everyCardHasAnAsset() {
        val dir = File("src/main/assets/cards")
        for (c in CardCodes.ALL) assertEquals(c, true, File(dir, "$c.webp").isFile)
    }

    @Test
    fun grayRotation() {
        // 3x2 :  1 2 3 / 4 5 6
        val src = GrayFrame(3, 2, byteArrayOf(1, 2, 3, 4, 5, 6))
        val r90 = GrayRotation.rotate(src, 90)
        assertEquals(2, r90.width)
        assertArrayEquals(byteArrayOf(4, 1, 5, 2, 6, 3), r90.data)
        assertArrayEquals(byteArrayOf(3, 6, 2, 5, 1, 4), GrayRotation.rotate(src, 270).data)
        assertArrayEquals(byteArrayOf(6, 5, 4, 3, 2, 1), GrayRotation.rotate(src, 180).data)
    }
}
