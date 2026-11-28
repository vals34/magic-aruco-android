package com.vals34.magic.device

/**
 * Choix de résolution, cadence, encodeur et parallélisme — logique pure,
 * testable sans Android. Les mesures appareil (MediaCodecList, RAM, cœurs)
 * sont fournies par [DeviceHints] et [EncoderSnapshot].
 *
 * Échelle : 1080p → 720p → 480p → 360p. On privilégie un encodeur matériel
 * H.264 Baseline à une résolution inférieure, plutôt qu'un encodeur logiciel
 * à pleine définition (stabilité et batterie sur les milieux de gamme).
 */
object RenderPlanner {
    const val MIME_AVC = "video/avc"

    val RESOLUTION_LADDER: List<Resolution> = listOf(
        Resolution(1920, 1080),
        Resolution(1280, 720),
        Resolution(854, 480),
        Resolution(640, 360),
    )

    fun plan(
        sourceWidth: Int,
        sourceHeight: Int,
        sourceFps: Int,
        hints: DeviceHints,
        encoders: List<EncoderSnapshot>,
    ): RenderPlan {
        val srcW = sourceWidth.coerceAtLeast(2)
        val srcH = sourceHeight.coerceAtLeast(2)
        val deviceFpsCap = if (hints.isLowRamDevice || hints.memoryClassMb < 192) 24 else 30
        val targetFps = sourceFps.coerceAtLeast(1).coerceAtMost(deviceFpsCap)
        val start = startLadderIndex(hints)

        val avc = encoders.filter { it.mimeType.equals(MIME_AVC, ignoreCase = true) && it.baselineSupported }
        val hardware = avc.filter { it.hardware }
        val software = avc.filter { !it.hardware }

        // On part de la résolution maximale autorisée par la RAM, puis on descend
        // l'échelle jusqu'à trouver un encodeur capable.
        for (index in start..RESOLUTION_LADDER.lastIndex) {
            val box = RESOLUTION_LADDER[index]
            val (w, h) = fitInside(srcW, srcH, box.width, box.height)
            val match = hardware.firstOrNull { it.supports(w, h, targetFps) }
            if (match != null) {
                return planOf(w, h, targetFps, match, software = false, hints)
            }
        }
        for (index in start..RESOLUTION_LADDER.lastIndex) {
            val box = RESOLUTION_LADDER[index]
            val (w, h) = fitInside(srcW, srcH, box.width, box.height)
            val match = software.firstOrNull { it.supports(w, h, targetFps) }
            if (match != null) {
                return planOf(w, h, targetFps, match, software = true, hints)
            }
        }

        val fallbackBox = RESOLUTION_LADDER[start]
        val (w, h) = fitInside(srcW, srcH, fallbackBox.width, fallbackBox.height)
        val any = (hardware + software).firstOrNull()
        return RenderPlan(
            outputWidth = w,
            outputHeight = h,
            frameRate = targetFps,
            encoderName = any?.name,
            mimeType = MIME_AVC,
            useSoftwareEncoder = any == null || !any.hardware,
            workerThreads = threadCount(hints),
            detectMaxWidth = detectWidth(hints),
        )
    }

    fun fitInside(srcW: Int, srcH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
        if (srcW <= maxW && srcH <= maxH) {
            return even(srcW) to even(srcH)
        }
        val scale = minOf(maxW.toDouble() / srcW, maxH.toDouble() / srcH)
        return even((srcW * scale).toInt().coerceAtLeast(2)) to even((srcH * scale).toInt().coerceAtLeast(2))
    }

    private fun planOf(
        w: Int,
        h: Int,
        fps: Int,
        encoder: EncoderSnapshot,
        software: Boolean,
        hints: DeviceHints,
    ) = RenderPlan(
        outputWidth = w,
        outputHeight = h,
        frameRate = fps,
        encoderName = encoder.name,
        mimeType = encoder.mimeType,
        useSoftwareEncoder = software,
        workerThreads = threadCount(hints),
        detectMaxWidth = detectWidth(hints),
    )

    private fun startLadderIndex(hints: DeviceHints): Int {
        return when {
            hints.isLowRamDevice || hints.memoryClassMb < 192 -> 2 // 480p max
            hints.memoryClassMb < 256 -> 1 // 720p max
            else -> 0 // 1080p autorisé si le codec suit
        }
    }

    internal fun threadCount(hints: DeviceHints): Int {
        if (hints.isLowRamDevice || hints.cpuCores <= 2) return 1
        return (hints.cpuCores - 1).coerceIn(1, 4)
    }

    internal fun detectWidth(hints: DeviceHints): Int {
        return when {
            hints.isLowRamDevice || hints.memoryClassMb < 192 -> 480
            hints.memoryClassMb < 256 -> 640
            else -> 960
        }
    }

    fun isSoftwareEncoderName(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("omx.google.") ||
            n.startsWith("c2.android.") ||
            n.startsWith("omx.ffmpeg.") ||
            n.contains(".sw.") ||
            n.endsWith(".sw")
    }

    private fun even(value: Int): Int {

        val ev = value and 1.inv()
        return if (ev < 2) 2 else ev
    }
}

data class Resolution(val width: Int, val height: Int)

data class DeviceHints(
    val memoryClassMb: Int,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    val sdkInt: Int,
)

data class EncoderSnapshot(
    val name: String,
    val mimeType: String = RenderPlanner.MIME_AVC,
    val hardware: Boolean,
    val baselineSupported: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    /** FPS garanti à la taille max ; on l'accepte aussi aux tailles inférieures. */
    val maxFpsAtMaxSize: Int,
    val maxFpsAt720p: Int = maxOf(maxFpsAtMaxSize, 30),
) {
    fun supports(width: Int, height: Int, fps: Int): Boolean {
        if (width > maxWidth || height > maxHeight) return false
        val cap = if (width <= 1280 && height <= 720) maxFpsAt720p else maxFpsAtMaxSize
        return fps <= cap
    }
}

data class RenderPlan(
    val outputWidth: Int,
    val outputHeight: Int,
    val frameRate: Int,
    val encoderName: String?,
    val mimeType: String,
    val useSoftwareEncoder: Boolean,
    val workerThreads: Int,
    val detectMaxWidth: Int,
)
