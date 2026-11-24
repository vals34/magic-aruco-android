package com.vals34.magic.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.vals34.magic.MagicApplication
import com.vals34.magic.R
import com.vals34.magic.video.PlayerController
import com.vals34.magic.video.RenderForegroundService
import com.vals34.magic.video.RenderSession
import com.vals34.magic.video.RenderWorker
import kotlinx.coroutines.launch
import java.io.File

/**
 * Écran unique : écoute d'une prédiction, pré-rendu (service + WorkManager),
 * lecture. ExoPlayer est attaché dans `onStart` et relâché dans `onStop`.
 */
class MainActivity : AppCompatActivity() {
    private val player = PlayerController()
    private val app: MagicApplication get() = application as MagicApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val status = findViewById<TextView>(R.id.status)
        findViewById<Button>(R.id.btn_listen).setOnClickListener {
            maybeRequestSmsPermission()
            app.localNetworkServer.start(lifecycleScope)
            status.setText(R.string.status_listening)
        }
        findViewById<Button>(R.id.btn_render).setOnClickListener {
            maybeRequestNotificationPermission()
            startRender(status)
        }
        findViewById<Button>(R.id.btn_play).setOnClickListener {
            val output = RenderSession.lastOutput
            if (output == null || !output.isFile) {
                status.setText(R.string.status_no_output)
            } else {
                player.play(output)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                RenderSession.state.collect { state ->
                    status.text = when (state) {
                        is RenderSession.State.Idle -> getString(R.string.status_idle)
                        is RenderSession.State.Running -> getString(
                            R.string.status_rendering,
                            (state.progress * 100).toInt(),
                        )
                        is RenderSession.State.Success -> getString(R.string.status_render_done)
                        is RenderSession.State.Failed -> getString(R.string.status_render_failed, state.message)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        player.attach(this, findViewById(R.id.player_view))
    }

    override fun onStop() {
        player.release()
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            app.localNetworkServer.stop()
        }
        super.onDestroy()
    }

    private fun startRender(status: TextView) {
        if (app.predictionReceiver.filledSlots().isEmpty()) {
            status.setText(R.string.status_no_prediction)
            return
        }
        val source = File(filesDir, SOURCE_NAME)
        if (!source.isFile) {
            status.setText(R.string.status_no_source)
            return
        }
        val output = File(filesDir, OUTPUT_NAME)
        RenderForegroundService.start(this, source, output)
        RenderWorker.enqueue(this, source, output)
    }

    private fun maybeRequestSmsPermission() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.RECEIVE_SMS
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_SMS)
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    companion object {
        private const val SOURCE_NAME = "base.mp4"
        private const val OUTPUT_NAME = "prediction.mp4"
        private const val REQ_SMS = 100
        private const val REQ_NOTIF = 101
    }
}
