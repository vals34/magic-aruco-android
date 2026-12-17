package com.vals34.magic.vision

import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Suivi d'un marqueur d'une image à la suivante quand la détection ArUco échoue
 * (flou de bougé, angle rasant, marqueur coupé par le bord) mais qu'il reste visible.
 */
interface GapTracker {
    /** Position de [quad] (dans [prev]) dans [cur], ou null si le suivi n'est pas fiable. */
    fun track(prev: GrayFrame, cur: GrayFrame, quad: Quad): Quad?
}

/**
 * Suivi par flux optique, entièrement avec OpenCV (Apache-2.0) : points Shi-Tomasi
 * (goodFeaturesToTrack) dans le marqueur et sa marge, Lucas-Kanade pyramidal aller-retour
 * (calcOpticalFlowPyrLK, rejet si l'aller-retour dépasse [maxFbErrorPx]), homographie RANSAC
 * (findHomography). Même méthode que la vérité terrain du kit de test.
 * Calcul sur une image réduite à [maxWidth] de large. Non thread-safe.
 */
class OpenCvGapTracker(private val maxWidth: Int = 960, private val maxFbErrorPx: Double = 1.0) : GapTracker {
    private var prevKey: GrayFrame? = null
    private var curKey: GrayFrame? = null
    private var prevMat = Mat()
    private var curMat = Mat()

    override fun track(prev: GrayFrame, cur: GrayFrame, quad: Quad): Quad? {
        val s = if (cur.width > maxWidth) maxWidth.toDouble() / cur.width else 1.0
        val a = mat(prev, s, true)
        val b = mat(cur, s, false)
        val sq = quad.points().map { Point(it.x * s, it.y * s) }
        val side = quad.meanSide() * s
        if (side < 8) return null

        // Zone : marqueur + 15 % (bord extérieur noir/blanc, très texturé).
        val h = Homography.fromQuads(Quad.UNIT, Quad.fromXy(FloatArray(8) { i -> (if (i % 2 == 0) sq[i / 2].x else sq[i / 2].y).toFloat() }))
        val zone = listOf(Pt(-0.15f, -0.15f), Pt(1.15f, -0.15f), Pt(1.15f, 1.15f), Pt(-0.15f, 1.15f)).map { Homography.apply(h, it) }
        val mask = Mat.zeros(a.rows(), a.cols(), CvType.CV_8UC1)
        Imgproc.fillConvexPoly(mask, MatOfPoint(*zone.map { Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray()), Scalar(255.0))
        val feats = MatOfPoint()
        Imgproc.goodFeaturesToTrack(a, feats, 80, 0.01, maxOf(3.0, side / 15), mask)
        mask.release()
        val p0List = feats.toList().map { Point(it.x, it.y) } + sq.filter { it.x >= 0 && it.y >= 0 && it.x < a.cols() && it.y < a.rows() }
        feats.release()
        if (p0List.size < 8) return null
        val p0 = MatOfPoint2f(*p0List.toTypedArray())
        val p1 = MatOfPoint2f()
        val back = MatOfPoint2f()
        val st1 = MatOfByte()
        val st2 = MatOfByte()
        val err1 = MatOfFloat()
        val err2 = MatOfFloat()
        val win = Size(21.0, 21.0)
        val crit = TermCriteria(TermCriteria.COUNT + TermCriteria.EPS, 30, 0.01)
        try {
            Video.calcOpticalFlowPyrLK(a, b, p0, p1, st1, err1, win, 3, crit)
            Video.calcOpticalFlowPyrLK(b, a, p1, back, st2, err2, win, 3, crit)
            val q0 = p0.toArray()
            val q1 = p1.toArray()
            val qb = back.toArray()
            val s1 = st1.toArray()
            val s2 = st2.toArray()
            val src = ArrayList<Point>()
            val dst = ArrayList<Point>()
            for (i in q0.indices) {
                if (s1[i].toInt() == 0 || s2[i].toInt() == 0) continue
                if (hypot(q0[i].x - qb[i].x, q0[i].y - qb[i].y) > maxFbErrorPx) continue
                src += q0[i]
                dst += q1[i]
            }
            if (src.size < 8) return null
            val hm = Calib3d.findHomography(MatOfPoint2f(*src.toTypedArray()), MatOfPoint2f(*dst.toTypedArray()), Calib3d.RANSAC, 2.0)
            if (hm.empty()) return null
            val m = DoubleArray(9)
            hm.get(0, 0, m)
            hm.release()
            val out = sq.map { p ->
                val w = m[6] * p.x + m[7] * p.y + m[8]
                if (abs(w) < 1e-9) return null
                Pt(((m[0] * p.x + m[1] * p.y + m[2]) / w / s).toFloat(), ((m[3] * p.x + m[4] * p.y + m[5]) / w / s).toFloat())
            }
            val q = Quad(out[0], out[1], out[2], out[3])
            val ratio = q.meanSide() / quad.meanSide()
            if (ratio !in 0.75f..1.33f || !isConvex(q)) return null
            return q
        } finally {
            p0.release(); p1.release(); back.release(); st1.release(); st2.release(); err1.release(); err2.release()
        }
    }

    private fun mat(f: GrayFrame, s: Double, isPrev: Boolean): Mat {
        // Réutilise la conversion si la même frame revient (plusieurs marqueurs, ou cur devenu prev).
        if (isPrev && prevKey === f) return prevMat
        if (!isPrev && curKey === f) return curMat
        if (isPrev && curKey === f) {
            val t = prevMat; prevMat = curMat; curMat = t
            prevKey = f; curKey = null
            return prevMat
        }
        val full = Mat(f.height, f.width, CvType.CV_8UC1)
        if (f.rowStride == f.width && f.data.size == f.width * f.height) full.put(0, 0, f.data)
        else for (y in 0 until f.height) full.put(y, 0, f.data, y * f.rowStride, f.width)
        val target = if (isPrev) prevMat else curMat
        if (s < 1.0) {
            Imgproc.resize(full, target, Size(Math.round(f.width * s).toDouble(), Math.round(f.height * s).toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            full.release()
        } else {
            full.copyTo(target)
            full.release()
        }
        if (isPrev) prevKey = f else curKey = f
        return target
    }

    private fun isConvex(q: Quad): Boolean {
        val p = q.points()
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            val sg = if (cross > 0) 1 else -1
            if (sign == 0) sign = sg else if (sg != sign) return false
        }
        return true
    }

    fun release() {
        prevMat.release(); curMat.release()
        prevKey = null; curKey = null
    }
}
