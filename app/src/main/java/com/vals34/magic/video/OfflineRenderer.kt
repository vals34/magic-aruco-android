package com.vals34.magic.video

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.vals34.magic.device.RenderPlan
import com.vals34.magic.overlay.MotionBlur
import com.vals34.magic.overlay.OverlayCompositor
import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.nio.ByteBuffer

/**
 * Pré-rendu hors ligne :
 *
 * ```
 * MediaExtractor ─▶ décodeur (ByteBuffer, Image YUV_420_888)
 *     ─▶ I420 compact (strides gérés, NV12/NV21/I420)          [YuvConverter]
 *     ─▶ Y = niveaux de gris ─▶ ArUco + One Euro + hold         [MarkerTracker]
 *     ─▶ RGBA ─▶ resize ─▶ warp + flou + blend prémultiplié     [OverlayCompositor]
 *     ─▶ I420 ─▶ encodeur H.264 (Image d'entrée, ou buffer NV12/I420)
 *     ─▶ MediaMuxer (MP4) ◀─ piste audio recopiée telle quelle (AAC/Opus)
 * ```
 *
 * Choix : entrée encodeur en ByteBuffer/Image plutôt qu'en Surface. Pas d'EGL
 * à maintenir, comportement identique sur tous les appareils, et le coût de
 * copie est négligeable devant ArUco + warp à 720p/1080p.
 *
 * Robustesse : annulation coopérative à chaque itération, contre-pression
 * (l'encodeur est vidé tant qu'il n'a pas de buffer d'entrée libre), watchdog
 * de blocage codec, écriture dans un fichier `.part` renommé seulement en cas
 * de succès, OOM converti en échec propre.
 */
