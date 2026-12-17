package com.vals34.magic.render

import android.content.Context
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vals34.magic.vision.AnalysisReport
import com.vals34.magic.vision.OpenCvArucoDetector
import com.vals34.magic.vision.SlotPlacement
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Bout en bout sur l'émulateur avec une VRAIE vidéo ArUco (nishant-1-5/aruco_detection,
 * aruco2.mp4, BSD-2-Clause, marqueur 6x6 id 0) : analyse MediaCodec → rendu Media3 + effet GL
 * → ré-analyse de la sortie : le marqueur ne doit plus être détecté.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class RenderInstrumentedTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context

    private fun footage(name: String = "nishant-aruco2.mp4"): File {
        val f = File(context.cacheDir, name)
        testContext.assets.open("footage/$name").use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }

    private fun analyze(f: File): AnalysisReport = runBlocking {
        val last = withTimeout(300_000) {
            AndroidBaseVideoAnalyzer(context, { OpenCvArucoDetector() }).analyze(Uri.fromFile(f)).last()
        }
        if (last is AnalysisProgress.Failed) throw AssertionError("analyse en échec", last.error)
        (last as AnalysisProgress.Done).report
    }

    @Test
    fun overlayFactoryMakesOpaqueSquares() {
        // v0.7 : plus de fond « papier » par défaut (le papier vient de la vidéo) ; un fond explicite reste opaque.
        val f = AndroidOverlayFactory(context)
        val papered = f.text("Dame de cœur", TextStyle(paperArgb = 0xFFF2EEE6.toInt()))
        val bare = f.text("Dame de cœur")
        for (b in listOf(papered, bare, f.card("QH"), f.card("10s"))) assertEquals(b.width, b.height)
        for ((x, y) in listOf(0 to 0, papered.width - 1 to 0, 0 to papered.height - 1, papered.width / 2 to papered.height / 2)) {
            assertEquals(255, Color.alpha(papered.getPixel(x, y)))
        }
        assertEquals(0, Color.alpha(bare.getPixel(0, 0)))
        for (c in listOf(f.card("QH"), f.card("10s"))) assertEquals(255, Color.alpha(c.getPixel(c.width / 2, c.height / 2)))
    }

    @Test
    fun analyseRenderThenMarkerIsGone() = runCase("nishant-aruco2.mp4")

    /** Même vidéo (nishant3, BSD-2) avec rotation 90° en métadonnée : vérifie l'orientation dans Media3. */
    @Test
    fun rotatedVideoKeepsOverlayOnMarker() = runCase("nishant3-rot90.mp4")

    /** v0.7 : un marqueur sans prédiction est effacé (papier imité), il ne doit plus être détectable. */
    @Test
    fun unassignedMarkerIsErased() {
        val src = footage("nishant-aruco2.mp4")
        val report = analyze(src)
        val out = File(context.cacheDir, "efface-test.mp4")
        val last = runBlocking { withTimeout(600_000) { Media3PredictionRenderer(context).render(RenderRequest(Uri.fromFile(src), report.track, emptyList(), out)).last() } }
        if (last is RenderProgress.Failed) throw AssertionError("rendu en échec", last.error)
        val residual = analyze(out).perMarker[0]?.detectedRatio ?: 0f
        Log.i(TAG, "effacement seul : résidu marqueur 0 = " + residual)
        assertTrue("marqueur non effacé sur " + (residual * 100) + " % des images", residual < 0.03f)
    }

    private fun runCase(name: String) {
        val src = footage(name)
        val report = analyze(src)
        val q = report.perMarker[0] ?: throw AssertionError("marqueur 0 non trouvé : ${report.warnings}")
        Log.i(TAG, "analyse : $q, frames=${report.track.frames.size}")
        assertTrue("détection trop faible : $q", q.detectedRatio > 0.8f)

        val out = File(context.cacheDir, "rendu-test.mp4")
        val factory = AndroidOverlayFactory(context)
        val request = RenderRequest(Uri.fromFile(src), report.track, listOf(SlotOverlaySpec(SlotPlacement(0), factory.card("QH"))), out)
        val t0 = System.nanoTime()
        val last = runBlocking { withTimeout(600_000) { Media3PredictionRenderer(context).render(request).last() } }
        if (last is RenderProgress.Failed) throw AssertionError("rendu en échec", last.error)
        assertTrue(last is RenderProgress.Done)
        val renderMs = (System.nanoTime() - t0) / 1_000_000
        assertTrue(out.length() > 10_000)

        val after = analyze(out)
        val residual = after.perMarker[0]?.detectedRatio ?: 0f
        Log.i(TAG, "rendu ${renderMs} ms pour ${report.track.frames.size} images ; résidu marqueur 0 = $residual ; sortie ${out.length()} octets")
        // Seules les images de fondu (marqueur perdu dans la source) peuvent encore le montrer.
        assertTrue("$name : marqueur encore visible sur ${residual * 100} % des images", residual < 0.03f)
        // Référence : même pipeline Transformer + même effet GL, sans aucun slot (copie seule).
        // L'émulateur CI encode en logiciel (~1,8x le temps réel mesuré) : on mesure le surcoût de l'overlay.
        val baseOut = File(context.cacheDir, "base-test.mp4")
        val b0 = System.nanoTime()
        val baseLast = runBlocking { withTimeout(600_000) { Media3PredictionRenderer(context).render(RenderRequest(Uri.fromFile(src), report.track, emptyList(), baseOut, eraseUnassigned = false)).last() } }
        assertTrue(baseLast is RenderProgress.Done)
        val baseMs = (System.nanoTime() - b0) / 1_000_000
        val durationMs = (report.track.frames.last().ptsUs - report.track.frames.first().ptsUs) / 1000
        Log.i(TAG, "$name : vidéo $durationMs ms, rendu overlay $renderMs ms, rendu sans slot $baseMs ms")
        // v0.7 : chaque marqueur (y compris ceux sans prédiction) est effacé pixel par pixel avec le papier
        // filmé ; l'émulateur CI fait le GL en logiciel (SwiftShader), donc marge 2,5x (sur GPU de
        // téléphone ce surcoût est négligeable devant l'encodage). Les temps varient beaucoup d'un
        // runner à l'autre (×2,6 mesuré sur un run) : marge 4x, garde-fou contre une régression majeure seulement.
        assertTrue("$name : overlay $renderMs ms vs copie $baseMs ms (vidéo $durationMs ms)", renderMs < baseMs * 4 + 3000)
        assertEquals(trackCount(src, "video/"), trackCount(out, "video/"))
        assertEquals(trackCount(src, "audio/"), trackCount(out, "audio/"))
        assertEquals("taille de sortie", report.track.width to report.track.height, after.track.width to after.track.height)
    }

    private fun trackCount(f: File, prefix: String): Int {
        val e = MediaExtractor()
        e.setDataSource(f.absolutePath)
        val n = (0 until e.trackCount).count { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true }
        e.release()
        return n
    }

    private companion object {
        const val TAG = "RenderInstrumentedTest"
    }
}
