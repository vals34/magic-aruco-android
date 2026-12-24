package com.vals34.magic.show

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.vision.ArgbImage
import com.vals34.magic.vision.CpuCompositor
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.Pt
import com.vals34.magic.vision.Quad
import com.vals34.magic.vision.SlotPlacement
import com.vals34.magic.vision.TrackData

/**
 * Aperçu instantané du mode solo : extrait une vraie image de la vidéo de base (là où les
 * marqueurs choisis sont le mieux visibles) et applique le compositeur CPU de référence
 * (même « papier imité » par Coons patch + encre en multiply + effacement des marqueurs
 * non utilisés que le shader GL du rendu vidéo).
 */
object SoloPreview {
    /**
     * Instant de la meilleure image d'aperçu : celle qui contient le plus de marqueurs voulus
     * (en cas d'égalité, celle au milieu de la plage), sinon l'image avec le plus de marqueurs vus.
     */
    fun bestFrameTimeUs(track: TrackData, wantedMarkerIds: Set<Int>): Long? {
        if (track.frames.isEmpty()) return null
        fun score(ft: FrameTrack): Int {
            val ids = ft.markers.filter { it.opacity > 0f }.map { it.id }
            return if (wantedMarkerIds.isEmpty()) ids.size else ids.count { it in wantedMarkerIds }
        }
        val maxWanted = track.frames.maxOf(::score)
        val candidates = if (maxWanted > 0) {
            track.frames.filter { score(it) == maxWanted }
        } else {
            val maxAny = track.frames.maxOf { ft -> ft.markers.count { it.opacity > 0f } }
            if (maxAny > 0) track.frames.filter { ft -> ft.markers.count { it.opacity > 0f } == maxAny }
            else track.frames
        }
        return candidates[candidates.size / 2].ptsUs
    }

    /**
     * Applique [prediction] sur une image [frame] (ARGB) en utilisant exactement la même résolution
     * de slots, attribution unique de marqueurs et remplissage papier que [ShowEngine].
     */
    fun compositeFrame(
        frame: ArgbImage,
        frameTrack: FrameTrack,
        trackWidth: Int,
        trackHeight: Int,
        slots: List<SlotConfig>,
        seenMarkers: Set<Int>,
        prediction: Prediction,
        overlayPixels: (ContentType, String) -> ArgbImage,
        eraseUnassigned: Boolean = true,
    ): ArgbImage {
        val resolved = ShowEngine.resolveSlots(slots, prediction)
        val ids = ShowEngine.assignMarkers(resolved.map { it.first }, seenMarkers)
        val assignedLayers = resolved.mapIndexed { i, (cfg, type, value) ->
            CpuCompositor.Layer(cfg.placement().copy(markerId = ids[i]), overlayPixels(type, value))
        }
        val assignedIds = ids.toSet()
        val eraseLayers = if (eraseUnassigned) {
            frameTrack.markers.map { it.id }.distinct().filter { it !in assignedIds }
                .map { CpuCompositor.Layer(SlotPlacement(it), null) }
        } else {
            emptyList()
        }
        val sx = frame.width.toFloat() / trackWidth.coerceAtLeast(1)
        val sy = frame.height.toFloat() / trackHeight.coerceAtLeast(1)
        val scaled = FrameTrack(frameTrack.ptsUs, frameTrack.markers.map { m ->
            val q = m.corners
            fun s(p: Pt) = Pt(p.x * sx, p.y * sy)
            m.copy(corners = Quad(s(q.tl), s(q.tr), s(q.br), s(q.bl)))
        })
        val out = frame.pixels.copyOf()
        CpuCompositor.composite(out, frame.width, frame.height, scaled, assignedLayers + eraseLayers)
        return ArgbImage(frame.width, frame.height, out)
    }

    /** Génère l'aperçu réel sur une frame de [ProjectStore.baseVideo] (null si vidéo/analyse absente). */
    fun renderPreview(
        store: ProjectStore,
        overlays: OverlayFactory,
        prediction: Prediction,
        maxWidth: Int = 720,
    ): Bitmap? = runCatching {
        if (!store.hasBaseVideo()) return null
        val track = store.loadTrack() ?: return null
        val slots = store.loadSlots()
        val resolved = ShowEngine.resolveSlots(slots, prediction)
        val wantedIds = ShowEngine.assignMarkers(resolved.map { it.first }, track.markerIds()).toSet()
        val ptsUs = bestFrameTimeUs(track, wantedIds) ?: return null
        val ft = track.at(ptsUs) ?: return null

        val mmr = MediaMetadataRetriever()
        val raw = try {
            mmr.setDataSource(store.baseVideo.path)
            mmr.getFrameAtTime(ptsUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } finally {
            mmr.release()
        } ?: return null

        val w = minOf(maxWidth, raw.width).coerceAtLeast(1)
        val h = (raw.height * w.toFloat() / raw.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
        val scaledBmp = Bitmap.createScaledBitmap(raw, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        if (scaledBmp !== raw) raw.recycle()

        val px = IntArray(w * h)
        scaledBmp.getPixels(px, 0, w, 0, 0, w, h)
        val composited = compositeFrame(
            frame = ArgbImage(w, h, px),
            frameTrack = ft,
            trackWidth = track.width,
            trackHeight = track.height,
            slots = slots,
            seenMarkers = track.markerIds(),
            prediction = prediction,
            overlayPixels = { type, value ->
                val bmp = when (type) {
                    ContentType.CARD -> overlays.card(value)
                    ContentType.TEXT, ContentType.NUMBER -> overlays.text(value)
                }
                val op = IntArray(bmp.width * bmp.height)
                bmp.getPixels(op, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val img = ArgbImage(bmp.width, bmp.height, op)
                bmp.recycle()
                img
            },
        )
        scaledBmp.setPixels(composited.pixels, 0, w, 0, 0, w, h)
        scaledBmp
    }.getOrNull()
}
