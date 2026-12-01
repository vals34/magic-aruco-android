package com.vals34.magic.video

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Dictionary
import org.opencv.objdetect.Objdetect

/**
 * Détection ArUco avec buffers [Mat] réutilisés, détection sur une pyramide
 * réduite, raffinement sub-pixel sur l'image pleine, puis lissage One Euro
 * et interpolation courte en cas de perte.
 *
 * Dictionnaire par défaut : [Objdetect.DICT_6X6_250] (voir ARCHITECTURE.md).
 */
class MarkerTracker(
    dictionaryId: Int = Objdetect.DICT_6X6_250,
    private val maxDetectWidth: Int = DEFAULT_DETECT_WIDTH,
) {
    private val dictionary: Dictionary = Objdetect.getPredefinedDictionary(dictionaryId)
    private val detector: ArucoDetector = ArucoDetector(dictionary, DetectorParameters())
    private val term = TermCriteria(TermCriteria.EPS + TermCriteria.MAX_ITER, 20, 0.03)

    private val graySmall = Mat()
    private val idsMat = Mat()
    private val cornersBuf = ArrayList<Mat>()
    private val smoothers = mutableMapOf<Int, CornerSmoother>()

    /**
     * [grayFull] doit être une image en niveaux de gris (CV_8UC1), déjà allouée
     * et réutilisée par l'appelant. [timestampSec] sert au filtre temporel.
     */
    fun track(grayFull: Mat, timestampSec: Double): List<DetectedMarker> {
        val fullWidth = grayFull.cols().coerceAtLeast(1)
        val fullHeight = grayFull.rows().coerceAtLeast(1)
        val scale = if (fullWidth > maxDetectWidth) {
            fullWidth.toDouble() / maxDetectWidth
        } else {
            1.0
        }

        val detectSrc = if (scale > 1.0) {
            val smallW = (fullWidth / scale).toInt().coerceAtLeast(1)
            val smallH = (fullHeight / scale).toInt().coerceAtLeast(1)
            Imgproc.resize(grayFull, graySmall, Size(smallW.toDouble(), smallH.toDouble()))
            graySmall
        } else {
            grayFull
        }

        releaseCornerMats()
        idsMat.create(0, 0, CvType.CV_32SC1)
        detector.detectMarkers(detectSrc, cornersBuf, idsMat)

        val seen = HashSet<Int>()
        val result = ArrayList<DetectedMarker>()
        if (!idsMat.empty()) {
            for (i in 0 until idsMat.rows()) {
                val id = idsMat.get(i, 0)[0].toInt()
                val raw = readCorners(cornersBuf[i], scale.toFloat())
                val refined = refineSubPixel(grayFull, raw)
                val smoother = smoothers.getOrPut(id) { CornerSmoother() }
                val smoothed = smoother.observe(refined, timestampSec)
                seen += id
                val (vx, vy) = smoother.velocity()
                result += DetectedMarker(
                    id, smoothed, interpolated = false, velocityX = vx, velocityY = vy,
                    cornerVelocities = smoother.cornerVelocities(),
                )
            }
        }

        val lost = smoothers.keys.filter { it !in seen }
        for (id in lost) {
            val smoother = smoothers[id]
            val held = smoother?.holdOrInterpolate(timestampSec)
            if (smoother != null && held != null) {
                val (vx, vy) = smoother.velocity()
                result += DetectedMarker(
                    id, held, interpolated = true,
                    opacity = smoother.opacityAt(timestampSec), velocityX = vx, velocityY = vy,
                    cornerVelocities = smoother.cornerVelocities(),
                )
            } else {
                smoothers.remove(id)?.reset()
            }
        }
        return result
    }

    fun release() {
        releaseCornerMats()
        graySmall.release()
        idsMat.release()
        smoothers.values.forEach { it.reset() }
        smoothers.clear()
    }

    private fun refineSubPixel(grayFull: Mat, cornersXy: List<Float>): List<Float> {
        val points = Array(4) { i ->
            Point(cornersXy[i * 2].toDouble(), cornersXy[i * 2 + 1].toDouble())
        }
        val mat = MatOfPoint2f(*points)
        return try {
            Imgproc.cornerSubPix(
                grayFull,
                mat,
                Size(5.0, 5.0),
                Size(-1.0, -1.0),
                term,
            )
            val out = mat.toArray()
            List(8) { idx ->
                val p = out[idx / 2]
                if (idx % 2 == 0) p.x.toFloat() else p.y.toFloat()
            }
        } catch (_: Exception) {
            cornersXy
        } finally {
            mat.release()
        }
    }

    private fun readCorners(cornerMat: Mat, scale: Float): List<Float> {
        val out = MutableList(8) { 0f }
        for (i in 0 until 4) {
            val data = when {
                cornerMat.rows() == 1 && cornerMat.cols() >= 4 -> cornerMat.get(0, i)
                cornerMat.cols() == 1 && cornerMat.rows() >= 4 -> cornerMat.get(i, 0)
                else -> cornerMat.get(0, i) ?: cornerMat.get(i, 0)
            } ?: continue
            out[i * 2] = data[0].toFloat() * scale
            out[i * 2 + 1] = data[1].toFloat() * scale
        }
        return out
    }

    private fun releaseCornerMats() {
        for (mat in cornersBuf) {
            mat.release()
        }
        cornersBuf.clear()
    }

    companion object {
        const val DEFAULT_DETECT_WIDTH: Int = 640
    }
}

data class DetectedMarker(
    val id: Int,
    /** 8 floats : x0,y0,x1,y1,x2,y2,x3,y3 en pixels image pleine, déjà lissés. */
    val cornersXy: List<Float>,
    val interpolated: Boolean,
    /** 1 si vu dans cette frame ; décroît vers 0 pendant le hold (fondu de sortie). */
    val opacity: Float = 1f,
    /** Vitesse moyenne des coins (px/s, image pleine) pour le flou de mouvement. */
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    /** Vitesse de chaque coin (8 floats, px/s) ; vide si inconnue. */
    val cornerVelocities: List<Float> = emptyList(),
)
