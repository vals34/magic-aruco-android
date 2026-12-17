package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

/**
 * Boucle complète sur de VRAIES vidéos ArUco publiques :
 * analyse (détection + suivi) → track.bin → composition CPU des overlays (mêmes maths que le GL)
 * → re-détection ArUco sur chaque image rendue : aucun marqueur suivi ne doit rester visible.
 * Écrit vidéos, images et rapport dans magic.results.dir (ou $MAGIC_RESULTS_DIR).
 */
class RealFootageTest {
    companion object {
        @BeforeClass @JvmStatic fun load() = Footage.loadOpenCv()
    }

    data class ClipResult(
        val clip: String,
        val frames: Int,
        val size: String,
        val perMarker: Map<Int, MarkerQuality>,
        val warnings: List<String>,
        val renderedFrames: Int,
        val coveredFrames: Int,
        val residualInCovered: Int,
        val residualInFade: Int,
        val residualUncovered: Int,
        val analysisMs: Long,
        val trackBytes: Int,
        val gtMarkers: Int = 0,
        val gtWithOverlay: Int = 0,
        val gtCovered: Int = 0,
    )

    @Test
    fun analyseRenderAndHideMarkersOnRealClips() {
        assumeTrue("ffmpeg absent", Footage.hasFfmpeg())
        val clips = Footage.CLIPS.mapNotNull { c -> Footage.find(c.file)?.let { c to it } }
        assumeTrue("aucune vraie vidéo disponible", clips.isNotEmpty())
        val out = File(Footage.resultsDir(), "w1").apply { mkdirs() }
        val results = clips.map { (clip, file) -> runClip(clip, file, out) }
        writeReport(results, File(out, "report.md"))
        for (r in results) {
            val best = r.perMarker.values.maxByOrNull { it.detectedRatio }
            assertTrue("${r.clip} : aucun marqueur", best != null)
            // Une fois couvert, plus aucun marqueur suivi ne doit être détectable.
            assertEquals("${r.clip} : marqueurs encore visibles sous l'overlay", 0, r.residualInCovered)
            if (r.gtWithOverlay > 0) {
                assertTrue("${r.clip} : vérité terrain hors overlay (${r.gtCovered}/${r.gtWithOverlay})", r.gtCovered >= r.gtWithOverlay * 0.99)
            }
            assertTrue("${r.clip} : couverture < détection", best!!.coveredRatio + 1e-6f >= best.detectedRatio * 0.98f)
        }
    }

