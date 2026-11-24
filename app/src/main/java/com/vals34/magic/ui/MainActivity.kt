package com.vals34.magic.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.vals34.magic.R
import com.vals34.magic.communication.LocalNetworkServer
import com.vals34.magic.communication.PredictionReceiver
import com.vals34.magic.video.OfflineRenderer
import com.vals34.magic.video.PlayerController

/**
 * Écran unique du squelette : écouter une prédiction, lancer le pré-rendu, lire le résultat.
 *
 * TODO: permissions runtime (SMS, notifications), choix de la vidéo de base,
 * progression du rendu, mode « show » plein écran sans chrome.
 */
class MainActivity : AppCompatActivity() {
    private val receiver = PredictionReceiver()
    private val server = LocalNetworkServer(receiver)
    private val renderer = OfflineRenderer()
    private var player: PlayerController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        player = PlayerController(this).also { controller ->
            controller.attach(findViewById(R.id.player_view))
        }

        findViewById<android.widget.Button>(R.id.btn_listen).setOnClickListener {
            server.start(lifecycleScope)
            findViewById<android.widget.TextView>(R.id.status).setText(R.string.status_idle)
        }
        findViewById<android.widget.Button>(R.id.btn_render).setOnClickListener {
            // TODO: OfflineRenderer.render(...) une fois la prédiction et la vidéo de base prêtes.
        }
        findViewById<android.widget.Button>(R.id.btn_play).setOnClickListener {
            // TODO: PlayerController.play(outputFile)
        }
    }

    override fun onDestroy() {
        server.stop()
        player?.release()
        player = null
        super.onDestroy()
    }
}