class OfflineRenderer(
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
        val ctx = coroutineContext
        val partial = File(outputVideo.absolutePath + ".part")
        partial.delete()
        val throttle = ProgressThrottle()
        val emit: (Float) -> Unit = { p -> throttle.offer(p)?.let(onProgress) }
        try {
            emit(0.01f)
            Pipeline(sourceVideo, partial, ready, plan, overlay, { ctx.ensureActive() }, emit).use { it.run() }
            if (outputVideo.exists() && !outputVideo.delete()) error("impossible de remplacer ${outputVideo.name}")
            if (!partial.renameTo(outputVideo)) error("impossible de finaliser ${outputVideo.name}")
            onProgress(1f)
            Result.success(outputVideo)
        } catch (e: CancellationException) {
            partial.delete()
            throw e
        } catch (e: OutOfMemoryError) {
            partial.delete()
            Log.e(TAG, "OOM pendant le rendu", e)
            Result.failure(IllegalStateException("mémoire insuffisante : baisser la résolution", e))
        } catch (e: Exception) {
            partial.delete()
            Log.e(TAG, "Offline render failed", e)
            val message = when (e) {
                is MediaCodec.CodecException -> "erreur codec (${e.diagnosticInfo})"
                else -> e.message ?: e.javaClass.simpleName
            }
            Result.failure(IllegalStateException(message, e))
        }
    }

    /**
     * Un rendu = une instance. Possède tous les codecs, Mat et buffers ;
     * [close] libère tout, quel que soit le point de sortie.
     */
    private class Pipeline(
        private val source: File,
        private val output: File,
        private val slots: List<Slot>,
        private val plan: RenderPlan?,
        private val overlay: SlotOverlay,
        private val checkActive: () -> Unit,
        private val onProgress: (Float) -> Unit,
    ) : AutoCloseable {
        private val videoExtractor = MediaExtractor()
        private var audioExtractor: MediaExtractor? = null
        private var decoder: MediaCodec? = null
        private var encoder: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var tracker: MarkerTracker? = null
        private val compositor = OverlayCompositor()

        // État muxer
        private var muxVideoTrack = -1
        private var muxAudioTrack = -1
        private var muxStarted = false
        private var muxStopped = false
        private var audioDone = true
        private var audioBuffer: ByteBuffer? = null
        private val audioInfo = MediaCodec.BufferInfo()

        // Géométrie / timing
        private var durationUs = 0L
        private var outWidth = 0
        private var outHeight = 0
        private var targetFps = 30f
        private val pts = MonotonicPts()
        private lateinit var decimator: FrameDecimator

        // Format de sortie décodeur (pour le chemin buffer legacy)
        private var decColorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
        private var decStride = 0
        private var decSliceHeight = 0
        private var decCropLeft = 0
        private var decCropTop = 0
        private var decWidth = 0
        private var decHeight = 0

        // Buffers réutilisés (alloués à la première frame / au changement de taille)
        private var frameW = 0
        private var frameH = 0
        private var i420In = ByteArray(0)
        private var i420Out = ByteArray(0)
        private var rowScratch = ByteArray(0)
        private val yuvIn = Mat()
        private var gray: Mat? = null
        private val rgbaSrc = Mat()
        private val rgbaOut = Mat()
        private val yuvOut = Mat()
        private val cornerBuf = FloatArray(8)

        // Boucle
        private var decoderInputDone = false
        private var decoderOutputDone = false
        private var encoderEosQueued = false
        private var encoderDone = false
        private var framesEncoded = 0
        private var lastActivityMs = SystemClock.elapsedRealtime()
        private val decInfo = MediaCodec.BufferInfo()
        private val encInfo = MediaCodec.BufferInfo()

        fun run() {
            setup()
            while (!encoderDone) {
                checkActive()
                if (!decoderInputDone) feedDecoder()
                if (!decoderOutputDone) {
                    drainDecoder()
                } else if (!encoderEosQueued) {
                    queueEncoderEos()
                }
                drainEncoder(0L)
                watchdog()
            }
            check(framesEncoded > 0 && muxStarted) { "aucune frame encodée" }
            pumpAudio(Long.MAX_VALUE)
            muxer!!.stop()
            muxStopped = true
        }

        private fun setup() {
            videoExtractor.setDataSource(source.absolutePath)
            var videoIndex = -1
            var audioIndex = -1
            for (i in 0 until videoExtractor.trackCount) {
                val mime = videoExtractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoIndex < 0) videoIndex = i
                if (mime.startsWith("audio/") && audioIndex < 0) audioIndex = i
            }
            require(videoIndex >= 0) { "pas de piste vidéo" }
            val videoFormat = videoExtractor.getTrackFormat(videoIndex)
            videoExtractor.selectTrack(videoIndex)

            val srcW = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
            val srcH = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
            require(srcW >= 16 && srcH >= 16) { "résolution source invalide ${srcW}x$srcH" }
            val srcFps = frameRateOf(videoFormat)
            durationUs = if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) videoFormat.getLong(MediaFormat.KEY_DURATION) else 0L
            val rotation = if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                FrameGeometry.normalizeRotation(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            } else {
                0
            }
            val (w, h) = FrameGeometry.fitOutput(srcW, srcH, plan?.outputWidth, plan?.outputHeight)
            outWidth = w
            outHeight = h
            targetFps = plan?.frameRate?.toFloat()?.coerceAtMost(srcFps) ?: srcFps
            decimator = FrameDecimator(srcFps, targetFps)
            tracker = MarkerTracker(maxDetectWidth = plan?.detectMaxWidth ?: MarkerTracker.DEFAULT_DETECT_WIDTH)

            // Overlays rendus une seule fois, réutilisés à chaque frame.
            for (slot in slots) overlay.prepare(slot)?.let { compositor.load(slot.markerId, it) }

            // Décodeur : sortie ByteBuffer en YUV flexible → getOutputImage().
            val mime = videoFormat.getString(MediaFormat.KEY_MIME)!!
            // (le constructeur de copie MediaFormat(MediaFormat) n'existe qu'en API 29 : on modifie le format piste)
            videoFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            decoder = MediaCodec.createDecoderByType(mime).also {
                it.configure(videoFormat, null, null, 0)
                it.start()
            }
            decWidth = srcW
            decHeight = srcH

            encoder = createEncoder()

            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also {
                // Les pixels restent dans l'orientation du capteur ; on recopie l'indication de rotation.
                if (rotation != 0) it.setOrientationHint(rotation)
            }
            if (audioIndex >= 0) setupAudio(audioIndex)
            Log.i(TAG, "src ${srcW}x$srcH@$srcFps rot=$rotation → ${outWidth}x$outHeight@$targetFps audio=${muxAudioTrack >= 0}")
        }

        private fun createEncoder(): MediaCodec {
            val mime = plan?.mimeType ?: MediaFormat.MIMETYPE_VIDEO_AVC
            val format = MediaFormat.createVideoFormat(mime, outWidth, outHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateFor(outWidth, outHeight, targetFps))
                setInteger(MediaFormat.KEY_FRAME_RATE, targetFps.toInt().coerceAtLeast(1))
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val candidates = buildList {
                plan?.encoderName?.let { add(it) }
                add(null) // null = meilleur encodeur par type
            }
            var lastError: Exception? = null
            for (name in candidates) {
                var codec: MediaCodec? = null
                try {
                    codec = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createEncoderByType(mime)
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    codec.start()
                    return codec
                } catch (e: Exception) {
                    Log.w(TAG, "encodeur ${name ?: mime} refusé", e)
                    codec?.release()
                    lastError = e
                }
            }
            throw IllegalStateException("aucun encodeur $mime pour ${outWidth}x$outHeight", lastError)
        }

        private fun setupAudio(index: Int) {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(source.absolutePath)
                val fmt = ex.getTrackFormat(index)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                val muxable = mime == MediaFormat.MIMETYPE_AUDIO_AAC ||
                    (mime == MediaFormat.MIMETYPE_AUDIO_OPUS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ||
                    mime == MediaFormat.MIMETYPE_AUDIO_AMR_NB || mime == MediaFormat.MIMETYPE_AUDIO_AMR_WB
                if (!muxable) {
                    Log.w(TAG, "audio $mime non muxable en MP4 : ignoré")
                    ex.release()
                    return
                }
                ex.selectTrack(index)
                muxAudioTrack = muxer!!.addTrack(fmt)
                val maxSize = if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
                audioBuffer = ByteBuffer.allocateDirect(maxSize.coerceAtLeast(256 * 1024))
                audioExtractor = ex
                audioDone = false
            } catch (e: Exception) {
                Log.w(TAG, "piste audio ignorée", e)
                muxAudioTrack = -1
                ex.release()
            }
        }

        // ---------------------------------------------------------------- décodage

        private fun feedDecoder() {
            val dec = decoder!!
            val idx = dec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (idx < 0) return
            val buf = dec.getInputBuffer(idx) ?: return
            val size = videoExtractor.readSampleData(buf, 0)
            if (size < 0) {
                dec.queueInputBuffer(idx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                decoderInputDone = true
            } else {
                dec.queueInputBuffer(idx, 0, size, videoExtractor.sampleTime, 0)
                videoExtractor.advance()
            }
        }

        private fun drainDecoder() {
            val dec = decoder!!
            val idx = dec.dequeueOutputBuffer(decInfo, CODEC_TIMEOUT_US)
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readDecoderFormat(dec.outputFormat)
                idx >= 0 -> {
                    lastActivityMs = SystemClock.elapsedRealtime()
                    val eos = decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    try {
                        if (decInfo.size > 0 && decimator.shouldKeep(decInfo.presentationTimeUs)) {
                            if (readFrame(dec, idx)) processAndEncode(decInfo.presentationTimeUs)
                        }
                    } finally {
                        dec.releaseOutputBuffer(idx, false)
                    }
                    if (eos) decoderOutputDone = true
                }
            }
        }

        private fun readDecoderFormat(fmt: MediaFormat) {
            fun int(key: String, def: Int) = if (fmt.containsKey(key)) fmt.getInteger(key) else def
            decColorFormat = int(MediaFormat.KEY_COLOR_FORMAT, decColorFormat)
            decWidth = int(MediaFormat.KEY_WIDTH, decWidth)
            decHeight = int(MediaFormat.KEY_HEIGHT, decHeight)
            decStride = int(MediaFormat.KEY_STRIDE, decWidth)
            decSliceHeight = int(MediaFormat.KEY_SLICE_HEIGHT, decHeight).let { if (it <= 0) decHeight else it }
            if (fmt.containsKey(KEY_CROP_LEFT) && fmt.containsKey(KEY_CROP_RIGHT)) {
                decCropLeft = int(KEY_CROP_LEFT, 0)
                decCropTop = int(KEY_CROP_TOP, 0)
                decWidth = int(KEY_CROP_RIGHT, decWidth - 1) - decCropLeft + 1
                decHeight = int(KEY_CROP_BOTTOM, decHeight - 1) - decCropTop + 1
            }
        }

        /** Remplit [i420In] depuis la sortie décodeur. @return false si format inexploitable. */
        private fun readFrame(dec: MediaCodec, idx: Int): Boolean {
            val image = try {
                dec.getOutputImage(idx)
            } catch (_: IllegalStateException) {
                null
            }
            if (image != null) {
                image.use { img ->
                    val crop = img.cropRect
                    ensureFrameBuffers(YuvConverter.evenFloor(crop.width()), YuvConverter.evenFloor(crop.height()))
                    val p = img.planes
                    YuvConverter.planesToI420(
                        YuvConverter.Plane(p[0].buffer, p[0].rowStride, p[0].pixelStride),
                        YuvConverter.Plane(p[1].buffer, p[1].rowStride, p[1].pixelStride),
                        YuvConverter.Plane(p[2].buffer, p[2].rowStride, p[2].pixelStride),
                        frameW, frameH, i420In, crop.left and 1.inv(), crop.top and 1.inv(), rowScratch,
                    )
                }
                return true
            }
            // Chemin legacy : buffer brut + layout décrit par le MediaFormat.
            val buf = dec.getOutputBuffer(idx) ?: return false
            buf.position(decInfo.offset)
            buf.limit(decInfo.offset + decInfo.size)
            val semi = when (decColorFormat) {
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedSemiPlanar,
                COLOR_QCOM_SEMIPLANAR -> true
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedPlanar -> false
                else -> throw IllegalStateException("format couleur décodeur non géré: 0x${decColorFormat.toString(16)}")
            }
            ensureFrameBuffers(YuvConverter.evenFloor(decWidth), YuvConverter.evenFloor(decHeight))
            YuvConverter.bufferToI420(
                buf, decStride.coerceAtLeast(decWidth), decSliceHeight, frameW, frameH, semi, i420In,
                decCropLeft and 1.inv(), decCropTop and 1.inv(),
            )
            return true
        }

        private fun ensureFrameBuffers(w: Int, h: Int) {
            if (w == frameW && h == frameH) return
            frameW = w
            frameH = h
            i420In = ByteArray(YuvConverter.i420Size(w, h))
            rowScratch = ByteArray(w * 2)
            yuvIn.create(h * 3 / 2, w, CvType.CV_8UC1)
            gray?.release()
            gray = yuvIn.submat(0, h, 0, w) // vue sur le plan Y : niveaux de gris sans conversion
            if (i420Out.size != YuvConverter.i420Size(outWidth, outHeight)) {
                i420Out = ByteArray(YuvConverter.i420Size(outWidth, outHeight))
            }
        }

        // ---------------------------------------------------------------- traitement

        private fun processAndEncode(ptsUs: Long) {
            yuvIn.put(0, 0, i420In)
            val markers = tracker!!.track(gray!!, ptsUs / 1_000_000.0)
            Imgproc.cvtColor(yuvIn, rgbaSrc, Imgproc.COLOR_YUV2RGBA_I420)
            val frame = if (frameW != outWidth || frameH != outHeight) {
                Imgproc.resize(rgbaSrc, rgbaOut, Size(outWidth.toDouble(), outHeight.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                rgbaOut
            } else {
                rgbaSrc
            }
            if (markers.isNotEmpty()) {
                val sx = outWidth.toFloat() / frameW
                val sy = outHeight.toFloat() / frameH
                val byId = markers.associateBy { it.id }
                for (slot in slots) {
                    val m = byId[slot.markerId] ?: continue
                    for (i in 0 until 4) {
                        cornerBuf[i * 2] = m.cornersXy[i * 2] * sx
                        cornerBuf[i * 2 + 1] = m.cornersXy[i * 2 + 1] * sy
                    }
                    val (bx, by) = MotionBlur.streak(m.velocityX * sx, m.velocityY * sy, targetFps)
                    compositor.draw(frame, slot.markerId, cornerBuf, m.opacity, bx, by)
                }
            }
            Imgproc.cvtColor(frame, yuvOut, Imgproc.COLOR_RGBA2YUV_I420)
            yuvOut.get(0, 0, i420Out)
            encodeFrame(pts.next(ptsUs))
            onProgress(ProgressThrottle.fraction(ptsUs, durationUs))
        }

        // ---------------------------------------------------------------- encodage

        /** Envoie [i420Out] à l'encodeur ; vide sa sortie tant qu'aucune entrée n'est libre. */
        private fun encodeFrame(ptsUs: Long) {
            val enc = encoder!!
            while (true) {
                checkActive()
                val idx = enc.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (idx >= 0) {
                    val size = fillEncoderInput(enc, idx)
                    enc.queueInputBuffer(idx, 0, size, ptsUs, 0)
                    framesEncoded++
                    return
                }
                drainEncoder(CODEC_TIMEOUT_US) // contre-pression
                watchdog()
            }
        }

        private fun fillEncoderInput(enc: MediaCodec, idx: Int): Int {
            val frameBytes = YuvConverter.i420Size(outWidth, outHeight)
            val capacity = enc.getInputBuffer(idx)?.capacity() ?: frameBytes
            val image = try {
                enc.getInputImage(idx)
            } catch (_: IllegalStateException) {
                null
            }
            if (image != null) {
                val p = image.planes
                YuvConverter.i420ToPlanes(
                    i420Out, outWidth, outHeight,
                    YuvConverter.Plane(p[0].buffer, p[0].rowStride, p[0].pixelStride),
                    YuvConverter.Plane(p[1].buffer, p[1].rowStride, p[1].pixelStride),
                    YuvConverter.Plane(p[2].buffer, p[2].rowStride, p[2].pixelStride),
                )
                return minOf(frameBytes, capacity)
            }
            val buf = enc.getInputBuffer(idx) ?: error("buffer encodeur indisponible")
            buf.clear()
            val fmt = enc.inputFormat
            fun int(key: String, def: Int) = if (fmt.containsKey(key)) fmt.getInteger(key).takeIf { it > 0 } ?: def else def
            val color = int(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
            val semi = color != MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            val written = YuvConverter.i420ToBuffer(
                i420Out, outWidth, outHeight, buf,
                int(MediaFormat.KEY_STRIDE, outWidth), int(MediaFormat.KEY_SLICE_HEIGHT, outHeight), semi,
            )
            return minOf(written, capacity)
        }

        private fun queueEncoderEos() {
            val enc = encoder!!
            val idx = enc.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (idx < 0) return
            // Mode ByteBuffer : signalEndOfInputStream() est réservé à l'entrée Surface.
            enc.queueInputBuffer(idx, 0, 0, pts.lastUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            encoderEosQueued = true
        }

        private fun drainEncoder(firstTimeoutUs: Long) {
            val enc = encoder!!
            var timeout = firstTimeoutUs
            while (true) {
                val idx = enc.dequeueOutputBuffer(encInfo, timeout)
                timeout = 0L
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxStarted) { "format encodeur modifié après démarrage du muxer" }
                        muxVideoTrack = muxer!!.addTrack(enc.outputFormat)
                        muxer!!.start()
                        muxStarted = true
                    }
                    idx >= 0 -> {
                        lastActivityMs = SystemClock.elapsedRealtime()
                        try {
                            val isConfig = encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (encInfo.size > 0 && !isConfig) {
                                check(muxStarted) { "données encodées avant le format" }
                                val buf = enc.getOutputBuffer(idx)!!
                                buf.position(encInfo.offset)
                                buf.limit(encInfo.offset + encInfo.size)
                                muxer!!.writeSampleData(muxVideoTrack, buf, encInfo)
                                pumpAudio(encInfo.presentationTimeUs)
                            }
                        } finally {
                            enc.releaseOutputBuffer(idx, false)
                        }
                        if (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            encoderDone = true
                            return
                        }
                    }
                    else -> return
                }
            }
        }

        /** Recopie les échantillons audio jusqu'à [upToUs] (entrelacement A/V dans le MP4). */
        private fun pumpAudio(upToUs: Long) {
            val ex = audioExtractor ?: return
            val buf = audioBuffer ?: return
            if (audioDone || !muxStarted || muxAudioTrack < 0) return
            while (true) {
                val t = ex.sampleTime
                if (t < 0) {
                    audioDone = true
                    return
                }
                if (t > upToUs) return
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) {
                    audioDone = true
                    return
                }
                audioInfo.set(0, size, t, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer!!.writeSampleData(muxAudioTrack, buf, audioInfo)
                ex.advance()
            }
        }

        private fun watchdog() {
            if (SystemClock.elapsedRealtime() - lastActivityMs > STALL_TIMEOUT_MS) {
                throw IllegalStateException("codec bloqué depuis ${STALL_TIMEOUT_MS / 1000} s")
            }
        }

        override fun close() {
            fun quietly(block: () -> Unit) = try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "release", e)
            }
            quietly { decoder?.stop() }
            quietly { decoder?.release() }
            quietly { encoder?.stop() }
            quietly { encoder?.release() }
            quietly { if (muxStarted && !muxStopped) muxer?.stop() }
            quietly { muxer?.release() }
            quietly { videoExtractor.release() }
            quietly { audioExtractor?.release() }
            quietly { tracker?.release() }
            compositor.release()
            gray?.release()
            yuvIn.release()
            rgbaSrc.release()
            rgbaOut.release()
            yuvOut.release()
        }

        private fun frameRateOf(fmt: MediaFormat): Float {
            if (!fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) return 30f
            val fps = try {
                fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
            } catch (_: ClassCastException) {
                fmt.getFloat(MediaFormat.KEY_FRAME_RATE)
            }
            return if (fps in 1f..240f) fps else 30f
        }
    }

    companion object {
        private const val TAG = "OfflineRenderer"
        private const val CODEC_TIMEOUT_US = 5_000L
        private const val STALL_TIMEOUT_MS = 10_000L
        private const val COLOR_QCOM_SEMIPLANAR = 0x7FA30C00
        private const val KEY_CROP_LEFT = "crop-left"
        private const val KEY_CROP_RIGHT = "crop-right"
        private const val KEY_CROP_TOP = "crop-top"
        private const val KEY_CROP_BOTTOM = "crop-bottom"

        /** ~0.1 bit/pixel/frame : net pour du H.264 à 30 i/s, borné pour les petits appareils. */
        fun bitrateFor(width: Int, height: Int, fps: Float): Int =
            (width.toLong() * height * fps * 0.1).toLong().coerceIn(1_500_000L, 20_000_000L).toInt()
    }
}