    private fun runClip(clip: Footage.Clip, file: File, out: File): ClipResult {
        val video = FfmpegVideo(file, maxSeconds = 15.0)
        val t0 = System.nanoTime()
        val report = video.frameSource().use { src ->
            TrackAnalyzer(OpenCvArucoDetector(dictionary = clip.dictionary)).analyze(src)
        }
        val analysisMs = (System.nanoTime() - t0) / 1_000_000
        // track.bin aller-retour
        val bytes = ByteArrayOutputStream().also { TrackCodec.write(report.track, it) }.toByteArray()
        val track = TrackCodec.read(ByteArrayInputStream(bytes))
        assertEquals(report.track, track)

        val ids = track.markerIds().toList()
        val overlays = listOf(TestOverlays.text("Dame de cœur"), TestOverlays.card("QH"), TestOverlays.text("Paris"), TestOverlays.card("7S"))
        val layers = ids.mapIndexed { i, id -> CpuCompositor.Layer(SlotPlacement(id), overlays[i % overlays.size]) }
        val detector = OpenCvArucoDetector(dictionary = clip.dictionary)
        val base = file.nameWithoutExtension
        val fps = if (video.ptsUs.size > 1) (video.ptsUs.size - 1) * 1e6 / video.durationUs else 30.0
        var covered = 0
        var resCovered = 0
        var resFade = 0
        var resUncovered = 0
        var rendered = 0
        val sampleAt = setOf(video.ptsUs.size / 5, video.ptsUs.size / 2, video.ptsUs.size * 4 / 5)
        FfmpegWriter(File(out, "$base-rendu.mp4"), video.width, video.height, fps).use { writer ->
            video.frames(rgb = true) { i, pts, rgb ->
                val w = video.width
                val h = video.height
                val argb = IntArray(w * h) { p -> (0xFF shl 24) or ((rgb[3 * p].toInt() and 0xFF) shl 16) or ((rgb[3 * p + 1].toInt() and 0xFF) shl 8) or (rgb[3 * p + 2].toInt() and 0xFF) }
                val ft = track.at(pts)
                val before = if (i in sampleAt) argb.copyOf() else null
                CpuCompositor.composite(argb, w, h, ft, layers)
                val gray = ByteArray(w * h)
                for (p in 0 until w * h) {
                    val c = argb[p]
                    rgb[3 * p] = (c shr 16).toByte(); rgb[3 * p + 1] = (c shr 8).toByte(); rgb[3 * p + 2] = c.toByte()
                    gray[p] = ((((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8).toByte()
                }
                writer.write(rgb)
                rendered++
                val full = ft?.markers?.filter { it.opacity >= 1f }?.map { it.id }?.toSet() ?: emptySet()
                val fading = ft?.markers?.filter { it.opacity < 1f }?.map { it.id }?.toSet() ?: emptySet()
                if (full.isNotEmpty()) covered++
                for (d in detector.detect(GrayFrame(w, h, gray))) {
                    when (d.id) {
                        in full -> resCovered++
                        in fading -> resFade++
                        else -> resUncovered++
                    }
                }
                if (before != null) {
                    savePng(before, w, h, File(out, "$base-f$i-avant.png"))
                    savePng(argb, w, h, File(out, "$base-f$i-apres.png"))
                }
            }
        }
        File(out, "$base.track.bin").writeBytes(bytes)
        // Vérité terrain du kit : chaque coin visible du marqueur doit être sous l'overlay.
        var gtMarkers = 0
        var gtWithOverlay = 0
        var gtCovered = 0
        GroundTruth.find(file.name)?.let { GroundTruth.parse(it) }?.let { gt ->
            for ((i, markers) in gt.frames) {
                if (i >= track.frames.size) continue
                val ft = track.frames[i]
                for (m in markers) {
                    gtMarkers++
                    val s = ft.marker(m.id)?.takeIf { it.opacity >= 1f } ?: continue
                    gtWithOverlay++
                    val q = SlotGeometry.overlayQuad(s.corners, SlotPlacement(m.id))
                    val inFrame = m.corners.points().filter { it.x >= 0 && it.y >= 0 && it.x <= video.width && it.y <= video.height }
                    if (inFrame.all { q.containsPoint(it) }) gtCovered++
                }
            }
        }
        return ClipResult(
            clip = file.name, frames = track.frames.size, size = "${video.width}x${video.height}",
            perMarker = report.perMarker, warnings = report.warnings, renderedFrames = rendered, coveredFrames = covered,
            residualInCovered = resCovered, residualInFade = resFade, residualUncovered = resUncovered,
            analysisMs = analysisMs, trackBytes = bytes.size,
            gtMarkers = gtMarkers, gtWithOverlay = gtWithOverlay, gtCovered = gtCovered,
        )
    }

    private fun savePng(argb: IntArray, w: Int, h: Int, f: File) {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, w, h, argb, 0, w)
        ImageIO.write(img, "png", f)
    }

    private fun writeReport(results: List<ClipResult>, f: File) {
        val sb = StringBuilder("# W1 : analyse + rendu CPU sur vraies vidéos\n\n")
        sb.append("| clip | taille | images | id | détecté % | couvert % | plus long trou ms | côté px | gigue px | résidus couverts | résidus fondu | résidus hors overlay | analyse ms |\n|---|---|---|---|---|---|---|---|---|---|---|---|---|\n")
        for (r in results) for ((id, q) in r.perMarker) {
            sb.append(String.format(Locale.ROOT, "| %s | %s | %d | %d | %.1f | %.1f | %d | %.0f | %.2f | %d | %d | %d | %d |\n",
                r.clip, r.size, r.frames, id, q.detectedRatio * 100, q.coveredRatio * 100, q.longestGapMs, q.meanSidePx, q.jitterPx,
                r.residualInCovered, r.residualInFade, r.residualUncovered, r.analysisMs))
        }
        sb.append("\n## Vérité terrain du kit de test (coins visibles sous l'overlay)\n\n| clip | marqueurs GT | avec overlay plein | coins tous couverts |\n|---|---|---|---|\n")
        for (r in results) if (r.gtMarkers > 0) {
            sb.append(String.format(Locale.ROOT, "| %s | %d | %d (%.1f %%) | %d (%.1f %%) |\n", r.clip, r.gtMarkers,
                r.gtWithOverlay, 100.0 * r.gtWithOverlay / r.gtMarkers, r.gtCovered, 100.0 * r.gtCovered / maxOf(1, r.gtWithOverlay)))
        }
        sb.append("\n## Avertissements\n")
        for (r in results) for (w in r.warnings) sb.append("- ${r.clip} : $w\n")
        f.writeText(sb.toString())
        println(sb)
    }
}
