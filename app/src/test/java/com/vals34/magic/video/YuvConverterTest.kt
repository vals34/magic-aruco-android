package com.vals34.magic.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class YuvConverterTest {
    private val w = 6
    private val h = 4

    /** Frame I420 de référence : Y=10+i, U=100+i, V=200+i (valeurs distinctes). */
    private fun reference(): ByteArray {
        val out = ByteArray(YuvConverter.i420Size(w, h))
        val ySize = w * h
        val c = ySize / 4
        for (i in 0 until ySize) out[i] = (10 + i).toByte()
        for (i in 0 until c) out[ySize + i] = (100 + i).toByte()
        for (i in 0 until c) out[ySize + c + i] = (200 + i).toByte()
        return out
    }

    private fun yPlane(ref: ByteArray, rowStride: Int): YuvConverter.Plane {
        val buf = ByteBuffer.allocate(rowStride * h)
        for (r in 0 until h) for (x in 0 until w) buf.put(r * rowStride + x, ref[r * w + x])
        return YuvConverter.Plane(buf, rowStride, 1)
    }

    @Test
    fun i420WithRowPadding() {
        val ref = reference()
        val cw = w / 2; val ch = h / 2; val ySize = w * h
        val stride = 8; val cStride = 5
        val u = ByteBuffer.allocate(cStride * ch)
        val v = ByteBuffer.allocate(cStride * ch)
        for (r in 0 until ch) for (x in 0 until cw) {
            u.put(r * cStride + x, ref[ySize + r * cw + x])
            v.put(r * cStride + x, ref[ySize + cw * ch + r * cw + x])
        }
        val out = ByteArray(ref.size)
        YuvConverter.planesToI420(
            yPlane(ref, stride), YuvConverter.Plane(u, cStride, 1), YuvConverter.Plane(v, cStride, 1), w, h, out,
        )
        assertArrayEquals(ref, out)
    }

    private fun semiPlanar(ref: ByteArray, stride: Int, uFirst: Boolean): Pair<YuvConverter.Plane, YuvConverter.Plane> {
        val cw = w / 2; val ch = h / 2; val ySize = w * h
        val uv = ByteBuffer.allocate(stride * ch)
        for (r in 0 until ch) for (x in 0 until cw) {
            val uVal = ref[ySize + r * cw + x]
            val vVal = ref[ySize + cw * ch + r * cw + x]
            uv.put(r * stride + 2 * x, if (uFirst) uVal else vVal)
            uv.put(r * stride + 2 * x + 1, if (uFirst) vVal else uVal)
        }
        fun at(off: Int): ByteBuffer { val d = uv.duplicate(); d.position(off); return d.slice() }
        val u = YuvConverter.Plane(at(if (uFirst) 0 else 1), stride, 2)
        val v = YuvConverter.Plane(at(if (uFirst) 1 else 0), stride, 2)
        return u to v
    }

    @Test
    fun nv12AndNv21ViaPixelStride() {
        val ref = reference()
        for (uFirst in listOf(true, false)) {
            val (u, v) = semiPlanar(ref, stride = 8, uFirst = uFirst)
            val out = ByteArray(ref.size)
            YuvConverter.planesToI420(yPlane(ref, 8), u, v, w, h, out)
            assertArrayEquals("uFirst=$uFirst", ref, out)
        }
    }

    @Test
    fun cropOffsetsAreHonoured() {
        // Frame 8x6 dont on extrait la zone 6x4 à partir de (2,2).
        val fw = 8; val fh = 6
        val yBuf = ByteBuffer.allocate(fw * fh)
        for (i in 0 until fw * fh) yBuf.put(i, i.toByte())
        val cBuf = ByteBuffer.allocate((fw / 2) * (fh / 2))
        for (i in 0 until cBuf.capacity()) cBuf.put(i, (50 + i).toByte())
        val out = ByteArray(YuvConverter.i420Size(w, h))
        val c = YuvConverter.Plane(cBuf, fw / 2, 1)
        YuvConverter.planesToI420(YuvConverter.Plane(yBuf, fw, 1), c, c, w, h, out, cropX = 2, cropY = 2)
        assertEquals((2 * fw + 2).toByte(), out[0])
        assertEquals((5 * fw + 7).toByte(), out[w * h - 1])
        assertEquals((50 + 1 * 4 + 1).toByte(), out[w * h]) // chroma décalée de (1,1)
    }

    @Test
    fun legacyBufferRoundTripPlanarAndSemiPlanar() {
        val ref = reference()
        for (semi in listOf(true, false)) {
            val stride = 8; val slice = 6
            val buf = ByteBuffer.allocate(stride * slice * 3 / 2 + 16)
            val written = YuvConverter.i420ToBuffer(ref, w, h, buf, stride, slice, semi)
            assert(written <= buf.capacity())
            val out = ByteArray(ref.size)
            buf.position(0)
            YuvConverter.bufferToI420(buf, stride, slice, w, h, semi, out)
            assertArrayEquals("semi=$semi", ref, out)
        }
    }

    @Test
    fun writeToInterleavedPlanesDoesNotClobber() {
        val ref = reference()
        val stride = 8
        val ySize = w * h; val cw = w / 2; val ch = h / 2
        val yBuf = ByteBuffer.allocate(stride * h)
        val uv = ByteBuffer.allocate(stride * ch)
        fun at(off: Int): ByteBuffer { val d = uv.duplicate(); d.position(off); return d.slice() }
        val u = YuvConverter.Plane(at(0), stride, 2)
        val v = YuvConverter.Plane(at(1), stride, 2)
        YuvConverter.i420ToPlanes(ref, w, h, YuvConverter.Plane(yBuf, stride, 1), u, v)
        for (r in 0 until ch) for (x in 0 until cw) {
            assertEquals(ref[ySize + r * cw + x], uv.get(r * stride + 2 * x))
            assertEquals(ref[ySize + cw * ch + r * cw + x], uv.get(r * stride + 2 * x + 1))
        }
        val back = ByteArray(ref.size)
        YuvConverter.planesToI420(YuvConverter.Plane(yBuf, stride, 1), u, v, w, h, back)
        assertArrayEquals(ref, back)
    }

    @Test
    fun evenFloorHandlesOddSizes() {
        assertEquals(1918, YuvConverter.evenFloor(1919))
        assertEquals(1080, YuvConverter.evenFloor(1080))
        assertEquals(2, YuvConverter.evenFloor(1))
    }
}
