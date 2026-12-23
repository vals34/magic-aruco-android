package com.vals34.magic.show

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.vals34.magic.MagicApplication
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * L'UNIQUE service de rendu (type mediaProcessing sur Android 15+, dataSync avant).
 * Il ne fait qu'héberger [ShowEngine.runPending] ; la prédiction vient du disque
 * (pending.json), donc un redémarrage START_STICKY après un kill reprend le rendu.
 * Plus de WorkManager : c'était la cause du double rendu de la 0.5.1.
 *
 * Un seul job de rendu à la fois (revue PR #9) : un onStartCommand supplémentaire
 * pendant qu'un rendu est actif se contente de mémoriser le dernier startId — il ne
 * lance ni un second job ni un arrêt, qui tueraient le rendu en cours. Seul le job
 * actif appelle stopForeground puis stopSelf(lastStartId). La notification publiée est
 * CONSERVÉE entre les démarrages (revue 2) : promote() réutilise la dernière valeur
 * plutôt que de la « remettre à zéro » à chaque onStartCommand.
 */
class RenderService : LifecycleService() {

    private var renderJob: Job? = null
    private var lastStartId: Int = 0
    private var lastNotification: Notification? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val engine = (application as MagicApplication).deps.engine
        promote(lastNotification ?: notification(0).also { lastNotification = it })
        lastStartId = startId
        val job = renderJob
        if (job != null && job.isActive) {
            // Rendu déjà en cours : on garde le job actif, on ne fait que mémoriser le startId.
            return START_STICKY
        }
        renderJob = lifecycleScope.launch {
            val watcher = launch {
                engine.state.collectLatest { s ->
                    if (s is ShowState.Rendering) notify(notification((s.fraction * 100).toInt()))
                }
            }
            try {
                runCatching { engine.runPending() }.onFailure {
                    Log.e(TAG, "rendu", it)
                    engine.failPending(it.message ?: it.javaClass.simpleName)
                }
            } finally {
                watcher.cancel()
                lastNotification = null
                ServiceCompat.stopForeground(this@RenderService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(lastStartId)
            }
        }
        return START_STICKY
    }

    private fun promote(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else if (Build.VERSION.SDK_INT >= 29) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun notify(n: Notification) {
        lastNotification = n // conserve la dernière valeur (revue 2 PR #9)
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) }
    }

    private fun notification(percent: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Médiathèque", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, com.vals34.magic.ui.GalleryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        // Texte volontairement neutre (comme une galerie qui indexe ses vidéos) et barre indéterminée :
        // la notification peut être vue par le public, aucun pourcentage (v0.7).
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Analyse de la médiathèque…")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val TAG = "RenderService"
        private const val CHANNEL = "render"
        private const val NOTIF_ID = 42

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, RenderService::class.java))
        }
    }
}
