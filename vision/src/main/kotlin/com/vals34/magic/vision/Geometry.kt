package com.vals34.magic.vision

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Point en pixels de l'image (origine en haut à gauche, orientation d'affichage). */
data class Pt(val x: Float, val y: Float)

/** Quadrilatère dans l'ordre ArUco : haut-gauche, haut-droit, bas-droit, bas-gauche. */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    fun points(): List<Pt> = listOf(tl, tr, br, bl)

    /** x0,y0,…,x3,y3 (ordre TL, TR, BR, BL), format de [QuadMath]. */
    fun toXy(): FloatArray = floatArrayOf(tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y)

    fun center(): Pt = Pt((tl.x + tr.x + br.x + bl.x) / 4f, (tl.y + tr.y + br.y + bl.y) / 4f)

    /** Longueur moyenne des 4 côtés, en pixels. */
    fun meanSide(): Float {
        val p = points()
        var s = 0f
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            s += hypot(b.x - a.x, b.y - a.y)
        }
        return s / 4f
    }

    companion object {
        fun fromXy(xy: FloatArray): Quad = Quad(Pt(xy[0], xy[1]), Pt(xy[2], xy[3]), Pt(xy[4], xy[5]), Pt(xy[6], xy[7]))

        /** Rectangle aligné (unités quelconques) dans l'ordre TL, TR, BR, BL. */
        fun rect(left: Float, top: Float, right: Float, bottom: Float): Quad =
            Quad(Pt(left, top), Pt(right, top), Pt(right, bottom), Pt(left, bottom))

        val UNIT: Quad = rect(0f, 0f, 1f, 1f)
    }
}

/** Image 8 bits niveaux de gris (le plan Y d'une frame vidéo suffit). */
class GrayFrame(val width: Int, val height: Int, val data: ByteArray, val rowStride: Int = width) {
    fun at(x: Int, y: Int): Int = data[y * rowStride + x].toInt() and 0xFF
}

/**
 * Homographie 3x3 (row-major, 9 floats).
 * Construite par composition de deux homographies « carré unité → quad » (formule de
 * Heckbert, reprise de l'ancien app/overlay/QuadMath.kt de ce dépôt), calcul en double.
 */
object Homography {
    /** H telle que H * src[i] ~ dst[i]. */
    fun fromQuads(src: Quad, dst: Quad): FloatArray {
        val a = QuadMath.unitSquareToQuad(src.toXy()) ?: throw IllegalArgumentException("quad source dégénéré")
        val b = QuadMath.unitSquareToQuad(dst.toXy()) ?: throw IllegalArgumentException("quad destination dégénéré")
        val m = mul(b, invertD(a))
        return normalize(m).let { d -> FloatArray(9) { d[it].toFloat() } }
    }

    fun apply(h: FloatArray, p: Pt): Pt {
        val w = h[6] * p.x + h[7] * p.y + h[8]
        return Pt((h[0] * p.x + h[1] * p.y + h[2]) / w, (h[3] * p.x + h[4] * p.y + h[5]) / w)
    }

    fun invert(h: FloatArray): FloatArray {
        val d = invertD(DoubleArray(9) { h[it].toDouble() })
        return normalize(d).let { n -> FloatArray(9) { n[it].toFloat() } }
    }

    /** a × b (3x3 row-major). */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = mul(DoubleArray(9) { a[it].toDouble() }, DoubleArray(9) { b[it].toDouble() })
        return FloatArray(9) { r[it].toFloat() }
    }

    internal fun mul(a: DoubleArray, b: DoubleArray): DoubleArray {
        val r = DoubleArray(9)
        for (i in 0 until 3) for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += a[i * 3 + k] * b[k * 3 + j]
            r[i * 3 + j] = s
        }
        return r
    }

    internal fun invertD(m: DoubleArray): DoubleArray {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val A = e * i - f * h
        val B = -(d * i - f * g)
        val C = d * h - e * g
        val det = a * A + b * B + c * C
        require(abs(det) > 1e-15) { "homographie non inversible" }
        val inv = doubleArrayOf(
            A, -(b * i - c * h), b * f - c * e,
            B, a * i - c * g, -(a * f - c * d),
            C, -(a * h - b * g), a * e - b * d,
        )
        return DoubleArray(9) { inv[it] / det }
    }

    private fun normalize(m: DoubleArray): DoubleArray {
        val s = m[8]
        return if (abs(s) > 1e-12) DoubleArray(9) { m[it] / s } else m
    }
}

/**
 * Placement d'un slot dans le plan du marqueur, en unités « côté du marqueur ».
 * [coverMargin] : marge autour du marqueur (zone blanche imprimée comprise) que
 * l'overlay doit recouvrir entièrement pour que le marqueur disparaisse.
 */
data class SlotPlacement(
    val markerId: Int,
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val coverMargin: Float = MarkerSheet.QUIET_ZONE_RATIO,
)

object SlotGeometry {
    /**
     * Débord ajouté à [SlotPlacement.coverMargin] (fraction du côté) pour absorber le flou de
     * bougé, la compression vidéo et la petite erreur de coin restante.
     */
    const val BLEED: Float = 0.06f

    /**
     * Rectangle du slot dans le plan du marqueur (marqueur = carré unité (0,0)–(1,1)).
     * C'est l'union du rectangle demandé (échelle + décalage autour du centre) et du
     * marqueur agrandi de sa marge + [BLEED] : le marqueur ne peut jamais dépasser.
     * Le résultat est carré si le placement est centré.
     */
    fun slotRectInMarkerPlane(placement: SlotPlacement): Quad {
        val m = max(0f, placement.coverMargin) + BLEED
        val half = 0.5f * max(0f, placement.scale)
        val cx = 0.5f + placement.dx
        val cy = 0.5f + placement.dy
        val left = min(-m, cx - half)
        val top = min(-m, cy - half)
        val right = max(1f + m, cx + half)
        val bottom = max(1f + m, cy + half)
        return Quad.rect(left, top, right, bottom)
    }

    /** Quad à remplir par l'overlay ; contient toujours le marqueur + sa marge. */
    fun overlayQuad(marker: Quad, placement: SlotPlacement): Quad {
        val h = Homography.fromQuads(Quad.UNIT, marker)
        val r = slotRectInMarkerPlane(placement)
        return Quad(Homography.apply(h, r.tl), Homography.apply(h, r.tr), Homography.apply(h, r.br), Homography.apply(h, r.bl))
    }

    /**
     * Homographie image → coordonnées de l'overlay (u,v dans [0,1], v vers le bas) :
     * c'est ce qu'utilisent le compositeur CPU et le shader GL.
     */
    fun imageToOverlay(marker: Quad, placement: SlotPlacement): FloatArray =
        Homography.fromQuads(overlayQuad(marker, placement), Quad.UNIT)
}
