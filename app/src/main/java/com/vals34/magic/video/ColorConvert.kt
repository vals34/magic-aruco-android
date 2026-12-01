package com.vals34.magic.video

/**
 * Conversion YUV ↔ RGB en Kotlin pur, matrice et plage **explicites**.
 *
 * Pourquoi pas `Imgproc.COLOR_YUV2RGBA_I420` ? OpenCV suppose BT.601 « limited ».
 * Or la plupart des vidéos de téléphone en HD sont en BT.709, et certaines
 * (Samsung, Pixel…) en plage pleine. L'overlay blanc virait alors au gris et
 * le rouge d'une carte se décalait. Ici, la matrice suit le MediaFormat du
 * décodeur.
 *
 * Ces fonctions ne travaillent que sur la ROI d'un slot. Le reste de la frame
 * n'est jamais converti : il reste bit à bit identique au décodage, et la
 * conversion plein cadre (le plus gros coût CPU de la 0.5.0) disparaît.
 *
 * Arithmétique en virgule fixe 16 bits, arrondi au plus proche.
 */
class ColorConvert(val matrix: Matrix = Matrix.BT601, val fullRange: Boolean = false) {

    enum class Matrix(val kr: Double, val kb: Double) {
        BT601(0.299, 0.114),
        BT709(0.2126, 0.0722),
        BT2020(0.2627, 0.0593),
    }

    private val yOff = if (fullRange) 0 else 16
    private val yScale = if (fullRange) 255.0 else 219.0
    private val cScale = if (fullRange) 255.0 else 224.0

    // YUV → RGB (Q16)
    private val yMul: Int
    private val rV: Int
    private val gU: Int
    private val gV: Int
    private val bU: Int

    // RGB → YUV (Q16)
    private val yR: Int
    private val yG: Int
    private val yB: Int
    private val uR: Int
    private val uG: Int
    private val uB: Int
    private val vR: Int
    private val vG: Int
    private val vB: Int

    init {
        val kr = matrix.kr
        val kb = matrix.kb
        val kg = 1.0 - kr - kb
        fun q(x: Double) = Math.round(x * ONE).toInt()
        yMul = q(255.0 / yScale)
        val c = 255.0 / cScale
        rV = q(2 * (1 - kr) * c)
        bU = q(2 * (1 - kb) * c)
        gU = q(2 * kb * (1 - kb) / kg * c)
        gV = q(2 * kr * (1 - kr) / kg * c)
        val ys = yScale / 255.0
        yR = q(kr * ys); yG = q(kg * ys); yB = q(kb * ys)
        val cs = cScale / 255.0
        uR = q(-kr / (2 * (1 - kb)) * cs); uG = q(-kg / (2 * (1 - kb)) * cs); uB = q(0.5 * cs)
        vR = q(0.5 * cs); vG = q(-kg / (2 * (1 - kr)) * cs); vB = q(-kb / (2 * (1 - kr)) * cs)
    }

    /** @return 0xRRGGBB. */
    fun yuvToRgb(y: Int, u: Int, v: Int): Int {
        val yy = (y - yOff) * yMul
        val cb = u - 128
        val cr = v - 128
        val r = clamp((yy + rV * cr + HALF) shr 16)
        val g = clamp((yy - gU * cb - gV * cr + HALF) shr 16)
        val b = clamp((yy + bU * cb + HALF) shr 16)
        return (r shl 16) or (g shl 8) or b
    }

    fun rgbToY(r: Int, g: Int, b: Int): Int = clamp(((yR * r + yG * g + yB * b + HALF) shr 16) + yOff)
    fun rgbToU(r: Int, g: Int, b: Int): Int = clamp(((uR * r + uG * g + uB * b + HALF) shr 16) + 128)
    fun rgbToV(r: Int, g: Int, b: Int): Int = clamp(((vR * r + vG * g + vB * b + HALF) shr 16) + 128)

