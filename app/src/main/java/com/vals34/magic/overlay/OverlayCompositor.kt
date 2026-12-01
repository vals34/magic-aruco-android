package com.vals34.magic.overlay

import com.vals34.magic.video.FrameGeometry
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Projette un overlay prémultiplié dans le plan d'un marqueur et le compose
 * sur la frame RGBA.
 *
 * Étapes par slot et par frame (tout limité à la ROI englobant le quad) :
 * 1. homographie overlay → coins du marqueur (`getPerspectiveTransform`, 4 points exacts) ;
 * 2. `warpPerspective` bilinéaire, bord transparent ;
 * 3. flou de mouvement directionnel ([MotionBlur]) sur l'overlay warpé ;
 * 4. blend prémultiplié ([AlphaBlend]) avec fondu d'opacité.
 *
 * Tous les Mat / tableaux sont réutilisés entre frames ; appeler [release] à la fin.
 * Non thread-safe : une instance par pipeline.
 */
class OverlayCompositor {
    private val overlayMats = HashMap<Int, Mat>()
    private val warped = Mat()
    private val roiCopy = Mat()
    private val kernelMat = Mat()
    private val srcQuad = MatOfPoint2f()
    private val dstQuad = MatOfPoint2f()
    private var dstBytes = ByteArray(0)
    private var srcBytes = ByteArray(0)

    /** Charge (une fois) les pixels d'un overlay sous la clé [key]. */
    fun load(key: Int, prepared: SlotOverlay.Prepared) {
        overlayMats.remove(key)?.release()
        val mat = Mat(prepared.height, prepared.width, CvType.CV_8UC4)
        mat.put(0, 0, prepared.rgbaPremultiplied)
        overlayMats[key] = mat
    }

    /**
     * @param frame RGBA CV_8UC4 continu, modifié sur place.
     * @param cornersXy 8 floats TL,TR,BR,BL en pixels de [frame].
     * @param blurDx/blurDy traînée de flou en pixels de [frame].
     */
    fun draw(frame: Mat, key: Int, cornersXy: FloatArray, opacity: Float, blurDx: Float, blurDy: Float) {
        val ov = overlayMats[key] ?: return
        if (opacity <= 0.004f || !FrameGeometry.isUsableQuad(cornersXy)) return
        val kernel = MotionBlur.kernel(blurDx, blurDy)
        val pad = ceil(hypot(blurDx, blurDy) / 2f).toInt() + 2
        val roi = FrameGeometry.quadBounds(cornersXy, frame.cols(), frame.rows(), pad) ?: return
        val (rx, ry, rw, rh) = roi.toList()

        val w = ov.cols().toDouble()
        val h = ov.rows().toDouble()
        srcQuad.fromArray(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
        dstQuad.fromArray(
            Point((cornersXy[0] - rx).toDouble(), (cornersXy[1] - ry).toDouble()),
            Point((cornersXy[2] - rx).toDouble(), (cornersXy[3] - ry).toDouble()),
            Point((cornersXy[4] - rx).toDouble(), (cornersXy[5] - ry).toDouble()),
            Point((cornersXy[6] - rx).toDouble(), (cornersXy[7] - ry).toDouble()),
        )
        val homography = Imgproc.getPerspectiveTransform(srcQuad, dstQuad)
        try {
            Imgproc.warpPerspective(
                ov, warped, homography, Size(rw.toDouble(), rh.toDouble()),
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(0.0, 0.0, 0.0, 0.0),
            )
        } finally {
            homography.release()
        }

        if (kernel != null) {
            kernelMat.create(kernel.size, kernel.size, CvType.CV_32F)
            kernelMat.put(0, 0, kernel.values)
            // Le flou sur des valeurs prémultipliées étale couleur et alpha ensemble : pas de halo.
            Imgproc.filter2D(warped, warped, -1, kernelMat, Point(-1.0, -1.0), 0.0, Core.BORDER_CONSTANT)
        }

        val n = rw * rh
        if (dstBytes.size < n * 4) dstBytes = ByteArray(n * 4)
        if (srcBytes.size < n * 4) srcBytes = ByteArray(n * 4)
        val sub = frame.submat(Rect(rx, ry, rw, rh))
        try {
            sub.copyTo(roiCopy) // copie continue : get/put en un bloc
            roiCopy.get(0, 0, dstBytes)
            warped.get(0, 0, srcBytes)
            AlphaBlend.blendPremultiplied(dstBytes, srcBytes, n, opacity)
            roiCopy.put(0, 0, dstBytes)
            roiCopy.copyTo(sub)
        } finally {
            sub.release()
        }
    }

    fun release() {
        overlayMats.values.forEach { it.release() }
        overlayMats.clear()
        warped.release()
        roiCopy.release()
        kernelMat.release()
        srcQuad.release()
        dstQuad.release()
        dstBytes = ByteArray(0)
        srcBytes = ByteArray(0)
    }
}
