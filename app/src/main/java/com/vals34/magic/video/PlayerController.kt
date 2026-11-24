package com.vals34.magic.video

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File

/**
 * Lecture de la vidéo pré-rendue via Media3 ExoPlayer.
 *
 * Cycle de vie : créer dans `onStart`, relâcher dans `onStop` (et pas seulement
 * dans `onDestroy`) pour libérer le décodeur matériel dès que l'activité
 * n'est plus visible — important sur un milieu de gamme comme le Moto G Stylus.
 */
class PlayerController {
    private var player: ExoPlayer? = null
    private var view: PlayerView? = null

    val isReady: Boolean get() = player != null

    fun attach(context: Context, playerView: PlayerView) {
        if (player == null) {
            player = ExoPlayer.Builder(context.applicationContext).build()
        }
        view = playerView
        playerView.player = player
    }

    fun play(file: File) {
        val exo = player ?: return
        exo.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
        exo.prepare()
        exo.play()
    }

    fun pause() {
        player?.pause()
    }

    fun release() {
        view?.player = null
        view = null
        player?.release()
        player = null
    }
}
