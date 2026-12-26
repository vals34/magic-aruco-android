package com.vals34.magic

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vals34.magic.render.AndroidBaseVideoAnalyzer
import com.vals34.magic.render.AnalysisProgress
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Point 8 : comparaison des détections entre l'AAR OpenCV officiel et l'AAR réduit, même code,
 * sur une vraie vidéo poussée sur l'émulateur. Écrit un dump déterministe (bits exacts des coins,
 * identifiants, sources, opacités, gains) que le workflow compare octet pour octet.
 */
@RunWith(AndroidJUnit4::class)
class OpencvParityDumpTest {
    @Test
    fun dumpDetectionParity() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val clipPath = args.getString("clipPath") ?: error("argument clipPath manquant")
        val dumpName = args.getString("dumpName") ?: "opencv-parity.txt"
        val ctx = inst.targetContext
        val report = withTimeout(600_000) {
            AndroidBaseVideoAnalyzer(ctx)
                .analyze(Uri.fromFile(File(clipPath)))
                .filterIsInstance<AnalysisProgress.Done>()
                .first()
                .report
        }
        val track = report.track
        val detectedMarkers = track.frames.sumOf { f -> f.markers.count { it.source.name == "DETECTED" } }
        val totalMarkers = track.frames.sumOf { it.markers.size }
        val sb = StringBuilder()
        sb.append("frames=").append(track.frames.size)
            .append(" size=").append(track.width).append('x').append(track.height)
            .append(" markers=").append(detectedMarkers)
            .append(" markersAll=").append(totalMarkers).append('\n')
        assertTrue("trop peu d'images analysées : ${track.frames.size}", track.frames.size >= 10)
        assertTrue("trop peu de marqueurs détectés : $detectedMarkers", detectedMarkers >= 5)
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
        val out = File(ctx.getExternalFilesDir(null), dumpName)
        out.writeText(sb.toString())
        assertTrue("dump trop court", out.length() > 100)
    }
}
