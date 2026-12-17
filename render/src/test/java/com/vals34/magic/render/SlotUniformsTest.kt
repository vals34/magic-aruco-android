package com.vals34.magic.render

import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.Homography
import com.vals34.magic.vision.MarkerSample
import com.vals34.magic.vision.Pt
import com.vals34.magic.vision.Quad
import com.vals34.magic.vision.SampleSource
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
    private val marker2 = Quad(Pt(120f, 150f), Pt(210f, 152f), Pt(208f, 240f), Pt(118f, 238f))

    private fun trackOf(w: Int, h: Int, rot: Int, q: Quad) =
        TrackData(w, h, rot, listOf(FrameTrack(0, listOf(MarkerSample(0, q, SampleSource.DETECTED)))))

    /** Le shader doit tomber exactement sur le plan du marqueur du compositeur CPU, dans les deux sens. */
    private fun assertMatchesCpu(track: TrackData, texW: Int, texH: Int, pixelToTex: (Pt) -> Pt) {
        val layers = SlotUniforms.plan(track, listOf(SlotPlacement(0)))
        val slot = SlotUniforms.compute(track, track.frames[0], null, layers, texW, texH)[0]!!
        val corners = track.frames[0].markers[0].corners
        val planeToImg = Homography.fromQuads(Quad.UNIT, corners)
        val imgToPlane = Homography.invert(planeToImg)
        val probes = Quad.rect(-0.3f, -0.3f, 1.3f, 1.3f).points().map { Homography.apply(planeToImg, it) } + corners.points()
        for (pt in probes) {
            val expect = Homography.apply(imgToPlane, pt)
            val tex = pixelToTex(pt)
            val got = SlotUniforms.applyColumnMajor(slot.toPlane, tex.x, tex.y)
            assertEquals(expect.x, got.x, 1e-3f)
            assertEquals(expect.y, got.y, 1e-3f)
            val back = SlotUniforms.applyColumnMajor(slot.toTex, expect.x, expect.y)
            assertEquals(tex.x, back.x, 1e-4f)
            assertEquals(tex.y, back.y, 1e-4f)
        }
    }

    @Test
    fun uprightTextureMatchesCpuReference() {
        val t = trackOf(848, 382, 0, marker)
        assertMatchesCpu(t, 848, 382) { Pt(it.x / 848f, 1f - it.y / 382f) }
    }

    @Test
    fun rotatedTexturesMatchCpuReference() {
        val q = Quad(Pt(100f, 300f), Pt(200f, 310f), Pt(195f, 400f), Pt(95f, 395f))
        val t90 = trackOf(382, 848, 90, q)
        assertMatchesCpu(t90, 848, 382) { Pt(it.y / 848f, it.x / 382f) }
        val t270 = trackOf(382, 848, 270, q)
        assertMatchesCpu(t270, 848, 382) { Pt(1f - it.y / 848f, 1f - it.x / 382f) }
    }

    @Test
    fun missingMarkerGivesNoSlot() {
        val t = trackOf(848, 382, 0, marker)
        assertNull(SlotUniforms.compute(t, t.frames[0], null, SlotUniforms.plan(t, listOf(SlotPlacement(3)), eraseUnassigned = false), 848, 382)[0])
    }

    /**
     * Régression (test réel du 17/12, photo 2) : deux prédictions sur deux marqueurs doivent aller
     * chacune sur SON marqueur ; un marqueur sans prédiction est effacé, jamais ignoré.
     */
    @Test
    fun twoPredictionsLandOnTheirOwnMarkers() {
        val frame = FrameTrack(0, listOf(
            MarkerSample(2, marker2, SampleSource.DETECTED),
            MarkerSample(3, marker, SampleSource.DETECTED),
            MarkerSample(0, Quad.rect(600f, 40f, 680f, 120f), SampleSource.DETECTED),
        ))
        val track = TrackData(848, 382, 0, listOf(frame))
        val layers = SlotUniforms.plan(track, listOf(SlotPlacement(2), SlotPlacement(3)))
        assertEquals(listOf(2, 3, 0), layers.map { it.markerId })
        assertEquals(listOf(0, 1, -1), layers.map { it.inkIndex })
        val slots = SlotUniforms.compute(track, frame, null, layers, 848, 382)
        for ((i, q) in listOf(marker2, marker).withIndex()) {
            val c = Homography.apply(Homography.fromQuads(Quad.UNIT, q), Pt(0.5f, 0.5f))
            val p = SlotUniforms.applyColumnMajor(slots[i]!!.toPlane, c.x / 848f, 1f - c.y / 382f)
            assertEquals(0.5f, p.x, 1e-3f)
            assertEquals(0.5f, p.y, 1e-3f)
            assertEquals(1f, slots[i]!!.params[1])
        }
        assertEquals(0f, slots[2]!!.params[1]) // id 0 : effacé, sans encre
    }

    @Test
    fun duplicateMarkerKeepsFirstPredictionOnly() {
        val t = trackOf(848, 382, 0, marker)
        val layers = SlotUniforms.plan(t, listOf(SlotPlacement(0), SlotPlacement(0, scale = 2f)))
        assertEquals(1, layers.size)
        assertEquals(0, layers[0].inkIndex)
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
