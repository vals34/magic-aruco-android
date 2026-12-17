package com.vals34.magic.vision

/** Données pour imprimer les marqueurs (PDF dessiné par l'app, PNG par tools/). */
object MarkerSheet {
    /** Marge blanche autour du marqueur, en fraction du côté ; l'overlay la recouvre aussi. */
    const val QUIET_ZONE_RATIO: Float = 0.25f
    val DEFAULT_IDS: List<Int> = listOf(0, 1, 2, 3)

    /** Grille du marqueur (bordure noire comprise), true = noir. Via Objdetect.generateImageMarker. */
    fun markerBits(id: Int, dictionary: Int = OpenCvArucoDetector.DICT_6X6_250): Array<BooleanArray> = TODO("W1 vision")
}
