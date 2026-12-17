package com.vals34.magic.vision

import org.opencv.core.Mat
import org.opencv.objdetect.Objdetect

/** Données pour imprimer les marqueurs (PDF dessiné par l'app, PNG par tools/). */
object MarkerSheet {
    /** Marge blanche autour du marqueur, en fraction du côté ; l'overlay la recouvre aussi. */
    const val QUIET_ZONE_RATIO: Float = 0.25f
    val DEFAULT_IDS: List<Int> = listOf(0, 1, 2, 3)

    /** Côté conseillé du marqueur imprimé (hors marge), en mm, pour rester > 40 px filmé à ~1,5 m en 1080p. */
    const val RECOMMENDED_SIDE_MM: Float = 60f

    /**
     * Grille du marqueur (bordure noire comprise), true = noir. Via Objdetect.generateImageMarker
     * (OpenCV) à 1 pixel par bit : pour 6x6, grille 8x8. Nécessite la bibliothèque native chargée.
     */
    fun markerBits(id: Int, dictionary: Int = OpenCvArucoDetector.DICT_6X6_250): Array<BooleanArray> {
        val dict = Objdetect.getPredefinedDictionary(dictionary)
        val n = dict.get_markerSize() + 2
        val img = Mat()
        Objdetect.generateImageMarker(dict, id, n, img, 1)
        val row = ByteArray(n)
        val bits = Array(n) { y ->
            img.get(y, 0, row)
            BooleanArray(n) { x -> (row[x].toInt() and 0xFF) < 128 }
        }
        img.release()
        return bits
    }

    /**
     * Mise en page d'une feuille (unités : mm). Chaque case contient le marqueur centré dans
     * sa marge blanche [QUIET_ZONE_RATIO] ; l'app dessine un trait de coupe fin autour.
     */
    data class Cell(val id: Int, val markerLeftMm: Float, val markerTopMm: Float, val markerSideMm: Float)

    fun layoutA4(ids: List<Int> = DEFAULT_IDS, sideMm: Float = RECOMMENDED_SIDE_MM, pageW: Float = 210f, pageH: Float = 297f): List<Cell> {
        val cellSide = sideMm * (1 + 2 * QUIET_ZONE_RATIO)
        val gap = 10f
        val cols = maxOf(1, ((pageW - 20f + gap) / (cellSide + gap)).toInt())
        val rows = (ids.size + cols - 1) / cols
        val totalW = cols * cellSide + (cols - 1) * gap
        val totalH = rows * cellSide + (rows - 1) * gap
        require(totalH <= pageH - 20f) { "trop de marqueurs pour une page" }
        val x0 = (pageW - totalW) / 2
        val y0 = (pageH - totalH) / 2
        return ids.mapIndexed { i, id ->
            val cx = x0 + (i % cols) * (cellSide + gap)
            val cy = y0 + (i / cols) * (cellSide + gap)
            Cell(id, cx + sideMm * QUIET_ZONE_RATIO, cy + sideMm * QUIET_ZONE_RATIO, sideMm)
        }
    }
}
