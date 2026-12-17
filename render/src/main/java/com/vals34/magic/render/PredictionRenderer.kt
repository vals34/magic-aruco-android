package com.vals34.magic.render

import android.graphics.Bitmap
import android.net.Uri
import com.vals34.magic.vision.AnalysisReport
import com.vals34.magic.vision.SlotPlacement
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.flow.Flow
import java.io.File

data class SlotOverlaySpec(val placement: SlotPlacement, val bitmap: Bitmap)

data class RenderRequest(
    val source: Uri,
    val track: TrackData,
    val overlays: List<SlotOverlaySpec>,
    val output: File,
    /** Efface aussi les marqueurs présents sans prédiction (v0.7). */
    val eraseUnassigned: Boolean = true,
    /** Dessine les coins suivis (diagnostic d'alignement). */
    val debug: Boolean = false,
)

sealed interface RenderProgress {
    data class Running(val fraction: Float) : RenderProgress
    data class Done(val output: File, val elapsedMs: Long) : RenderProgress
    data class Failed(val error: Throwable) : RenderProgress
}

/** Rendu offline. Principal : [Media3PredictionRenderer]. Secours : rendu CPU (ancien OfflineRenderer). */
interface PredictionRenderer {
    fun render(request: RenderRequest): Flow<RenderProgress>
}

/** Analyse de la vidéo de base sur l'appareil (MediaCodec -> plan Y -> vision.TrackAnalyzer). */
interface BaseVideoAnalyzer {
    fun analyze(source: Uri): Flow<AnalysisProgress>
}

sealed interface AnalysisProgress {
    data class Running(val fraction: Float) : AnalysisProgress
    data class Done(val report: AnalysisReport) : AnalysisProgress
    data class Failed(val error: Throwable) : AnalysisProgress
}

/** Fabrique les images d'overlay (texte manuscrit, carte à jouer CC0, nombre). */
interface OverlayFactory {
    fun text(text: String, style: TextStyle = TextStyle()): Bitmap
    fun card(code: String): Bitmap
}

/** [paperArgb] transparent (défaut v0.7) : pas de fond, le papier vient de la vidéo. */
data class TextStyle(val inkArgb: Int = 0xFF1A1A1A.toInt(), val paperArgb: Int = 0x00000000, val handwriting: Boolean = true)
