package com.vals34.magic.vision

/** Point en pixels de l'image (origine en haut à gauche, orientation d'affichage). */
data class Pt(val x: Float, val y: Float)

/** Quadrilatère dans l'ordre ArUco : haut-gauche, haut-droit, bas-droit, bas-gauche. */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    fun points(): List<Pt> = listOf(tl, tr, br, bl)
}

/** Image 8 bits niveaux de gris (le plan Y d'une frame vidéo suffit). */
class GrayFrame(val width: Int, val height: Int, val data: ByteArray, val rowStride: Int = width)

/** Homographie 3x3 (row-major, 9 floats). */
object Homography {
    /** H telle que H * src[i] ~ dst[i]. */
    fun fromQuads(src: Quad, dst: Quad): FloatArray = TODO("W1 vision")

    fun apply(h: FloatArray, p: Pt): Pt = TODO("W1 vision")

    fun invert(h: FloatArray): FloatArray = TODO("W1 vision")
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
    /** Quad à remplir par l'overlay ; contient toujours le marqueur + sa marge. */
    fun overlayQuad(marker: Quad, placement: SlotPlacement): Quad = TODO("W1 vision")
}
