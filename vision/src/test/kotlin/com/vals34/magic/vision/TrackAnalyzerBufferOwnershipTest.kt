package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Point 7 : le tampon réutilisé par une source ne doit pas écraser l'image précédente pendant
 * que le suivi la lit. Une source qui réutilise et écrase vraiment son tampon doit donner le
 * même suivi, valeur par valeur, qu'une source qui crée un tableau neuf à chaque image.
 */
class TrackAnalyzerBufferOwnershipTest {
    private val w = 64
    private val h = 64
    private val frames = 10

    private class FreshSource(private val w: Int, private val h: Int, private val n: Int) : FrameSource {
        private var i = 0
        override val width = w
        override val height = h
        override val rotationDegrees = 0
        override val durationUs = (n - 1) * 1_000_000L
        override fun nextGray(): Pair<Long, GrayFrame>? {
            if (i >= n) return null
            val v = (i * 17).toByte()
            val data = ByteArray(w * h) { idx -> if (idx == 0) v else (idx % 251).toByte() }
            return (i++ * 1_000_000L) to GrayFrame(w, h, data)
        }
        override fun close() {}
    }

    /** Réutilise et écrase le MÊME tableau à chaque image. */
    private class ReusingSource(private val w: Int, private val h: Int, private val n: Int) : FrameSource {
        private var i = 0
        private val buf = ByteArray(w * h)
        override val width = w
        override val height = h
        override val rotationDegrees = 0
        override val durationUs = (n - 1) * 1_000_000L
        override fun nextGray(): Pair<Long, GrayFrame>? {
            if (i >= n) return null
            for (idx in buf.indices) buf[idx] = if (idx == 0) (i * 17).toByte() else (idx % 251).toByte()
            return (i++ * 1_000_000L) to GrayFrame(w, h, buf)
        }
        override fun close() {}
    }

    /** Détecte le marqueur 0 sur les 3 premières images seulement, pour forcer le suivi ensuite. */
    private class EarlyDetector : MarkerDetector {
        override fun detect(frame: GrayFrame): List<RawDetection> {
            val idx = frame.at(0, 0) / 17
            if (idx > 4) return emptyList()
            return listOf(RawDetection(0, Quad.rect(10f + idx, 10f, 26f + idx, 26f)))
        }
    }

    /** Le résultat dépend des pixels de prev ET de cur : si prev a été écrasé, le suivi change. */
    private class PixelTracker : GapTracker {
        override fun track(prev: GrayFrame, cur: GrayFrame, quad: Quad): Quad {
            val a = prev.at(0, 0).toFloat()
            val b = cur.at(0, 0).toFloat()
            return Quad.rect(a, b, a + 12f, b + 12f)
        }
    }

    private fun run(source: FrameSource): AnalysisReport =
        TrackAnalyzer(EarlyDetector(), AnalyzerConfig(maxTrackMs = 10_000), PixelTracker()).analyze(source)

    @Test
    fun reusingBufferGivesIdenticalTrackingToFreshBuffers() {
        val fresh = run(FreshSource(w, h, frames))
        val reused = run(ReusingSource(w, h, frames))
        assertEquals("nombre d'images", fresh.track.frames.size, reused.track.frames.size)
        for (i in fresh.track.frames.indices) {
            val a = fresh.track.frames[i]
            val b = reused.track.frames[i]
            assertEquals("pts image $i", a.ptsUs, b.ptsUs)
            assertEquals("marqueurs image $i", a.markers.map { it.id }, b.markers.map { it.id })
            for ((ma, mb) in a.markers.zip(b.markers)) {
                assertEquals("source image $i", ma.source, mb.source)
                assertEquals("opacité image $i", ma.opacity, mb.opacity, 0.0f)
                assertEquals("lumaGain image $i", ma.lumaGain, mb.lumaGain, 0.0f)
                assertEquals("coins image $i", ma.corners.toXy().toList(), mb.corners.toXy().toList())
            }
        }
        // Le suivi a bien vu prev ≠ cur (sinon le test ne prouverait rien).
        val tracked = fresh.track.frames.flatMap { it.markers }.filter { it.source == SampleSource.TRACKED }
        assertTrue("aucun échantillon suivi : scénario de test invalide", tracked.isNotEmpty())
        val firstTracked = tracked.first()
        assertTrue("prev et cur identiques : scénario invalide", firstTracked.corners.tl.x != firstTracked.corners.tl.y)
    }
}
