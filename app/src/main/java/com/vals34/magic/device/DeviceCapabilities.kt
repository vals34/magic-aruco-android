package com.vals34.magic.device

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.Log

/**
 * Sonde l'appareil (RAM, cœurs, [MediaCodecList], téléphonie, caméra) et
 * produit un [RenderPlan]. La décision elle-même reste dans [RenderPlanner].
 */
class DeviceCapabilities(private val context: Context) {

    val hints: DeviceHints = hintsOf(context)
    val encoders: List<EncoderSnapshot> = probeEncoders()
    val hasTelephony: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    val hasCamera: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    fun planFor(sourceWidth: Int, sourceHeight: Int, sourceFps: Int): RenderPlan {
        return RenderPlanner.plan(sourceWidth, sourceHeight, sourceFps, hints, encoders)
    }

    companion object {
        private const val TAG = "DeviceCapabilities"

        fun hintsOf(context: Context): DeviceHints {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            return DeviceHints(
                memoryClassMb = am.memoryClass,
                isLowRamDevice = am.isLowRamDevice,
                cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                sdkInt = Build.VERSION.SDK_INT,
            )
        }

        fun probeEncoders(): List<EncoderSnapshot> {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val result = mutableListOf<EncoderSnapshot>()
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                val mime = info.supportedTypes.firstOrNull { it.equals(RenderPlanner.MIME_AVC, true) }
                    ?: continue
                val snapshot = snapshotFor(info, mime) ?: continue
                result += snapshot
            }
            return result
        }

        @SuppressLint("InlinedApi")
        private fun snapshotFor(info: MediaCodecInfo, mime: String): EncoderSnapshot? {
            return try {
                val caps = info.getCapabilitiesForType(mime)
                val video = caps.videoCapabilities ?: return null
                val baseline = caps.profileLevels.any {
                    it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline ||
                        it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline
                }
                val hardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isHardwareAccelerated
                } else {
                    !RenderPlanner.isSoftwareEncoderName(info.name)
                }
                val maxW = video.supportedWidths.upper
                val maxH = video.supportedHeights.upper
                val maxFpsAtMax = safeFps(video, maxW, maxH) ?: video.supportedFrameRates.upper.toInt().coerceAtLeast(1)
                val fps720 = safeFps(video, 1280, 720) ?: maxOf(maxFpsAtMax, 30)
                EncoderSnapshot(
                    name = info.name,
                    mimeType = mime,
                    hardware = hardware,
                    baselineSupported = baseline,
                    maxWidth = maxW,
                    maxHeight = maxH,
                    maxFpsAtMaxSize = maxFpsAtMax,
                    maxFpsAt720p = fps720,
                )
            } catch (e: Exception) {
                Log.w(TAG, "codec ignoré : ${info.name}")
                null
            }
        }

        private fun safeFps(
            video: MediaCodecInfo.VideoCapabilities,
            width: Int,
            height: Int,
        ): Int? {
            return try {
                if (!video.isSizeSupported(width, height)) return null
                video.getSupportedFrameRatesFor(width, height).upper.toInt().coerceAtLeast(1)
            } catch (_: Exception) {
                null
            }
        }
    }
}
