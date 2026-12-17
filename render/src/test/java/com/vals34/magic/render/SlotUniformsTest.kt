package com.vals34.magic.render

import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.Homography
import com.vals34.magic.vision.MarkerSample
import com.vals34.magic.vision.Pt
import com.vals34.magic.vision.Quad
import com.vals34.magic.vision.SampleSource
import com.vals34.magic.vision.SlotGeometry
import com.vals34.magic.vision.SlotPlacement
import com.vals34.magic.vision.TrackCodec
import com.vals34.magic.vision.TrackData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class SlotUniformsTest {
    // Quad en perspective quelconque (valeurs choisies à la main).
    private val marker = Quad(Pt(371.2f, 141.5f), Pt(459.8f, 147.1f), Pt(452.6f, 233.9f), Pt(364.0f, 227.3f))

    private fun trackOf(w: Int, h: Int, rot: Int, q: Quad) =
        TrackData(w, h, rot, listOf(FrameTrack(0, listOf(MarkerSample(0, q, SampleSource.DETECTED)))))

    /** Le shader doit tomber exactement sur les mêmes u,v que le compositeur CPU de référence. */
    private fun assertMatchesCpu(track: TrackData, texW: Int, texH: Int, pixelToTex: (Pt) -> Pt) {
        val p = SlotPlacement(0)
        val slot = SlotUniforms.compute(track, track.frames[0], null, listOf(p), texW, texH)[0]!!
        val ref = SlotGeometry.imageToOverlay(track.frames[0].markers[0].corners, p)
        val q = SlotGeometry.overlayQuad(track.frames[0].markers[0].corners, p)
        for (pt in q.points() + track.frames[0].markers[0].corners.points()) {
            val expect = Homography.apply(ref, pt)
            val tex = pixelToTex(pt)
            val got = SlotUniforms.applyColumnMajor(slot.matrix, tex.x, tex.y)
            assertEquals(expect.x, got.x, 1e-3f)
            assertEquals(expect.y, got.y, 1e-3f)
        }
    }

    @Test
    fun uprightTextureMatchesCpuReference() {
        val t = trackOf(848, 382, 0, marker)
        assertMatchesCpu(t, 848, 382) { Pt(it.x / 848f, 1f - it.y / 382f) }
    }

    @Test
    fun rotatedTexturesMatchCpuReference() {
        // Piste en portrait 382x848 (affichage) ; texture = image encodée paysage 848x382.
        val q = Quad(Pt(100f, 300f), Pt(200f, 310f), Pt(195f, 400f), Pt(95f, 395f))
        val t90 = trackOf(382, 848, 90, q)
        // 90° : x = t W ; y = s H  →  s = y / H, t = x / W
        assertMatchesCpu(t90, 848, 382) { Pt(it.y / 848f, it.x / 382f) }
        val t270 = trackOf(382, 848, 270, q)
        // 270° : x = (1 - t) W ; y = H - s H  →  s = 1 - y / H, t = 1 - x / W
        assertMatchesCpu(t270, 848, 382) { Pt(1f - it.y / 848f, 1f - it.x / 382f) }
    }

    @Test
    fun missingMarkerGivesNoSlot() {
        val t = trackOf(848, 382, 0, marker)
        assertNull(SlotUniforms.compute(t, t.frames[0], null, listOf(SlotPlacement(3)), 848, 382)[0])
    }

    @Test
    fun indexAtFindsNearest() {
        val frames = listOf(0L, 33_333L, 66_666L).map { FrameTrack(it, emptyList()) }
        val t = TrackData(10, 10, 0, frames)
        assertEquals(0, SlotUniforms.indexAt(t, -5))
        assertEquals(1, SlotUniforms.indexAt(t, 40_000))
        assertEquals(2, SlotUniforms.indexAt(t, 1_000_000))
        assertEquals(t.at(40_000), frames[SlotUniforms.indexAt(t, 40_000)])
    }

    /** Sur une vraie piste (track.bin produit par vision sur une vraie vidéo), si présente sur la box. */
    @Test
    fun realTrackFromBoxMatchesCpuOnEveryFrame() {
        val f = File("/workspace/magic-aruco-results/w1/nishant-1-5__aruco_detection__aruco2.track.bin")
        assumeTrue(f.isFile)
        val track = f.inputStream().use { TrackCodec.read(it) }
        var checked = 0
        for (fr in track.frames) {
            val m = fr.markers.firstOrNull() ?: continue
            val one = TrackData(track.width, track.height, 0, listOf(FrameTrack(0, listOf(m.copy(id = 0)))))
            assertMatchesCpu(one, track.width, track.height) { Pt(it.x / track.width, 1f - it.y / track.height) }
            checked++
        }
        assumeTrue(checked > 100)
    }
}
