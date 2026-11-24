package com.vals34.magic.video

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File

/**
 * Lecture de la vidéo pré-rendue via Media3 ExoPlayer.
 *
 * TODO: lecture en boucle optionnelle, masquage des contrôles pendant le show,
 * préchargement, bascule fluide une fois le rendu terminé.
 */
class PlayerController(
    context: Context,
) {
    private val player: ExoPlayer = ExoPlayer.Builder(context).build()

    fun attach(view: PlayerView) {
        view.player = player
    }

    fun play(file: File) {
        player.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
        player.prepare()
        player.play()
    }

    fun release() {
        player.release()
    }
}
