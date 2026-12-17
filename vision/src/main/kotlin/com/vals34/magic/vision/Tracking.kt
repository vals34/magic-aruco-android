package com.vals34.magic.vision

import java.io.InputStream
import java.io.OutputStream

enum class SampleSource { DETECTED, INTERPOLATED, EXTRAPOLATED }

data class MarkerSample(
    val id: Int,
    val corners: Quad,
    val source: SampleSource,
    /** 0..1 ; sert au fondu quand le marqueur est perdu longtemps. */
    val opacity: Float = 1f,
)

data class FrameTrack(val ptsUs: Long, val markers: List<MarkerSample>)

/** Résultat de l'analyse de la vidéo de base, calculé une fois avant le show. */
data class TrackData(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val frames: List<FrameTrack>,
) {
    /** Frame la plus proche de [ptsUs] (recherche binaire). */
    fun at(ptsUs: Long): FrameTrack? = TODO("W1 vision")

    fun markerIds(): Set<Int> = frames.flatMapTo(sortedSetOf()) { f -> f.markers.map { it.id } }
}

data class MarkerQuality(val id: Int, val detectedRatio: Float, val longestGapMs: Long, val meanSidePx: Float)

data class AnalysisReport(
    val track: TrackData,
    val perMarker: Map<Int, MarkerQuality>,
    /** Messages en français à afficher (marqueur trop petit, trop de flou, etc.). */
    val warnings: List<String>,
)

data class AnalyzerConfig(
    val maxGapMs: Long = 400,
    val smoothing: Float = 0.5f,
)

/**
 * Analyse offline : détection frame par frame puis lissage aller-retour et
 * remplissage des trous (possible car toute la vidéo est connue à l'avance).
 */
class TrackAnalyzer(private val detector: MarkerDetector, private val config: AnalyzerConfig = AnalyzerConfig()) {
    fun analyze(source: FrameSource, onProgress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }): AnalysisReport =
        TODO("W1 vision")
}

/** Sérialisation versionnée de [TrackData] (fichier track.bin à côté de base.mp4). */
object TrackCodec {
    const val VERSION: Int = 1
    fun write(track: TrackData, out: OutputStream): Unit = TODO("W1 vision")
    fun read(input: InputStream): TrackData = TODO("W1 vision")
}
