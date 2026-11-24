package com.vals34.magic.video

import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotOverlay
import java.io.File

/**
 * Pré-rendu hors ligne : pour chaque frame de la vidéo de base, détecte les
 * marqueurs, calcule l'homographie, projette l'overlay du slot
 * ([org.opencv.imgproc.Imgproc.warpPerspective]), applique un flou de mouvement
 * si besoin, puis ré-encode la vidéo.
 *
 * L'encodage peut passer par le fork FFmpegKit maintenu ou, de préférence à
 * terme, par MediaCodec / Media3 Transformer (voir ARCHITECTURE.md).
 *
 * TODO: pipeline complet (MediaExtractor → OpenCV → encodeur), barre de progression,
 * cache si la prédiction et la vidéo de base n'ont pas changé.
 */
class OfflineRenderer(
    private val tracker: MarkerTracker = MarkerTracker(),
    private val overlay: SlotOverlay = SlotOverlay(),
) {
    suspend fun render(
        sourceVideo: File,
        outputVideo: File,
        slots: List<Slot>,
        onProgress: (Float) -> Unit = {},
    ): File {
        require(slots.size <= Slot.MAX_SLOTS) { "au plus ${Slot.MAX_SLOTS} slots" }
        require(slots.all { it.isFilled }) { "tous les slots utilisés doivent être remplis" }

        // TODO: décoder frame à frame, détecter, findHomography, warpPerspective,
        // mixer l'audio d'origine, encoder H.264/AAC.
        onProgress(0f)
        throw NotImplementedError("Pré-rendu offline non implémenté (squelette).")
    }
}
