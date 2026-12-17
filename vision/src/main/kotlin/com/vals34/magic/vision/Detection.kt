package com.vals34.magic.vision

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect

data class RawDetection(val id: Int, val corners: Quad)

/** Détecteur sur une frame. Implémentation : [OpenCvArucoDetector] (OpenCV objdetect). */
interface MarkerDetector {
    fun detect(frame: GrayFrame): List<RawDetection>
}

/**
 * Réutilise org.opencv.objdetect.ArucoDetector (OpenCV, Apache-2.0), DICT_6X6_250 par défaut.
 *
 * La bibliothèque native OpenCV doit être chargée par l'appelant (Android :
 * `OpenCVLoader.initLocal()` ; JVM : `nu.pattern.OpenCV.loadLocally()`).
 * Les grandes frames sont réduites à [maxDetectWidth] pour la détection, puis les coins sont
 * affinés (cornerSubPix) sur l'image pleine résolution.
 * [allowedIds] : si non nul, les autres identifiants sont ignorés (faux positifs du décor).
 * Une instance n'est pas thread-safe (buffers réutilisés).
 */
class OpenCvArucoDetector(
    val dictionary: Int = DICT_6X6_250,
    val maxDetectWidth: Int = 1280,
    val allowedIds: Set<Int>? = null,
) : MarkerDetector {
    private val detector: ArucoDetector by lazy {
        val params = DetectorParameters()
        params._cornerRefinementMethod = Objdetect.CORNER_REFINE_SUBPIX
        params._cornerRefinementWinSize = 4
        // Mesuré sur les vraies vidéos (15 s/clip) : fenêtres de seuillage 3..35 pas 6, constante 7 →
        // +16 % de détections sur des marqueurs de 26-32 px (Deadspree pose_input), sans nouvel
        // identifiant faux. errorCorrectionRate 0,8 et polygonalApprox 0,06 rejetés (faux identifiants).
        params.set_adaptiveThreshWinSizeMin(3)
        params.set_adaptiveThreshWinSizeMax(35)
        params.set_adaptiveThreshWinSizeStep(6)
        params.set_adaptiveThreshConstant(7.0)
        ArucoDetector(Objdetect.getPredefinedDictionary(dictionary), params)
    }
    private var full: Mat? = null
    private val small = Mat()

    override fun detect(frame: GrayFrame): List<RawDetection> {
        val img = toMat(frame)
        val scale: Double
        val target: Mat
        if (frame.width > maxDetectWidth) {
            scale = frame.width.toDouble() / maxDetectWidth
            Imgproc.resize(img, small, Size(maxDetectWidth.toDouble(), Math.round(frame.height / scale).toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            target = small
        } else {
            scale = 1.0
            target = img
        }
        val corners = ArrayList<Mat>()
        val ids = Mat()
        detector.detectMarkers(target, corners, ids)
        val out = ArrayList<RawDetection>(corners.size)
        for (i in corners.indices) {
            val id = ids.get(i, 0)[0].toInt()
            val c = corners[i]
            if (allowedIds != null && id !in allowedIds) {
                c.release()
                continue
            }
            val pts = FloatArray(8)
            c.get(0, 0, pts)
            c.release()
            if (scale != 1.0) {
                for (k in 0 until 8) pts[k] = ((pts[k] + 0.5) * scale - 0.5).toFloat()
                refine(img, pts, scale)
            }
            out.add(RawDetection(id, Quad.fromXy(pts)))
        }
        ids.release()
        return out
    }

    private fun refine(img: Mat, pts: FloatArray, scale: Double) {
        val win = (scale * 2.5).coerceIn(3.0, 12.0)
        // Ne pas déborder sur le coin opposé pour les petits marqueurs.
        val side = Quad.fromXy(pts).meanSide()
        val w = minOf(win, side / 6.0).coerceAtLeast(2.0)
        val m = MatOfPoint2f(Point(pts[0].toDouble(), pts[1].toDouble()), Point(pts[2].toDouble(), pts[3].toDouble()), Point(pts[4].toDouble(), pts[5].toDouble()), Point(pts[6].toDouble(), pts[7].toDouble()))
        val inside = (0 until 4).all { k ->
            pts[2 * k] in w.toFloat()..(img.cols() - 1 - w).toFloat() && pts[2 * k + 1] in w.toFloat()..(img.rows() - 1 - w).toFloat()
        }
        if (inside) {
            Imgproc.cornerSubPix(img, m, Size(w, w), Size(-1.0, -1.0), TermCriteria(TermCriteria.EPS + TermCriteria.COUNT, 30, 0.01))
            val r = m.toArray()
            for (k in 0 until 4) {
                pts[2 * k] = r[k].x.toFloat()
                pts[2 * k + 1] = r[k].y.toFloat()
            }
        }
        m.release()
    }

    private fun toMat(frame: GrayFrame): Mat {
        var m = full
        if (m == null || m.cols() != frame.width || m.rows() != frame.height) {
            m?.release()
            m = Mat(frame.height, frame.width, CvType.CV_8UC1)
            full = m
        }
        if (frame.rowStride == frame.width && frame.data.size == frame.width * frame.height) {
            m.put(0, 0, frame.data)
        } else {
            for (y in 0 until frame.height) m.put(y, 0, frame.data, y * frame.rowStride, frame.width)
        }
        return m
    }

    /** Libère les buffers natifs. */
    fun release() {
        full?.release()
        full = null
        small.release()
    }

    companion object {
        /** = org.opencv.objdetect.Objdetect.DICT_6X6_250 */
        const val DICT_6X6_250: Int = 10
    }
}

/** Source de frames (décodage) : Android = MediaCodec (module render), tests JVM = ffmpeg/OpenCV VideoCapture. */
interface FrameSource : AutoCloseable {
    val width: Int
    val height: Int
    /** Rotation d'affichage déjà appliquée aux frames renvoyées (0, 90, 180, 270). */
    val rotationDegrees: Int
    val durationUs: Long

    /** Frame suivante (plan Y) et son pts en µs, ou null en fin de vidéo. */
    fun nextGray(): Pair<Long, GrayFrame>?
}
