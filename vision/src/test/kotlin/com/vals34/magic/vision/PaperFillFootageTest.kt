package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * v0.7 : mesure du « papier imité » sur les vraies vidéos du kit (jamais générées).
 * - résidus : marqueurs encore détectables après effacement (doit être 0 quand l'overlay est plein) ;
 * - écart papier : |luma(sortie) − luma(vidéo d'origine)| dans la marge blanche remplacée
 *   (bande 0,02–0,07 côté autour du marqueur), ancien overlay opaque vs remplissage v0.7 ;
 * - alignement : distance des 4 coins suivis (track.bin) aux coins de la vérité terrain.
 */
class PaperFillFootageTest {
    companion object {
        @BeforeClass @JvmStatic fun load() = Footage.loadOpenCv()
    }

    data class Row(
        val clip: String, val frames: Int, val coveredMarkers: Int, val residualNew: Int, val residualLegacy: Int,
        val paperErrLegacy: Double, val paperErrNew: Double, val cornerMeanPx: Double, val cornerP95Px: Double, val cornerPctSide: Double,
    )

    private val clips = listOf(
        "6x6_nishant1_handheld_turn.mp4", "6x6_nishant2_handheld_fast.mp4", "6x6_nishant3_static_then_move.mp4",
        "6x6_nishant3_rot90_meta.mp4", "6x6_nishant4_marker_cut_by_border.mp4", "6x6_mecaruco_pendulum_occlusion.mp4",
        "6x6_mecaruco_board_rot180.mp4",
    )

    @Test
    fun paperFillOnRealClips() {
        assumeTrue("ffmpeg absent", Footage.hasFfmpeg())
        val found = clips.mapNotNull { c -> Footage.find(c) }
        assumeTrue("aucune vraie vidéo disponible", found.isNotEmpty())
        val out = File(Footage.resultsDir(), "papier").apply { mkdirs() }
        val rows = found.map { runClip(it, out) }
        val sb = StringBuilder("# v0.7 : papier imité sur vraies vidéos\n\n")
        sb.append("| clip | images | marqueurs couverts | résidus v0.7 | résidus v0.6 | écart papier v0.6 | écart papier v0.7 | coin moyen px | coin p95 px | coin % côté |\n|---|---|---|---|---|---|---|---|---|---|\n")
        for (r in rows) sb.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %d | %.1f | %.1f | %.2f | %.2f | %.1f |\n",
            r.clip, r.frames, r.coveredMarkers, r.residualNew, r.residualLegacy, r.paperErrLegacy, r.paperErrNew, r.cornerMeanPx, r.cornerP95Px, r.cornerPctSide))
        File(out, "report.md").writeText(sb.toString())
        println(sb)
        for (r in rows) {
            assertEquals(r.clip + " : marqueur encore visible après effacement", 0, r.residualNew)
            // Feuille de papier avec marge blanche (cas de l'app) : le papier imité doit battre l'overlay opaque.
            // mecaruco : marqueurs collés à un damier / mur texturé, sans vraie marge : effacement seul vérifié.
            if (r.clip.startsWith("6x6_nishant")) assertTrue(r.clip + " : papier v0.7 moins fidèle que v0.6", r.paperErrNew < r.paperErrLegacy)
        }
    }

    private fun runClip(file: File, out: File): Row {
        val video = FfmpegVideo(file, maxSeconds = 10.0)
        val report = video.frameSource().use { TrackAnalyzer(OpenCvArucoDetector()).analyze(it) }
        val track = report.track
        val ids = track.markerIds().toList().sorted().take(4)
        val blank = TestOverlays.text("")
        val legacy = ids.map { CpuCompositor.Layer(SlotPlacement(it), blank) }
        val erase = ids.map { CpuCompositor.Layer(SlotPlacement(it), null) }
        val withInk = ids.mapIndexed { i, id -> CpuCompositor.Layer(SlotPlacement(id), if (i == 0) TestOverlays.card("QH", paper = false) else null) }
        val legacyInk = ids.mapIndexed { i, id -> CpuCompositor.Layer(SlotPlacement(id), if (i == 0) TestOverlays.card("QH") else blank) }
        val detector = OpenCvArucoDetector()
        val w = video.width
        val h = video.height
        var covered = 0
        var resNew = 0
        var resOld = 0
        var errOld = 0.0
        var errNew = 0.0
        var nBand = 0L
        val sampleAt = setOf(video.ptsUs.size / 3, video.ptsUs.size * 2 / 3)
        video.frames(rgb = true) { i, pts, rgb ->
            val base = IntArray(w * h) { p -> (0xFF shl 24) or ((rgb[3 * p].toInt() and 0xFF) shl 16) or ((rgb[3 * p + 1].toInt() and 0xFF) shl 8) or (rgb[3 * p + 2].toInt() and 0xFF) }
            val ft = track.at(pts) ?: return@frames
            val full = ft.markers.filter { it.opacity >= 1f && it.id in ids }
            if (full.isEmpty()) return@frames
            covered += full.size
            val a = base.copyOf().also { CpuCompositor.compositeLegacy(it, w, h, ft, legacy) }
            val b = base.copyOf().also { CpuCompositor.composite(it, w, h, ft, erase, seed = i.toFloat()) }
            val fullIds = full.map { it.id }.toSet()
            resOld += detector.detect(gray(a, w, h)).count { it.id in fullIds }
            resNew += detector.detect(gray(b, w, h)).count { it.id in fullIds }
            for (m in full) {
                val toImg = Homography.fromQuads(Quad.UNIT, m.corners)
                val toPlane = Homography.invert(toImg)
                val q = Quad.rect(-0.08f, -0.08f, 1.08f, 1.08f).points().map { Homography.apply(toImg, it) }
                val x0 = max(0, q.minOf { it.x }.toInt()); val x1 = minOf(w - 1, q.maxOf { it.x }.toInt() + 1)
                val y0 = max(0, q.minOf { it.y }.toInt()); val y1 = minOf(h - 1, q.maxOf { it.y }.toInt() + 1)
                for (y in y0..y1) for (x in x0..x1) {
                    val p = Homography.apply(toPlane, Pt(x + 0.5f, y + 0.5f))
                    val outside = maxOf(-p.x, p.x - 1f, -p.y, p.y - 1f)
                    if (outside < 0.02f || outside > 0.07f) continue
                    val k = y * w + x
                    errOld += abs(luma(a[k]) - luma(base[k]))
                    errNew += abs(luma(b[k]) - luma(base[k]))
                    nBand++
                }
            }
            if (i in sampleAt) {
                val c = base.copyOf().also { CpuCompositor.composite(it, w, h, ft, withInk, seed = i.toFloat()) }
                val d = base.copyOf().also { CpuCompositor.compositeLegacy(it, w, h, ft, legacyInk) }
                val stem = file.nameWithoutExtension
                png(base, w, h, File(out, stem + "-f" + i + "-1-origine.png"))
                png(d, w, h, File(out, stem + "-f" + i + "-2-v06.png"))
                png(c, w, h, File(out, stem + "-f" + i + "-3-v07.png"))
            }
        }
        val errs = ArrayList<Double>()
        val pct = ArrayList<Double>()
        GroundTruth.find(file.name)?.let { GroundTruth.parse(it) }?.let { gt ->
            for ((i, markers) in gt.frames) {
                if (i >= track.frames.size) continue
                for (g in markers) {
                    if (g.partiallyOut) continue
                    val s = track.frames[i].marker(g.id)?.takeIf { it.opacity >= 1f } ?: continue
                    val e = s.corners.points().zip(g.corners.points()).map { (p, r) -> hypot((p.x - r.x).toDouble(), (p.y - r.y).toDouble()) }.average()
                    errs += e
                    pct += 100.0 * e / g.corners.meanSide()
                }
            }
        }
        errs.sort()
        return Row(
            file.name, track.frames.size, covered, resNew, resOld,
            if (nBand > 0) errOld / nBand else 0.0, if (nBand > 0) errNew / nBand else 0.0,
            if (errs.isEmpty()) 0.0 else errs.average(), if (errs.isEmpty()) 0.0 else errs[(errs.size * 0.95).toInt().coerceAtMost(errs.size - 1)],
            if (pct.isEmpty()) 0.0 else pct.average(),
        )
    }

    private fun luma(c: Int): Double = 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)

    private fun gray(argb: IntArray, w: Int, h: Int): GrayFrame = GrayFrame(w, h, ByteArray(w * h) { p -> luma(argb[p]).toInt().toByte() })

    private fun png(argb: IntArray, w: Int, h: Int, f: File) {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, w, h, argb, 0, w)
        ImageIO.write(img, "png", f)
    }
}