    /**
     * Extrait la ROI (x, y, w, h : **paires**) d'une frame I420 compacte
     * [frameW]×[frameH] vers [rgba] (w·h·4 octets, alpha = 255).
     */
    fun i420RoiToRgba(i420: ByteArray, frameW: Int, frameH: Int, x: Int, y: Int, w: Int, h: Int, rgba: ByteArray) {
        val ySize = frameW * frameH
        val cw = frameW / 2
        val uBase = ySize
        val vBase = ySize + cw * (frameH / 2)
        var o = 0
        for (row in 0 until h) {
            val fy = y + row
            val yRow = fy * frameW
            val cRow = (fy shr 1) * cw
            for (col in 0 until w) {
                val fx = x + col
                val yy = i420[yRow + fx].toInt() and 0xFF
                val ci = cRow + (fx shr 1)
                val rgb = yuvToRgb(yy, i420[uBase + ci].toInt() and 0xFF, i420[vBase + ci].toInt() and 0xFF)
                rgba[o] = (rgb shr 16).toByte()
                rgba[o + 1] = (rgb shr 8).toByte()
                rgba[o + 2] = rgb.toByte()
                rgba[o + 3] = 0xFF.toByte()
                o += 4
            }
        }
    }

    /**
     * Réécrit la ROI dans la frame I420, **uniquement** là où [coverage]
     * (RGBA, alpha en +3, même taille que la ROI) est non nul :
     * - Y pixel par pixel ;
     * - U/V par bloc 2×2, moyenne des 4 pixels, si au moins un pixel du bloc est couvert.
     * Les Y non couverts restent strictement identiques. Sur un bloc partiellement couvert
     * (bord d'overlay), la chroma partagée est inévitablement recalculée (sous-échantillonnage 4:2:0) ;
     * les pixels non couverts y contribuent avec leur couleur d'origine reconstruite.
     */
    fun rgbaToI420Roi(
        rgba: ByteArray,
        coverage: ByteArray,
        i420: ByteArray,
        frameW: Int,
        frameH: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
    ) {
        require(x % 2 == 0 && y % 2 == 0 && w % 2 == 0 && h % 2 == 0) { "ROI paire requise" }
        val ySize = frameW * frameH
        val cw = frameW / 2
        val uBase = ySize
        val vBase = ySize + cw * (frameH / 2)
        for (by in 0 until h step 2) {
            for (bx in 0 until w step 2) {
                var covered = false
                var sr = 0; var sg = 0; var sb = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = ((by + dy) * w + bx + dx) * 4
                    val r = rgba[p].toInt() and 0xFF
                    val g = rgba[p + 1].toInt() and 0xFF
                    val b = rgba[p + 2].toInt() and 0xFF
                    sr += r; sg += g; sb += b
                    if (coverage[p + 3].toInt() != 0) {
                        covered = true
                        i420[(y + by + dy) * frameW + x + bx + dx] = rgbToY(r, g, b).toByte()
                    }
                }
                if (covered) {
                    val ci = ((y + by) shr 1) * cw + ((x + bx) shr 1)
                    val ar = (sr + 2) shr 2; val ag = (sg + 2) shr 2; val ab = (sb + 2) shr 2
                    i420[uBase + ci] = rgbToU(ar, ag, ab).toByte()
                    i420[vBase + ci] = rgbToV(ar, ag, ab).toByte()
                }
            }
        }
    }

    companion object {
        private const val ONE = 65536.0
        private const val HALF = 1 shl 15
        private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

        /**
         * Choix depuis les clés MediaFormat (KEY_COLOR_STANDARD / KEY_COLOR_RANGE).
         * Valeurs : MediaFormat.COLOR_STANDARD_BT709 = 1, BT601_PAL = 2, BT601_NTSC = 4,
         * BT2020 = 6 ; COLOR_RANGE_FULL = 1, LIMITED = 2.
         * Sans info : BT.709 à partir de 720 lignes, sinon BT.601 (convention des lecteurs) ; plage limitée.
         */
        fun fromFormat(standard: Int?, range: Int?, height: Int): ColorConvert {
            val m = when (standard) {
                1 -> Matrix.BT709
                2, 4 -> Matrix.BT601
                6 -> Matrix.BT2020
                else -> if (height >= 720) Matrix.BT709 else Matrix.BT601
            }
            return ColorConvert(m, fullRange = range == 1)
        }
    }
}
