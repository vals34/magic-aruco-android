package com.vals34.magic.video

import com.vals34.magic.device.RenderPlan
import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.core.Mat
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Pré-rendu hors ligne, exécuté sur [Dispatchers.Default], annulable.
 *
 * Pipeline visé : MediaExtractor / MediaCodec (décode) → OpenCV (détection
 * réduite, homographie, warp, flou de mouvement) → MediaCodec / Media3
 * Transformer (encode H.264 + remux audio d'origine). Pas de FFmpegKit.
 *
 * Les [Mat] de travail sont alloués une fois et réutilisés frame à frame.
 */
class OfflineRenderer(
    private val tracker: MarkerTracker = MarkerTracker(), // detect width applied per session
    private val overlay: SlotOverlay = SlotOverlay(),
) {
    suspend fun render(
        sourceVideo: File,
        outputVideo: File,
        slots: List<Slot>,
        plan: RenderPlan? = null,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.Default) {
        val ready = Slot.readyForRender(slots)
            ?: return@withContext Result.failure(IllegalArgumentException("slots invalides ou vides"))
        if (!sourceVideo.isFile) {
            return@withContext Result.failure(IllegalArgumentException("vidéo de base introuvable"))
        }

        val detectWidth = plan?.detectMaxWidth ?: MarkerTracker.DEFAULT_DETECT_WIDTH
        val sessionTracker = MarkerTracker(maxDetectWidth = detectWidth)
        val grayFull = Mat()
        try {
            coroutineContext.ensureActive()
            // TODO: sessionTracker remplace [tracker] dans la boucle frame à frame.
            onProgress(0f)
            // TODO: boucle MediaCodec / Media3 :
            //   decode frame → grayFull (réutilisé) → tracker.track(grayFull, tSec)
            //   findHomography + warpPerspective de overlay.render(slot)
            //   applyMotionBlur selon le déplacement des coins
            //   encode + remux audio, onProgress(i / n)
            // Les buffers OpenCV sont déjà prévus ; le décodeur/encodeur reste à brancher.
            coroutineContext.ensureActive()
            onProgress(1f)
            Result.failure(
                UnsupportedOperationException(
                    "pipeline Media3 Transformer / MediaCodec pas encore branché ($ready, $outputVideo, ${grayFull.empty()})",
                ),
            )
        } finally {
            grayFull.release()
            sessionTracker.release()
            tracker.release()
        }
    }
}
