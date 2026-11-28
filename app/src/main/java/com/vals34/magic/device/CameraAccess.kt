package com.vals34.magic.device

import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.lifecycle.ProcessCameraProvider
import java.util.concurrent.TimeUnit

/**
 * Accès caméra via CameraX (pas Camera2 direct) pour une couverture d'appareils
 * plus large. La caméra n'est pas requise à l'installation ; cette sonde permet
 * de masquer proprement l'entrée UI si le matériel est absent.
 */
object CameraAccess {
    fun isHardwarePresent(context: Context): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    /**
     * Vérifie que CameraX peut s'initialiser sur cet appareil.
     * Appel bloquant court, à lancer hors du thread UI.
     */
    fun isCameraXAvailable(context: Context, timeoutMs: Long = 3_000): Boolean {
        if (!isHardwarePresent(context)) return false
        return try {
            val future = ProcessCameraProvider.getInstance(context)
            val provider = future.get(timeoutMs, TimeUnit.MILLISECONDS)
            provider.availableCameraInfos.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }
}
