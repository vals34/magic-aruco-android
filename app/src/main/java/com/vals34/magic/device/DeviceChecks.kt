package com.vals34.magic.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager

/** État du téléphone pour la vérification avant spectacle (v0.8). */
object DeviceChecks {
    /** (pourcentage de batterie, branché ?) lus sur l'intent collant ACTION_BATTERY_CHANGED. */
    fun battery(context: Context): Pair<Int, Boolean> = batteryFrom(
        runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull(),
    )

    fun batteryFrom(intent: Intent?): Pair<Int, Boolean> {
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
        return percent to charging
    }

    /** L'appli est-elle exemptée d'optimisation batterie ? */
    fun ignoresBatteryOptimizations(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }.getOrDefault(false)
}
