package com.vals34.magic.render

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.vals34.magic.vision.AnalyzerConfig
import com.vals34.magic.vision.FrameSource
import com.vals34.magic.vision.GrayFrame
import com.vals34.magic.vision.MarkerDetector
import com.vals34.magic.vision.MarkerSheet
import com.vals34.magic.vision.OpenCvArucoDetector
import com.vals34.magic.vision.TrackAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import org.opencv.android.OpenCVLoader

/**
 * Analyse de la vidéo de base sur l'appareil : MediaExtractor/MediaCodec → plan Y seulement
 * (Image API, indépendant du format couleur du décodeur) → vision.TrackAnalyzer.
 */
class AndroidBaseVideoAnalyzer(
    private val context: Context,
    private val detectorFactory: () -> MarkerDetector = { OpenCvArucoDetector(allowedIds = MarkerSheet.DEFAULT_IDS.toSet()) },
    private val config: AnalyzerConfig? = null,
) : BaseVideoAnalyzer {
    override fun analyze(source: Uri): Flow<AnalysisProgress> = channelFlow {
        try {
            check(OpenCVLoader.initLocal()) { "OpenCV indisponible" }
            val ctx = currentCoroutineContext()
            MediaCodecFrameSource(context, source).use { frames ->
                // Plan Y en plage limitée (16-235) en général : papier blanc ≈ 226.
                val cfg = config ?: AnalyzerConfig(paperLuma = if (frames.fullRange) 245f else 226f)
                val report = TrackAnalyzer(detectorFactory(), cfg).analyze(
                    frames,
                    onProgress = { trySend(AnalysisProgress.Running(it)) },
                    isCancelled = { !ctx.isActive },
                )
                send(AnalysisProgress.Done(report))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            send(AnalysisProgress.Failed(e))
        }
    }.flowOn(Dispatchers.Default)
}

/** Décode la piste vidéo et renvoie le plan Y (tourné en orientation d'affichage). */
class MediaCodecFrameSource(context: Context, uri: Uri) : FrameSource {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val encodedWidth: Int
    private val encodedHeight: Int
    override val width: Int
    override val height: Int
    override val rotationDegrees: Int
    override val durationUs: Long
    val fullRange: Boolean
    private var inputDone = false
    private var outputDone = false
    private val info = MediaCodec.BufferInfo()

    init {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: throw IllegalArgumentException("pas de piste vidéo")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        encodedWidth = format.getInteger(MediaFormat.KEY_WIDTH)
        encodedHeight = format.getInteger(MediaFormat.KEY_HEIGHT)
        val rot = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
        val norm = ((rot % 360) + 360) % 360
        val swap = norm == 90 || norm == 270
        width = if (swap) encodedHeight else encodedWidth
        height = if (swap) encodedWidth else encodedHeight
        durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        fullRange = format.containsKey(MediaFormat.KEY_COLOR_RANGE) && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
        // Les frames renvoyées sont déjà tournées : l'orientation d'affichage est celle de TrackData.
        rotationDegrees = norm
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()
    }

    override fun nextGray(): Pair<Long, GrayFrame>? {
        while (!outputDone) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val n = extractor.readSampleData(buf, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                if (info.size > 0 || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
                    val image = codec.getOutputImage(outIdx)
                    if (image != null) {
                        val crop = image.cropRect
                        val plane = image.planes[0]
                        val w = crop.width()
                        val h = crop.height()
                        val y = ByteArray(w * h)
                        val buffer = plane.buffer
                        val rs = plane.rowStride
                        val ps = plane.pixelStride
                        for (row in 0 until h) {
                            val base = (row + crop.top) * rs + crop.left * ps
                            if (ps == 1) {
                                buffer.position(base)
                                buffer.get(y, row * w, w)
                            } else {
                                for (x in 0 until w) y[row * w + x] = buffer.get(base + x * ps)
                            }
                        }
                        val pts = info.presentationTimeUs
                        image.close()
                        codec.releaseOutputBuffer(outIdx, false)
                        return pts to GrayRotation.rotate(GrayFrame(w, h, y), rotationDegrees)
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
            }
        }
        return null
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }
}

/** Rotation horaire d'un plan Y (0/90/180/270), pure et testée en JVM. */
object GrayRotation {
    /**
     * Copie par blocs/lignes (au lieu d'un initialisateur par pixel) : sortie identique au pixel près.
     * Propriété : [src] n'est jamais modifié ; la sortie est un nouveau tableau (sauf 0° qui renvoie [src]).
     */
    fun rotate(src: GrayFrame, degrees: Int): GrayFrame {
        val w = src.width
        val h = src.height
        val s = src.data
        val stride = src.rowStride
        return when (((degrees % 360) + 360) % 360) {
            0 -> src
            180 -> {
                val out = ByteArray(w * h)
                for (y in 0 until h) {
                    val srcRow = (h - 1 - y) * stride
                    val dstRow = y * w
                    for (x in 0 until w) out[dstRow + x] = s[srcRow + (w - 1 - x)]
                }
                GrayFrame(w, h, out)
            }
            // 90° horaire : sortie h x w ; out(x, y) = in(y, h - 1 - x)
            90 -> {
                val out = ByteArray(w * h)
                for (sy in 0 until h) {
                    val srcRow = sy * stride
                    val dstCol = h - 1 - sy
                    for (sx in 0 until w) out[sx * h + dstCol] = s[srcRow + sx]
                }
                GrayFrame(h, w, out)
            }
            // 270° horaire : out(x, y) = in(w - 1 - y, x)
            270 -> {
                val out = ByteArray(w * h)
                for (sy in 0 until h) {
                    val srcRow = sy * stride
                    for (sx in 0 until w) out[(w - 1 - sx) * h + sy] = s[srcRow + sx]
                }
                GrayFrame(h, w, out)
            }
            else -> throw IllegalArgumentException("rotation $degrees")
        }
    }
}
