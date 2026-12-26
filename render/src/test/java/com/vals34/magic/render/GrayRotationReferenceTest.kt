package com.vals34.magic.render

import com.vals34.magic.vision.GrayFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

/**
 * Point 7 : la rotation par blocs doit être identique au pixel près à l'ancienne implémentation
 * (initialisateur par pixel), pour 0/90/180/270 et des tailles impaires, avec ou sans marge
 * de ligne (rowStride).
 */
class GrayRotationReferenceTest {
    /** Ancienne implémentation, conservée comme oracle de test. */
    private fun reference(src: GrayFrame, degrees: Int): GrayFrame {
        val w = src.width
        val h = src.height
        return when (((degrees % 360) + 360) % 360) {
            0 -> src
            180 -> GrayFrame(w, h, ByteArray(w * h) { i -> src.data[(h - 1 - i / w) * src.rowStride + (w - 1 - i % w)] })
            90 -> GrayFrame(h, w, ByteArray(w * h) { i -> val x = i % h; val y = i / h; src.data[(h - 1 - x) * src.rowStride + y] })
            270 -> GrayFrame(h, w, ByteArray(w * h) { i -> val x = i % h; val y = i / h; src.data[x * src.rowStride + (w - 1 - y)] })
            else -> throw IllegalArgumentException("rotation $degrees")
        }
    }

    @Test
    fun blockRotationEqualsReferenceForAllDegreesAndSizes() {
        val sizes = listOf(1 to 1, 3 to 5, 5 to 3, 7 to 4, 16 to 9, 17 to 31)
        val rnd = Random(1234)
        for ((w, h) in sizes) {
            for (padding in listOf(0, 3)) {
                val stride = w + padding
                val data = ByteArray(stride * h) { rnd.nextInt(256).toByte() }
                val src = GrayFrame(w, h, data, stride)
                for (deg in listOf(0, 90, 180, 270, 360, -90, 450)) {
                    val expected = reference(src, deg)
                    val actual = GrayRotation.rotate(src, deg)
                    assertEquals("largeur $w x $h deg $deg", expected.width, actual.width)
                    assertEquals("hauteur $w x $h deg $deg", expected.height, actual.height)
                    assertArrayEquals("pixels $w x $h stride $stride deg $deg", expected.data, actual.data)
                    if (deg % 360 == 0) assertSame("0° ne copie pas", src, actual)
                }
            }
        }
    }

    @Test
    fun allFourRotationsMatchReferenceOnFullHdFrame() {
        val w = 1920
        val h = 1080
        val rnd = Random(42)
        val src = GrayFrame(w, h, ByteArray(w * h) { rnd.nextInt(256).toByte() })
        for (deg in listOf(90, 180, 270)) {
            val a = GrayRotation.rotate(src, deg)
            val e = reference(src, deg)
            assertEquals(e.width, a.width)
            assertEquals(e.height, a.height)
            assertArrayEquals("1920x1080 deg $deg", e.data, a.data)
        }
    }
}
