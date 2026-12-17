package com.vals34.magic.vision

data class RawDetection(val id: Int, val corners: Quad)

/** Détecteur sur une frame. Implémentation : [OpenCvArucoDetector] (OpenCV objdetect). */
interface MarkerDetector {
    fun detect(frame: GrayFrame): List<RawDetection>
}

/** Réutilise org.opencv.objdetect.ArucoDetector (OpenCV, Apache-2.0), DICT_6X6_250 par défaut. */
class OpenCvArucoDetector(
    val dictionary: Int = DICT_6X6_250,
    val maxDetectWidth: Int = 960,
) : MarkerDetector {
    override fun detect(frame: GrayFrame): List<RawDetection> = TODO("W1 vision")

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
