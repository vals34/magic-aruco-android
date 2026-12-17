package com.vals34.magic.sheet

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vals34.magic.fakes.sampleBits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** PdfDocument n'existe pas sous Robolectric : test sur l'émulateur. */
@RunWith(AndroidJUnit4::class)
class MarkerSheetPdfTest {
    @Test
    fun writesAnA4PdfWithFourMarkers() {
        val asked = mutableListOf<Int>()
        val out = ByteArrayOutputStream()
        MarkerSheetPdf { id -> asked += id; sampleBits(id) }.write(out)
        assertEquals(listOf(0, 1, 2, 3), asked.sorted())
        val text = String(out.toByteArray(), Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF"))
        assertTrue("page A4", text.contains("595") && text.contains("842"))
    }
}
