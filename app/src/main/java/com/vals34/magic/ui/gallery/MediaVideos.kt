package com.vals34.magic.ui.gallery

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.vision.CpuCompositor
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.Pt
import com.vals34.magic.vision.Quad
import com.vals34.magic.vision.SlotPlacement
import com.vals34.magic.vision.TrackData
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Une vidéo de la galerie : vraie vidéo du téléphone (MediaStore) ou la vidéo du tour ([trick]). */
data class VideoItem(
    val key: String,
    val uri: Uri?,
    val name: String,
    val dateMs: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val folder: String,
    val trick: Boolean = false,
)

/**
 * Logique pure de la galerie (testée en JVM) : la vidéo du tour est insérée en 3e position,
 * datée entre la 2e et la 3e vraie vidéo, et nommée comme ses voisines (VID_…, PXL_…).
 */
object GalleryLogic {
    const val TRICK_POSITION: Int = 2
    private val stamp = Regex("^([A-Za-z]+_?)(\\d{8})_(\\d{6})(\\d*)(.*)\\.([A-Za-z0-9]+)$")

    /** Liste triée du plus récent au plus ancien, avec [trick] à l'index [TRICK_POSITION] (ou à la fin). */
    fun withTrick(real: List<VideoItem>, trick: VideoItem?): List<VideoItem> {
        val sorted = real.sortedByDescending { it.dateMs }
        if (trick == null) return sorted
        val at = minOf(TRICK_POSITION, sorted.size)
        return sorted.take(at) + trick + sorted.drop(at)
    }

    /** Date crédible : entre la 2e et la 3e vidéo réelle (les plus récentes d'abord). */
    fun trickDate(real: List<VideoItem>, fallbackMs: Long): Long {
        val s = real.sortedByDescending { it.dateMs }
        return when {
            s.size >= 3 -> s[2].dateMs + (s[1].dateMs - s[2].dateMs) / 2
            s.size == 2 -> s[1].dateMs - 47 * 60_000L
            s.size == 1 -> s[0].dateMs - 3 * 3_600_000L
            else -> fallbackMs
        }
    }

    /** Nom au même format que la voisine (ex. VID_20261214_183012.mp4, PXL_20261214_183012345.mp4). */
    fun trickName(real: List<VideoItem>, dateMs: Long): String {
        val s = real.sortedByDescending { it.dateMs }
        val model = (s.getOrNull(1) ?: s.getOrNull(0))?.name
        val m = model?.let { stamp.matchEntire(it) }
        val d = Date(dateMs)
        val day = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(d)
        val time = SimpleDateFormat("HHmmss", Locale.ROOT).format(d)
        if (m == null) return "VID_" + day + "_" + time + ".mp4"
        val (prefix, _, _, millis, rest, ext) = m.destructured
        val ms = if (millis.isEmpty()) "" else (dateMs % 1000).toString().padStart(3, '0').take(millis.length).padEnd(millis.length, '0')
        // Suffixe libre (ex. « .TS ») gardé seulement s'il ne contient pas de chiffres identifiants.
        val tail = if (rest.any { it.isDigit() }) "" else rest
        return prefix + day + "_" + time + ms + tail + "." + ext
    }

    fun formatDuration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    fun resolutionLabel(w: Int, h: Int): String {
        val p = minOf(w, h)
        return when {
            p <= 0 -> ""
            p >= 2160 -> "4K"
            p >= 1080 -> "1080p"
            p >= 720 -> "720p"
            p >= 480 -> "480p"
            else -> p.toString() + "p"
        }
    }
}

