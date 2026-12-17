package com.vals34.magic.render

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Media3 Transformer (Apache-2.0) + effet GL [TrackOverlayEffect] qui projette
 * jusqu'à 4 overlays par homographie, frame par frame, d'après TrackData.
 * Aucun décodage/encodage manuel : Transformer gère formats couleur, rotation, HDR (tone-mapping
 * OpenGL vers SDR) et recopie l'audio tel quel.
 */
@OptIn(UnstableApi::class)
class Media3PredictionRenderer(private val context: Context) : PredictionRenderer {
    override fun render(request: RenderRequest): Flow<RenderProgress> = callbackFlow {
        val started = SystemClock.elapsedRealtime()
        request.output.parentFile?.mkdirs()
        request.output.delete()
        val item = EditedMediaItem.Builder(MediaItem.fromUri(request.source))
            .setEffects(Effects(emptyList(), listOf(TrackOverlayEffect(request.track, request.overlays, request.eraseUnassigned, request.debug))))
            .build()
        @Suppress("DEPRECATION") // Builder(Set<trackType>) exige de connaître les pistes à l'avance.
        val sequence = EditedMediaItemSequence.Builder(item).build()
        val composition = Composition.Builder(sequence)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                trySend(RenderProgress.Done(request.output, SystemClock.elapsedRealtime() - started))
                channel.close()
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                trySend(RenderProgress.Failed(exportException))
                channel.close()
            }
        }
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(listener)
            .build()
        transformer.start(composition, request.output.absolutePath)
        trySend(RenderProgress.Running(0f))
        val poller = launch {
            val holder = ProgressHolder()
            while (isActive) {
                delay(250)
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    trySend(RenderProgress.Running(holder.progress / 100f))
                }
            }
        }
        awaitClose {
            poller.cancel()
            // Exécuté sur le thread principal (flowOn) ; sans effet si l'export est terminé.
            transformer.cancel()
        }
    }.flowOn(Dispatchers.Main)
}
