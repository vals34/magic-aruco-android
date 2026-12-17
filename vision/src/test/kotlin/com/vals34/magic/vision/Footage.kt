package com.vals34.magic.vision

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Vraies vidéos ArUco publiques (jamais générées) pour les tests JVM.
 * Recherchées dans -Dmagic.footage.dir (testdata/footage), puis dans le kit de test de la box.
 * Absentes (CI) → tests ignorés via Assume.
 */
object Footage {
    data class Clip(val file: String, val source: String, val license: String, val dictionary: Int = OpenCvArucoDetector.DICT_6X6_250)

    /** Clips en DICT_6X6_250 (le dictionnaire de l'app), vérifiés par balayage OpenCV. */
    val CLIPS: List<Clip> = listOf(
        Clip("nishant-1-5__aruco_detection__aruco1.mp4", "github.com/nishant-1-5/aruco_detection sample_videos/aruco1.mp4", "BSD-2-Clause"),
        Clip("nishant-1-5__aruco_detection__aruco2.mp4", "github.com/nishant-1-5/aruco_detection sample_videos/aruco2.mp4", "BSD-2-Clause"),
        Clip("nishant-1-5__aruco_detection__aruco3.mp4", "github.com/nishant-1-5/aruco_detection sample_videos/aruco3.mp4", "BSD-2-Clause"),
        Clip("nishant-1-5__aruco_detection__aruco4.mp4", "github.com/nishant-1-5/aruco_detection sample_videos/aruco4.mp4", "BSD-2-Clause"),
        Clip("Deadspree__Aruco_detection_demo__pose_input.mp4", "github.com/Deadspree/Aruco_detection_demo input/pose_input.mp4", "aucune licence déclarée (test local seulement, non redistribué)"),
        Clip("Deadspree__Aruco_detection_demo__pose_input_2.mp4", "github.com/Deadspree/Aruco_detection_demo input/pose_input_2.mp4", "aucune licence déclarée (test local seulement, non redistribué)"),
        Clip("lcharleux__mecaruco__VID_20180314_141424.mp4", "github.com/lcharleux/mecaruco", "GPL-3.0 (test local seulement, non redistribué)"),
        Clip("lcharleux__mecaruco__pendul.mp4", "github.com/lcharleux/mecaruco", "GPL-3.0 (test local seulement, non redistribué)"),
        // Kit de test (extraits des vraies vidéos ci-dessus, avec vérité terrain ; rotations = métadonnée seule).
        Clip("6x6_nishant1_handheld_turn.mp4", "testkit, extrait de nishant-1-5/aruco_detection", "BSD-2-Clause"),
        Clip("6x6_nishant2_handheld_fast.mp4", "testkit, extrait de nishant-1-5/aruco_detection", "BSD-2-Clause"),
        Clip("6x6_nishant3_static_then_move.mp4", "testkit, extrait de nishant-1-5/aruco_detection", "BSD-2-Clause"),
        Clip("6x6_nishant3_rot90_meta.mp4", "testkit, nishant3 + rotation 90° en métadonnée", "BSD-2-Clause"),
        Clip("6x6_nishant3_rot180_meta.mp4", "testkit, nishant3 + rotation 180° en métadonnée", "BSD-2-Clause"),
        Clip("6x6_nishant3_rot270_meta.mp4", "testkit, nishant3 + rotation 270° en métadonnée", "BSD-2-Clause"),
        Clip("6x6_nishant4_marker_cut_by_border.mp4", "testkit, extrait de nishant-1-5/aruco_detection", "BSD-2-Clause"),
        Clip("6x6_mecaruco_pendulum_occlusion.mp4", "testkit, extrait de lcharleux/mecaruco", "GPL-3.0 (local)"),
        Clip("6x6_mecaruco_board_rot180.mp4", "testkit, extrait de lcharleux/mecaruco", "GPL-3.0 (local)"),
    )

    private val searchDirs: List<File> by lazy {
        listOfNotNull(
            System.getProperty("magic.footage.dir")?.let(::File),
            File("/workspace/magic-aruco-testkit/footage"),
            File("/workspace/magic-aruco-testkit/testkit/clips"),
            File("/workspace/magic-aruco-testkit/videos"),
            File("/workspace/magic-aruco-testkit/_src/dl"),
            File("/workspace/magic-aruco-testkit/_src/dl2"),
        )
    }

