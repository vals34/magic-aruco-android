package com.vals34.magic.overlay

import com.vals34.magic.video.ColorConvert
import com.vals34.magic.video.FrameGeometry
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

/**
 * Projette un overlay prémultiplié dans le plan d'un marqueur et le compose
 * **directement dans la frame I420**, limité à la ROI du slot.
 *
 * Par slot et par frame :
 * 1. ROI = rectangle englobant le quad (+ marge de flou), alignée sur 2 px ;
 * 2. warp de l'overlay (homographie 4 points, bilinéaire, bord transparent) :
 *    - mouvement ≈ translation → un warp + noyau directionnel ([MotionBlur.kernel]) ;
 *    - rotation / zoom rapide → moyenne de N warps à des poses sous-frame
 *      réparties sur la fenêtre d'obturation (flou correct en chaque point) ;
 * 3. ROI I420 → RGBA avec la matrice de la vidéo ([ColorConvert]) ;
 * 4. blend prémultiplié ([AlphaBlend]) ;
 * 5. retour en I420 uniquement des pixels couverts par l'overlay.
 *
 * Mat et tableaux réutilisés entre frames ; [release] à la fin. Non thread-safe.
 */
class OverlayCompositor {
    private val overlayMats = HashMap<Int, Mat>()
    private val warped = Mat()
    private val accum = Mat()
    private val kernelMat = Mat()
    private val srcQuad = MatOfPoint2f()
    private val dstQuad = MatOfPoint2f()
    private val pose = FloatArray(8)
    private var roiRgba = ByteArray(0)
    private var srcBytes = ByteArray(0)

    /** Statistique de debug : dernier nombre de poses utilisées (1 = noyau simple). */
    var lastSamples: Int = 0
        private set

    fun load(key: Int, prepared: SlotOverlay.Prepared) {
        overlayMats.remove(key)?.release()
        val mat = Mat(prepared.height, prepared.width, CvType.CV_8UC4)
        mat.put(0, 0, prepared.rgbaPremultiplied)
        overlayMats[key] = mat
    }

    /**
     * @param i420 frame I420 compacte [frameW]×[frameH] (paires), modifiée sur place.
     * @param quadXy quad du slot (TL,TR,BR,BL) en pixels de frame, pose centrale.
     * @param streaks traînée de chaque coin pendant l'obturation (8 floats, px).
     */
    fun draw(
        i420: ByteArray,
        frameW: Int,
        frameH: Int,
        color: ColorConvert,
        key: Int,
        quadXy: FloatArray,
        streaks: FloatArray,
        opacity: Float,
    ) {
        val ov = overlayMats[key] ?: return
        if (opacity <= 0.004f || !FrameGeometry.isUsableQuad(quadXy)) return

        var longest = 0f
        for (c in 0 until 4) longest = max(longest, hypot(streaks[c * 2], streaks[c * 2 + 1]))
        val pad = ceil(longest / 2f).toInt() + 2
        val raw = FrameGeometry.quadBounds(quadXy, frameW, frameH, pad) ?: return
        val roi = FrameGeometry.alignEven(raw, frameW, frameH)
        val rx = roi[0]; val ry = roi[1]; val rw = roi[2]; val rh = roi[3]
        if (rw < 2 || rh < 2) return
        val size = Size(rw.toDouble(), rh.toDouble())
        val w = ov.cols().toDouble()
        val h = ov.rows().toDouble()
        srcQuad.fromArray(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))

        if (MotionBlur.nonTranslationalPx(streaks) >= MotionBlur.ROTATION_THRESHOLD_PX) {
            val n = MotionBlur.subframeSamples(streaks)
            accum.create(rh, rw, CvType.CV_32FC4)
            accum.setTo(Scalar(0.0, 0.0, 0.0, 0.0))
            for (i in 0 until n) {
                MotionBlur.subframeCorners(quadXy, streaks, i, n, pose)
                warpInto(ov, pose, rx, ry, size)
                Core.addWeighted(accum, 1.0, warped, 1.0 / n, 0.0, accum, CvType.CV_32F)
            }
            accum.convertTo(warped, CvType.CV_8U)
            lastSamples = n
        } else {
            warpInto(ov, quadXy, rx, ry, size)
            val (mx, my) = MotionBlur.meanStreak(streaks)
            val kernel = MotionBlur.kernel(mx, my)
            if (kernel != null) {
                kernelMat.create(kernel.size, kernel.size, CvType.CV_32F)
                kernelMat.put(0, 0, kernel.values)
                // Valeurs prémultipliées : couleur et alpha s'étalent ensemble, pas de halo.
                Imgproc.filter2D(warped, warped, -1, kernelMat, Point(-1.0, -1.0), 0.0, Core.BORDER_CONSTANT)
            }
            lastSamples = 1
        }

        val n = rw * rh
        if (roiRgba.size < n * 4) roiRgba = ByteArray(n * 4)
        if (srcBytes.size < n * 4) srcBytes = ByteArray(n * 4)
        warped.get(0, 0, srcBytes)
        color.i420RoiToRgba(i420, frameW, frameH, rx, ry, rw, rh, roiRgba)
        AlphaBlend.blendPremultiplied(roiRgba, srcBytes, n, opacity)
        color.rgbaToI420Roi(roiRgba, srcBytes, i420, frameW, frameH, rx, ry, rw, rh)
    }

    private fun warpInto(ov: Mat, quad: FloatArray, rx: Int, ry: Int, size: Size) {
        dstQuad.fromArray(
            Point((quad[0] - rx).toDouble(), (quad[1] - ry).toDouble()),
            Point((quad[2] - rx).toDouble(), (quad[3] - ry).toDouble()),
            Point((quad[4] - rx).toDouble(), (quad[5] - ry).toDouble()),
            Point((quad[6] - rx).toDouble(), (quad[7] - ry).toDouble()),
        )
        val homography = Imgproc.getPerspectiveTransform(srcQuad, dstQuad)
        try {
            Imgproc.warpPerspective(
                ov, warped, homography, size,
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(0.0, 0.0, 0.0, 0.0),
            )
        } finally {
            homography.release()
        }
    }

    fun release() {
        overlayMats.values.forEach { it.release() }
        overlayMats.clear()
        warped.release()
        accum.release()
        kernelMat.release()
        srcQuad.release()
        dstQuad.release()
        roiRgba = ByteArray(0)
        srcBytes = ByteArray(0)
    }
}
