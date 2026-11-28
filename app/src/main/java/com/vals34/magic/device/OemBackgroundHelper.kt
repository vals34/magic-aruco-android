package com.vals34.magic.device

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

/**
 * Les surcouches Xiaomi (MIUI), Samsung (One UI), Huawei (EMUI) et quelques
 * autres tuent agressivement les process en arrière-plan. Le pré-rendu passe
 * par un service de premier plan + WorkManager, mais il reste utile de
 * demander l'exemption des optimisations batterie, et d'expliquer la marche
 * à suivre (démarrage automatique, verrouillage dans les récents, etc.).
 */
object OemBackgroundHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun manufacturer(): String = Build.MANUFACTURER.orEmpty()

    fun isAggressiveOem(): Boolean {
        val m = manufacturer().lowercase()
        return listOf("xiaomi", "redmi", "poco", "huawei", "honor", "samsung", "oppo", "oneplus", "vivo", "realme", "meizu")
            .any { it in m }
    }

    /**
     * Ouvre les réglages batterie. On évite [Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS]
     * (permission sensible, souvent refusée sur Play) au profit de l'écran système.
     */
    @SuppressLint("BatteryLife")
    fun openBatterySettings(context: Context): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(
                "package:${context.packageName}".toUri(),
            ),
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return true
            } catch (_: Exception) {
                continue
            }
        }
        return false
    }
}