    fun find(name: String): File? {
        for (d in searchDirs) {
            val f = File(d, name)
            if (f.isFile) return f
            d.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name == name }?.let { return it }
        }
        return null
    }

    fun resultsDir(): File {
        val d = File(System.getenv("MAGIC_RESULTS_DIR") ?: System.getProperty("magic.results.dir") ?: "build/test-results-media")
        d.mkdirs()
        return d
    }

    fun repoDir(): File = File(System.getProperty("magic.repo.dir") ?: "..")

    @Volatile private var loaded = false

    fun loadOpenCv() {
        if (!loaded) {
            nu.pattern.OpenCV.loadLocally()
            loaded = true
        }
    }

    fun hasFfmpeg(): Boolean = runCatching {
        ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start().let { p ->
            p.inputStream.readBytes(); p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0
        }
    }.getOrDefault(false)
}

/** Décodage d'une vraie vidéo par ffmpeg (rotation d'affichage appliquée par ffmpeg). */
class FfmpegVideo(val file: File, val maxSeconds: Double = 15.0) {
    val width: Int
    val height: Int
    val rotation: Int
    val ptsUs: LongArray

    init {
        val info = run("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height:stream_side_data=rotation", "-of", "default=nw=1", file.path)
        fun field(k: String) = info.lines().firstOrNull { it.startsWith("$k=") }?.substringAfter('=')?.trim()
        val w = field("width")!!.toInt()
        val h = field("height")!!.toInt()
        val rot = ((field("rotation")?.toDoubleOrNull()?.toInt() ?: 0) % 360 + 360) % 360
        rotation = rot
        if (rot == 90 || rot == 270) { width = h; height = w } else { width = w; height = h }
        val t = run("ffprobe", "-v", "error", "-select_streams", "v:0", "-read_intervals", "%+$maxSeconds", "-show_entries", "frame=best_effort_timestamp_time", "-of", "csv=p=0", file.path)
        val list = t.lines().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }
        val t0 = list.firstOrNull() ?: 0.0
        ptsUs = list.filter { it - t0 < maxSeconds }.map { ((it - t0) * 1e6).toLong() }.toLongArray()
    }

    val durationUs: Long get() = if (ptsUs.isEmpty()) 0 else ptsUs.last()

    /** Itère les frames : rgb=false → gris 1 octet/pixel, rgb=true → RGB 3 octets/pixel. */
    fun frames(rgb: Boolean, block: (index: Int, pts: Long, bytes: ByteArray) -> Unit) {
        val bpp = if (rgb) 3 else 1
        val p = ProcessBuilder(
            "ffmpeg", "-v", "error", "-i", file.path, "-frames:v", ptsUs.size.toString(), "-fps_mode", "passthrough",
            "-f", "rawvideo", "-pix_fmt", if (rgb) "rgb24" else "gray", "-",
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val input = DataInputStream(BufferedInputStream(p.inputStream, 1 shl 20))
        try {
            for (i in ptsUs.indices) {
                val buf = ByteArray(width * height * bpp)
                try { input.readFully(buf) } catch (e: EOFException) { break }
                block(i, ptsUs[i], buf)
            }
        } finally {
            p.destroy()
            p.waitFor(10, TimeUnit.SECONDS)
        }
    }

    fun frameSource(): FrameSource = object : FrameSource {
        override val width = this@FfmpegVideo.width
        override val height = this@FfmpegVideo.height
        override val rotationDegrees = 0
        override val durationUs = this@FfmpegVideo.durationUs
        private val queue = java.util.concurrent.ArrayBlockingQueue<Any>(4)
        private val end = Any()
        private val thread = Thread {
            try { frames(false) { _, pts, bytes -> queue.put(pts to GrayFrame(width, height, bytes)) } } finally { queue.put(end) }
        }.apply { isDaemon = true; start() }

        @Suppress("UNCHECKED_CAST")
        override fun nextGray(): Pair<Long, GrayFrame>? {
            val v = queue.take()
            if (v === end) { queue.put(end); return null }
            return v as Pair<Long, GrayFrame>
        }

        override fun close() { thread.interrupt() }
    }

    private fun run(vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(120, TimeUnit.SECONDS)
        return out
    }
}

/** Encode des frames RGB en H.264 (ffmpeg) pour les vidéos d'exemple. */
class FfmpegWriter(file: File, width: Int, height: Int, fps: Double) : AutoCloseable {
    private val p = ProcessBuilder(
        "ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", "${width}x${height}", "-r", "%.3f".format(java.util.Locale.ROOT, fps), "-i", "-",
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2", file.path,
    ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    private val out = p.outputStream.buffered(1 shl 20)

    fun write(rgb: ByteArray) = out.write(rgb)

    override fun close() {
        out.close()
        p.waitFor(300, TimeUnit.SECONDS)
    }
}
