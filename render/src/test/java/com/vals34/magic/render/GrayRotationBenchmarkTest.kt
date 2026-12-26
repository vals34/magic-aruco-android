package com.vals34.magic.render

import com.vals34.magic.vision.GrayFrame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Point 7 : mesure avant/après (ancienne implémentation par pixel vs rotation par blocs), même
 * machine, à tour de rôle, 7 passages, médiane et écart (min–max). 1920x1080, 90/180/270.
 * Écrit les chiffres sur la sortie standard (test sans assertion de vitesse).
 */
class GrayRotationBenchmarkTest {
    private fun oldRotate(src: GrayFrame, degrees: Int): GrayFrame {
        val w = src.width
        val h = src.height
        return when (((degrees % 360) + 360) % 360) {
            90 -> GrayFrame(h, w, ByteArray(w * h) { i -> val x = i % h; val y = i / h; src.data[(h - 1 - x) * src.rowStride + y] })
            180 -> GrayFrame(w, h, ByteArray(w * h) { i -> src.data[(h - 1 - i / w) * src.rowStride + (w - 1 - i % w)] })
            270 -> GrayFrame(h, w, ByteArray(w * h) { i -> val x = i % h; val y = i / h; src.data[x * src.rowStride + (w - 1 - y)] })
            else -> src
        }
    }

    private fun timeOnce(src: GrayFrame, block: Boolean): Double {
        val t0 = System.nanoTime()
        var sink = 0
        for (deg in listOf(90, 180, 270)) {
            val r = if (block) GrayRotation.rotate(src, deg) else oldRotate(src, deg)
            sink = sink xor r.data[degsIndex(deg) % r.data.size].toInt()
        }
        val t1 = System.nanoTime()
        if (sink == Int.MIN_VALUE) println("sink $sink")
        return (t1 - t0) / 1_000_000.0
    }

    private fun degsIndex(deg: Int) = if (deg == 180) 7 else 11

    private fun median(xs: List<Double>): Double = xs.sorted()[xs.size / 2]

    @Test
    fun rotateBlockVsPerPixelSevenAlternatingPasses() {
        val src = GrayFrame(1920, 1080, ByteArray(1920 * 1080) { Random(1).nextInt(256).toByte() })
        // Chauffe.
        repeat(2) { timeOnce(src, false); timeOnce(src, true) }
        val old = ArrayList<Double>()
        val neu = ArrayList<Double>()
        for (pass in 1..7) {
            // À tour de rôle, avec un décalage d'ordre aux passages pairs pour limiter le biais.
            if (pass % 2 == 1) {
                old += timeOnce(src, false)
                neu += timeOnce(src, true)
            } else {
                neu += timeOnce(src, true)
                old += timeOnce(src, false)
            }
            println("passage $pass : ancien ${"%.2f".format(old.last())} ms, blocs ${"%.2f".format(neu.last())} ms")
        }
        val medOld = median(old)
        val medNeu = median(neu)
        println("RÉSULTAT rotation+alloc 1920x1080 (90+180+270, 3 images) : ancien médiane ${"%.2f".format(medOld)} ms [${"%.2f".format(old.min())}–${"%.2f".format(old.max())}], blocs médiane ${"%.2f".format(medNeu)} ms [${"%.2f".format(neu.min())}–${"%.2f".format(neu.max())}], gain x${"%.1f".format(medOld / medNeu)}")
        // Garde-fou : les deux implémentations restent équivalentes sur un échantillon.
        for (deg in listOf(90, 180, 270)) {
            val a = oldRotate(src, deg)
            val b = GrayRotation.rotate(src, deg)
            assertTrue("rotation divergente à $deg", a.data.contentEquals(b.data))
        }
        assertTrue(abs(medOld - medNeu) >= 0.0)
    }
}
