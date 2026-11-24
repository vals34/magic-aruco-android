package com.vals34.magic.video

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.vals34.magic.MagicApplication
import com.vals34.magic.R
import com.vals34.magic.overlay.Slot
import com.vals34.magic.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Service de premier plan pour le pré-rendu : survit à l'écran éteint,
 * affiche une notification de progression, et s'arrête tout seul à la fin.
 */
class RenderForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            job?.cancel()
            finishAndStop(RenderSession.State.Idle)
            return START_NOT_STICKY
        }
        val source = intent?.getStringExtra(EXTRA_SOURCE)?.let(::File)
        val output = intent?.getStringExtra(EXTRA_OUTPUT)?.let(::File)
        if (source == null || output == null) {
            finishAndStop(RenderSession.State.Failed("fichiers manquants"))
            return START_NOT_STICKY
        }

        startInForeground(buildNotification(0))
        if (job?.isActive == true) {
            return START_REDELIVER_INTENT
        }
        val slots = (application as MagicApplication).predictionReceiver.filledSlots()
        job = scope.launch {
            runRender(source, output, slots)
        }
        return START_REDELIVER_INTENT
    }

    private suspend fun runRender(source: File, output: File, slots: List<Slot>) {
        RenderSession.update(RenderSession.State.Running(0f))
        val renderer = OfflineRenderer()
        try {
            val result = renderer.render(source, output, slots) { progress ->
                val pct = (progress * 100).toInt().coerceIn(0, 100)
                RenderSession.update(RenderSession.State.Running(progress))
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification(pct))
            }
            result.fold(
                onSuccess = { file ->
                    RenderSession.update(RenderSession.State.Success(file))
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    RenderSession.update(
                        RenderSession.State.Failed(error.message ?: error.javaClass.simpleName),
                    )
                },
            )
        } catch (e: CancellationException) {
            RenderSession.update(RenderSession.State.Failed("annulé"))
            throw e
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun finishAndStop(state: RenderSession.State) {
        RenderSession.update(state)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.render_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.description = getString(R.string.render_channel_desc)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(progressPercent: Int): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.render_notification_title))
            .setContentText(getString(R.string.render_notification_text, progressPercent))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progressPercent, progressPercent <= 0)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "render"
        const val NOTIFICATION_ID = 42
        const val ACTION_STOP = "com.vals34.magic.action.STOP_RENDER"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_OUTPUT = "output"

        fun start(context: Context, source: File, output: File) {
            val intent = Intent(context, RenderForegroundService::class.java)
                .putExtra(EXTRA_SOURCE, source.absolutePath)
                .putExtra(EXTRA_OUTPUT, output.absolutePath)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
