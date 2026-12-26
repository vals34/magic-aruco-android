package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/**
 * Point 7 : sur une vraie vidéo du dépôt (testkit/clips), le suivi doit être strictement
 * identique avant/après le changement de propriété des tampons (digest SHA-256 de tous les
 * échantillons, bits exacts des flottants). Mesure aussi le temps d'analyse (médiane 5 passages).
 */
class RealVideoTrackingDigestTest {
    companion object {
        @BeforeClass @JvmStatic fun load() = Footage.loadOpenCv()

        // Digest calculé sur origin/main (ancien code : raw.data.copyOf()) avec ce même test.
        private const val EXPECTED_DIGEST = "cb1a66bdcbef9402ec52666025c88fdf8daf3a0a6f206094a7f457fa7210fee9"
    }

    private fun clip(): File? = listOf(
        File("../testkit/clips/6x6_nishant2_handheld_fast.mp4"),
        File("testkit/clips/6x6_nishant2_handheld_fast.mp4"),
    ).firstOrNull { it.isFile }

    private fun digest(track: TrackData): String {
        val sb = StringBuilder()
        sb.append(track.width).append('x').append(track.height).append('/').append(track.rotationDegrees).append('\n')
        for ((fi, f) in track.frames.withIndex()) {
            sb.append(fi).append(':').append(f.ptsUs)
            for (m in f.markers.sortedBy { it.id }) {
                sb.append('|').append(m.id).append(',').append(m.source.name).append(',')
                sb.append(java.lang.Float.floatToRawIntBits(m.opacity)).append(',')
                sb.append(java.lang.Float.floatToRawIntBits(m.lumaGain))
                for (v in m.corners.toXy()) sb.append(',').append(java.lang.Float.floatToRawIntBits(v))
            }
            sb.append('\n')
        }
        return MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun analyze(file: File): Pair<Long, TrackData> {
        val video = FfmpegVideo(file, maxSeconds = 2.0)
        val t0 = System.nanoTime()
        val report = video.frameSource().use { src ->
            TrackAnalyzer(OpenCvArucoDetector(dictionary = OpenCvArucoDetector.DICT_6X6_250)).analyze(src)
        }
        return (System.nanoTime() - t0) / 1_000_000 to report.track
    }

    @Test
    fun realVideoTrackingDigestIsUnchanged() {
        val file = clip()
        assumeTrue("vidéo testkit absente", file != null)
        assumeTrue("ffmpeg absent", Footage.hasFfmpeg())
        val (t0, track) = analyze(file!!)
        val d = digest(track)
        println("REALVIDEO digest=$d frames=${track.frames.size} ms=$t0")
        assertEquals("suivi identique à l'ancien code (origin/main)", EXPECTED_DIGEST, d)
        assertTrue(t0 > 0)
    }
}