/** Lecture des vraies vidéos du téléphone (DCIM/Camera, Movies, WhatsApp…) via MediaStore. */
object MediaVideos {
    fun query(context: Context, limit: Int = 300): List<VideoItem> {
        val uri = if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols = buildList {
            add(MediaStore.Video.Media._ID); add(MediaStore.Video.Media.DISPLAY_NAME); add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DATE_TAKEN); add(MediaStore.Video.Media.DURATION); add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT); add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= 29) add(MediaStore.Video.Media.RELATIVE_PATH) else @Suppress("DEPRECATION") add(MediaStore.Video.Media.DATA)
        }.toTypedArray()
        val out = ArrayList<VideoItem>()
        runCatching {
            context.contentResolver.query(uri, cols, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getLong(0)
                    val taken = c.getLong(3)
                    val date = if (taken > 0) taken else c.getLong(2) * 1000
                    val path = c.getString(8).orEmpty()
                    val folder = if (Build.VERSION.SDK_INT >= 29) path.trimEnd('/') else File(path).parent?.substringAfter("/0/").orEmpty()
                    out += VideoItem(
                        key = "ms:" + id, uri = ContentUris.withAppendedId(uri, id), name = c.getString(1).orEmpty(),
                        dateMs = date, durationMs = c.getLong(4), width = c.getInt(5), height = c.getInt(6),
                        folder = folder.ifEmpty { c.getString(7).orEmpty() },
                    )
                }
            }
        }
        return out
    }

    fun thumbnail(context: Context, item: VideoItem): Bitmap? = runCatching {
        val u = item.uri ?: return null
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(u, Size(384, 216), null)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, ContentUris.parseId(u), MediaStore.Video.Thumbnails.MINI_KIND, null)
        }
    }.getOrNull()
}

/**
 * Vidéo du tour présentée comme une vidéo ordinaire : jamais ajoutée au MediaStore (fichier privé
 * de l'appli). Miniature = une vraie image de la vidéo de base, de préférence sans marqueur visible,
 * sinon avec les marqueurs effacés (même « papier imité » que le rendu, compositeur CPU).
 */
object TrickVideo {
    fun item(store: ProjectStore, track: TrackData, real: List<VideoItem>): VideoItem {
        val date = GalleryLogic.trickDate(real, store.baseVideo.lastModified())
        val dur = if (track.frames.size > 1) (track.frames.last().ptsUs - track.frames.first().ptsUs) / 1000 else 0L
        return VideoItem(
            key = "trick", uri = null, name = GalleryLogic.trickName(real, date), dateMs = date, durationMs = dur,
            width = track.width, height = track.height, folder = "DCIM/Camera", trick = true,
        )
    }

    /** Instant de la miniature : première image (dans les 3 premières secondes) sans aucun marqueur, sinon 1 s. */
    fun thumbTimeUs(track: TrackData): Long {
        val start = track.frames.firstOrNull()?.ptsUs ?: 0L
        val clean = track.frames.firstOrNull { it.ptsUs - start <= 3_000_000 && it.markers.isEmpty() }
        return clean?.ptsUs ?: (start + 1_000_000).coerceAtMost(track.frames.lastOrNull()?.ptsUs ?: 0L)
    }

    fun thumbnail(store: ProjectStore, track: TrackData): Bitmap? = runCatching {
        val cache = File(store.dir, "thumb-" + store.baseVideo.lastModified() + ".png")
        if (cache.isFile) return android.graphics.BitmapFactory.decodeFile(cache.path)
        val t = thumbTimeUs(track)
        val mmr = MediaMetadataRetriever()
        val frame = try {
            mmr.setDataSource(store.baseVideo.path)
            mmr.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST)
        } finally {
            mmr.release()
        } ?: return null
        val w = 384
        val h = (frame.height * w.toFloat() / frame.width).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(frame, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        if (small !== frame) frame.recycle()
        val ft = track.at(t)
        if (ft != null && ft.markers.isNotEmpty()) {
            val sx = w.toFloat() / track.width
            val sy = h.toFloat() / track.height
            val scaled = FrameTrack(ft.ptsUs, ft.markers.map { m ->
                val q = m.corners
                fun s(p: Pt) = Pt(p.x * sx, p.y * sy)
                m.copy(corners = Quad(s(q.tl), s(q.tr), s(q.br), s(q.bl)))
            })
            val px = IntArray(w * h)
            small.getPixels(px, 0, w, 0, 0, w, h)
            CpuCompositor.composite(px, w, h, scaled, scaled.markers.map { CpuCompositor.Layer(SlotPlacement(it.id), null) })
            small.setPixels(px, 0, w, 0, 0, w, h)
        }
        runCatching {
            store.dir.listFiles { f -> f.name.startsWith("thumb-") }?.forEach { it.delete() }
            cache.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        small
    }.getOrNull()
}
