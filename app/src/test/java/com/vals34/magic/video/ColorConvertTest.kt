package com.vals34.magic.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorConvertTest {
    private fun rgb(c: Int) = Triple((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)

    @Test
    fun limitedRangeBlackAndWhite() {
        for (m in ColorConvert.Matrix.values()) {
            val cc = ColorConvert(m, fullRange = false)
            assertEquals(Triple(0, 0, 0), rgb(cc.yuvToRgb(16, 128, 128)))
            assertEquals(Triple(255, 255, 255), rgb(cc.yuvToRgb(235, 128, 128)))
            assertEquals(235, cc.rgbToY(255, 255, 255))
            assertEquals(16, cc.rgbToY(0, 0, 0))
            assertEquals(128, cc.rgbToU(255, 255, 255))
            assertEquals(128, cc.rgbToV(0, 0, 0))
        }
    }

    @Test
    fun fullRangeWhiteIs255() {
        val cc = ColorConvert(ColorConvert.Matrix.BT709, fullRange = true)
        assertEquals(255, cc.rgbToY(255, 255, 255))
        assertEquals(Triple(255, 255, 255), rgb(cc.yuvToRgb(255, 128, 128)))
    }

    @Test
    fun knownPrimaries() {
        // Rouge pur, valeurs de référence : BT.601 limité (81,90,240), BT.709 limité (63,102,240).
        val c601 = ColorConvert(ColorConvert.Matrix.BT601)
        assertEquals(81, c601.rgbToY(255, 0, 0)); assertEquals(90, c601.rgbToU(255, 0, 0)); assertEquals(240, c601.rgbToV(255, 0, 0))
        val c709 = ColorConvert(ColorConvert.Matrix.BT709)
        assertEquals(63, c709.rgbToY(255, 0, 0)); assertEquals(102, c709.rgbToU(255, 0, 0)); assertEquals(240, c709.rgbToV(255, 0, 0))
    }

    @Test
    fun roundTripErrorIsSmall() {
        for (m in ColorConvert.Matrix.values()) for (full in listOf(false, true)) {
            val cc = ColorConvert(m, full)
            var worst = 0
            for (r in 0..255 step 15) for (g in 0..255 step 15) for (b in 0..255 step 15) {
                val (r2, g2, b2) = rgb(cc.yuvToRgb(cc.rgbToY(r, g, b), cc.rgbToU(r, g, b), cc.rgbToV(r, g, b)))
                worst = maxOf(worst, abs(r - r2), abs(g - g2), abs(b - b2))
            }
            assertTrue("$m full=$full worst=$worst", worst <= 3)
        }
    }

    @Test
    fun fromFormatPicksMatrixAndRange() {
        assertEquals(ColorConvert.Matrix.BT709, ColorConvert.fromFormat(1, 2, 480).matrix)
        assertEquals(ColorConvert.Matrix.BT601, ColorConvert.fromFormat(4, null, 1080).matrix)
        assertEquals(ColorConvert.Matrix.BT709, ColorConvert.fromFormat(null, null, 1080).matrix)
        assertEquals(ColorConvert.Matrix.BT601, ColorConvert.fromFormat(null, null, 480).matrix)
        assertTrue(ColorConvert.fromFormat(1, 1, 1080).fullRange)
    }

    @Test
    fun roiWriteBackOnlyTouchesCoveredPixels() {
        val w = 8; val h = 6
        val frame = ByteArray(YuvConverter.i420Size(w, h)) { (it * 7 % 200 + 20).toByte() }
        val original = frame.copyOf()
        val cc = ColorConvert(ColorConvert.Matrix.BT709)
        val rx = 2; val ry = 2; val rw = 4; val rh = 2
        val rgba = ByteArray(rw * rh * 4)
        cc.i420RoiToRgba(frame, w, h, rx, ry, rw, rh, rgba)
        // Aucune couverture → frame strictement identique.
        cc.rgbaToI420Roi(rgba, ByteArray(rgba.size), frame, w, h, rx, ry, rw, rh)
        assertArrayEquals(original, frame)
        // Un seul pixel couvert, peint en blanc : son Y et le U/V de son bloc changent, rien d'autre.
        val cov = ByteArray(rgba.size)
        cov[3] = 0xFF.toByte()
        for (c in 0..2) rgba[c] = 0xFF.toByte()
        cc.rgbaToI420Roi(rgba, cov, frame, w, h, rx, ry, rw, rh)
        val changed = frame.indices.filter { frame[it] != original[it] }
        val ySize = w * h
        val uIdx = ySize + (ry / 2) * (w / 2) + rx / 2
        val vIdx = ySize + ySize / 4 + (ry / 2) * (w / 2) + rx / 2
        assertTrue(changed.all { it == ry * w + rx || it == uIdx || it == vIdx })
        assertEquals(235, frame[ry * w + rx].toInt() and 0xFF)
    }
}
