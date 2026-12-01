package com.vals34.magic.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlphaBlendTest {
    private fun px(r: Int, g: Int, b: Int, a: Int) = byteArrayOf(r.toByte(), g.toByte(), b.toByte(), a.toByte())
    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF

    @Test
    fun div255IsExactlyRounded() {
        for (v in 0..255 * 255) assertEquals(Math.round(v / 255.0).toInt(), AlphaBlend.div255(v))
    }

    @Test
    fun opaqueReplacesTransparentKeeps() {
        val dst = px(10, 20, 30, 255) + px(10, 20, 30, 255)
        val src = px(200, 100, 50, 255) + px(0, 0, 0, 0)
        AlphaBlend.blendPremultiplied(dst, src, 2)
        assertEquals(listOf(200, 100, 50, 255), (0..3).map { dst.u(it) })
        assertEquals(listOf(10, 20, 30, 255), (4..7).map { dst.u(it) })
    }

    @Test
    fun halfAlphaPremultipliedBlend() {
        // Blanc à 50 % prémultiplié = (128,128,128,128) sur noir → ~128 ; sur blanc → 255.
        val onBlack = px(0, 0, 0, 255)
        AlphaBlend.blendPremultiplied(onBlack, px(128, 128, 128, 128), 1)
        assertEquals(128, onBlack.u(0))
        val onWhite = px(255, 255, 255, 255)
        AlphaBlend.blendPremultiplied(onWhite, px(128, 128, 128, 128), 1)
        assertEquals(255, onWhite.u(0))
    }

    @Test
    fun opacityScalesContribution() {
        val dst = px(0, 0, 0, 255)
        AlphaBlend.blendPremultiplied(dst, px(255, 255, 255, 255), 1, opacity = 0.5f)
        assertEquals(128, dst.u(0))
        val untouched = px(7, 7, 7, 255)
        AlphaBlend.blendPremultiplied(untouched, px(255, 255, 255, 255), 1, opacity = 0f)
        assertEquals(7, untouched.u(0))
    }

    @Test
    fun premultiplyAndFeather() {
        val w = 20; val h = 20
        val pixels = IntArray(w * h) { 0xFFFF0000.toInt() } // rouge opaque
        val out = ByteArray(w * h * 4)
        AlphaBlend.premultiplyArgb(pixels, w, h, featherPx = 4f, out)
        val center = ((10 * w) + 10) * 4
        assertEquals(255, out.u(center + 3))
        assertEquals(255, out.u(center))
        val edge = 0
        assertTrue("bord adouci", out.u(edge + 3) < 20)
        // Prémultiplié : couleur ≤ alpha partout.
        for (i in 0 until w * h) assertTrue(out.u(i * 4) <= out.u(i * 4 + 3))
    }

    @Test
    fun featherIsMonotonicTowardCenter() {
        var prev = -1f
        for (x in 0..10) {
            val f = AlphaBlend.featherFactor(x, 10, 21, 21, 6f)
            assertTrue(f >= prev)
            prev = f
        }
        assertEquals(1f, AlphaBlend.featherFactor(10, 10, 21, 21, 6f), 0f)
        assertEquals(1f, AlphaBlend.featherFactor(0, 0, 21, 21, 0f), 0f)
    }
}
