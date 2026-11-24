package com.vals34.magic.video

import org.opencv.core.Mat
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Dictionary
import org.opencv.objdetect.Objdetect

/**
 * Détection ArUco image par image, avec lissage temporel des coins.
 *
 * Dictionnaire par défaut : [Objdetect.DICT_6X6_250] (voir ARCHITECTURE.md).
 * [Objdetect.DICT_4X4_50] est l'alternative si les marqueurs sont petits ou très flous.
 *
 * TODO:
 *  - filtre de Kalman (ou EMA) sur les 4 coins de chaque id suivi ;
 *  - interpolation / extrapolation pendant les frames où le marqueur est perdu ;
 *  - estimation du flou de mouvement à partir du déplacement inter-frames ;
 *  - rejet des faux positifs (aire min, consistance temporelle, reprojection).
 */
class MarkerTracker(
    dictionaryId: Int = Objdetect.DICT_6X6_250,
) {
    private val dictionary: Dictionary = Objdetect.getPredefinedDictionary(dictionaryId)
    private val detector: ArucoDetector = ArucoDetector(dictionary, DetectorParameters())

    // TODO: état Kalman / EMA indexé par markerId.
    private val lastCorners: MutableMap<Int, List<Float>> = mutableMapOf()

    fun detect(grayFrame: Mat): List<DetectedMarker> {
        val corners = ArrayList<Mat>()
        val ids = Mat()
        detector.detectMarkers(grayFrame, corners, ids)

        val detected = mutableListOf<DetectedMarker>()
        if (ids.empty()) {
            // TODO: interpoler à partir de lastCorners si le gap est court.
            return detected
        }
        for (i in 0 until ids.rows()) {
            val id = ids.get(i, 0)[0].toInt()
            // TODO: extraire les 4 coins (x, y) depuis corners[i], lisser, stocker.
            detected += DetectedMarker(id = id, cornersXy = emptyList(), interpolated = false)
        }
        return detected
    }

    fun release() {
        // TODO: libérer les Mat réutilisées (pool) si on en ajoute.
    }
}

data class DetectedMarker(
    val id: Int,
    /** 8 floats : x0,y0,x1,y1,x2,y2,x3,y3 en pixels image, déjà lissés si possible. */
    val cornersXy: List<Float>,
    val interpolated: Boolean,
)
