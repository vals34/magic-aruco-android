package com.vals34.magic.ui.gallery

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Orange du lecteur (proche de celui de VLC pour Android, sans logo ni nom VLC). */
val PlayerOrange = Color(0xFFFF8800)

/** Gestes du lecteur, calculés hors Compose (testés en JVM). */
object PlayerGestures {
    const val SEEK_STEP_MS: Long = 10_000

    /** Double tap : tiers gauche = recul, tiers droit = avance, centre = rien. */
    fun doubleTapSeek(x: Float, width: Float): Long = when {
        x < width / 3f -> -SEEK_STEP_MS
        x > width * 2f / 3f -> SEEK_STEP_MS
        else -> 0L
    }

    /** Glissé horizontal : toute la largeur = 90 s (comme VLC, proportionnel), borné à la durée. */
    fun swipeSeek(dx: Float, width: Float, positionMs: Long, durationMs: Long): Long =
        (positionMs + (dx / width * 90_000f).toLong()).coerceIn(0L, maxOf(0L, durationMs))

    fun format(ms: Long): String = GalleryLogic.formatDuration(ms)
}

@OptIn(UnstableApi::class)
private enum class Fit(val mode: Int, val label: String) {
    BEST(AspectRatioFrameLayout.RESIZE_MODE_FIT, "Ajuster à l'écran"),
    FILL(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "Remplir l'écran"),
    STRETCH(AspectRatioFrameLayout.RESIZE_MODE_FILL, "Étirer"),
}

/**
 * Lecteur plein écran façon VLC pour Android, construit sur Media3 ExoPlayer (Apache-2.0) :
 * tap = afficher / masquer les contrôles ; double tap à gauche / à droite = −10 s / +10 s ;
 * glissé vertical à gauche = luminosité, à droite = volume ; glissé horizontal = avance / recul ;
 * barre de progression orange avec temps écoulé / durée ; verrou ; format d'image ; lecture auto.
 */
@OptIn(UnstableApi::class)
@Composable
fun VlcLikePlayer(uri: Uri, title: String, onBack: () -> Unit, onFirstPlay: () -> Unit = {}) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var firstPlayDone by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (isPlaying && !firstPlayDone) { firstPlayDone = true; onFirstPlay() }
            }
            override fun onPlaybackStateChanged(state: Int) {
                ended = state == Player.STATE_ENDED
                if (player.duration > 0) duration = player.duration
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var fit by remember { mutableStateOf(Fit.BEST) }
    var hint by remember { mutableStateOf<String?>(null) }
    var hintTick by remember { mutableIntStateOf(0) }
    var seekBubble by remember { mutableStateOf<Pair<Boolean, Long>?>(null) }
    var bubbleTick by remember { mutableIntStateOf(0) }
    var level by remember { mutableStateOf<Pair<Boolean, Float>?>(null) } // (volume ?, 0..1)
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(player) {
        while (true) {
            if (scrubbing == null) position = player.currentPosition
            if (player.duration > 0) duration = player.duration
            delay(200)
        }
    }
    LaunchedEffect(controls, playing, lastInteraction) {
        if (controls && playing && !locked) {
            delay(4000)
            controls = false
        }
    }
    LaunchedEffect(hintTick) { if (hint != null) { delay(1200); hint = null } }
    LaunchedEffect(bubbleTick) { if (seekBubble != null) { delay(700); seekBubble = null } }
    LaunchedEffect(ended) { if (ended) controls = true }

    fun touch() { lastInteraction = System.currentTimeMillis() }
    fun togglePlay() {
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        touch()
    }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("vlc-player")) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = fit.mode
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                    playerView = this
                }
            },
            update = { it.resizeMode = fit.mode },
            modifier = Modifier.fillMaxSize(),
        )
        // Zone de gestes (sous les contrôles).
        Box(
            Modifier.fillMaxSize()
                .pointerInput(locked) {
                    detectTapGestures(
                        onTap = { controls = !controls; touch() },
                        onDoubleTap = { o ->
                            if (locked) return@detectTapGestures
                            val step = PlayerGestures.doubleTapSeek(o.x, size.width.toFloat())
                            if (step != 0L) {
                                player.seekTo((player.currentPosition + step).coerceIn(0L, maxOf(0L, player.duration)))
                                val prev = seekBubble
                                val total = if (prev != null && prev.first == (step > 0)) prev.second + abs(step) else abs(step)
                                seekBubble = (step > 0) to total
                                bubbleTick++
                            } else {
                                togglePlay()
                            }
                        },
                    )
                }
                .pointerInput(locked) {
                    if (locked) return@pointerInput
                    var mode = 0 // 0 indécis, 1 horizontal (seek), 2 luminosité, 3 volume
                    var startX = 0f
                    var acc = androidx.compose.ui.geometry.Offset.Zero
                    var startPos = 0L
                    var startLevel = 0f
                    detectDragGestures(
                        onDragStart = { o -> mode = 0; startX = o.x; acc = androidx.compose.ui.geometry.Offset.Zero; startPos = player.currentPosition },
                        onDragEnd = {
                            if (mode == 1) scrubbing?.let { player.seekTo(it.toLong()) }
                            scrubbing = null; level = null; mode = 0
                        },
                        onDragCancel = { scrubbing = null; level = null; mode = 0 },
                        onDrag = { change, d ->
                            change.consume()
                            acc += d
                            if (mode == 0 && (abs(acc.x) > 24f || abs(acc.y) > 24f)) {
                                mode = if (abs(acc.x) > abs(acc.y)) 1 else if (startX < size.width / 2f) 2 else 3
                                startLevel = when (mode) {
                                    2 -> currentBrightness(context)
                                    3 -> audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    else -> 0f
                                }
                            }
                            when (mode) {
                                1 -> scrubbing = PlayerGestures.swipeSeek(acc.x, size.width.toFloat(), startPos, player.duration).toFloat()
                                2, 3 -> {
                                    val v = (startLevel - acc.y / (size.height * 0.6f)).coerceIn(0f, 1f)
                                    if (mode == 2) setBrightness(context, v) else {
                                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).toInt(), 0)
                                    }
                                    level = (mode == 3) to v
                                }
                            }
                        },
                    )
                },
        )
        // Bulles de double tap (−10 s / +10 s).
        seekBubble?.let { (forward, ms) ->
            Box(
                Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().width(160.dp)
                    .background(Color(0x33FFFFFF), RoundedCornerShape(if (forward) 50 else 0, if (forward) 0 else 50, if (forward) 0 else 50, if (forward) 50 else 0)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(if (forward) Icons.Filled.FastForward else Icons.Filled.FastRewind, null, tint = Color.White, modifier = Modifier.size(36.dp))
                    Text((if (forward) "+" else "−") + (ms / 1000) + " s", color = Color.White, fontSize = 15.sp)
                }
            }
        }
        // Indicateur luminosité / volume (barre verticale, sans pourcentage).
        level?.let { (isVolume, v) ->
            Column(
                Modifier.align(if (isVolume) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 28.dp)
                    .background(Color(0x99000000), RoundedCornerShape(24.dp)).padding(vertical = 14.dp, horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.width(6.dp).height(150.dp).background(Color(0x55FFFFFF), RoundedCornerShape(3.dp)), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.width(6.dp).height((150 * v).dp).background(PlayerOrange, RoundedCornerShape(3.dp)))
                }
                Spacer(Modifier.height(10.dp))
                Icon(if (isVolume) Icons.AutoMirrored.Filled.VolumeUp else Icons.Filled.BrightnessMedium, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        // Avance / recul par glissé : « +00:05 (01:23) ».
        scrubbing?.let { target ->
            val delta = target.toLong() - player.currentPosition
            Text(
                (if (delta >= 0) "+" else "−") + PlayerGestures.format(abs(delta)) + "  (" + PlayerGestures.format(target.toLong()) + ")",
                color = Color.White, fontSize = 22.sp,
                modifier = Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        hint?.let {
            Text(it, color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 90.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 6.dp))
        }
        if (locked) {
            AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomStart).systemBarsPadding().padding(16.dp)) {
                IconButton(onClick = { locked = false; touch() }, modifier = Modifier.background(Color(0x66000000), CircleShape)) {
                    Icon(Icons.Filled.Lock, "Déverrouiller", tint = PlayerOrange)
                }
            }
            return@Box
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                // Barre du haut.
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                        .systemBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("player-back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Color.White) }
                    Text(title, color = Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { touch() }) { Icon(Icons.Filled.Subtitles, "Sous-titres", tint = Color.White) }
                    IconButton(onClick = { touch() }) { Icon(Icons.Filled.MoreVert, "Plus", tint = Color.White) }
                }
                // Bas : temps, barre orange, boutons.
                Column(
                    Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .systemBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(PlayerGestures.format(scrubbing?.toLong() ?: position), color = Color.White, fontSize = 13.sp)
                        Slider(
                            value = (scrubbing ?: position.toFloat()).coerceIn(0f, maxOf(1f, duration.toFloat())),
                            onValueChange = { scrubbing = it; touch() },
                            onValueChangeFinished = { scrubbing?.let { player.seekTo(it.toLong()) }; scrubbing = null },
                            valueRange = 0f..maxOf(1f, duration.toFloat()),
                            colors = SliderDefaults.colors(thumbColor = PlayerOrange, activeTrackColor = PlayerOrange, inactiveTrackColor = Color(0x66FFFFFF)),
                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp).testTag("player-seek"),
                        )
                        Text(PlayerGestures.format(duration), color = Color.White, fontSize = 13.sp)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        IconButton(onClick = { locked = true; touch() }) { Icon(Icons.Filled.LockOpen, "Verrouiller", tint = Color.White) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            IconButton(onClick = { player.seekTo((player.currentPosition - PlayerGestures.SEEK_STEP_MS).coerceAtLeast(0)); touch() }) {
                                Icon(Icons.Filled.FastRewind, "Reculer", tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                            IconButton(onClick = { togglePlay() }, modifier = Modifier.size(64.dp).testTag("player-play")) {
                                Icon(
                                    when { ended -> Icons.Filled.Replay; playing -> Icons.Filled.Pause; else -> Icons.Filled.PlayArrow },
                                    if (playing) "Pause" else "Lecture", tint = Color.White, modifier = Modifier.size(52.dp),
                                )
                            }
                            IconButton(onClick = { player.seekTo((player.currentPosition + PlayerGestures.SEEK_STEP_MS).coerceAtMost(maxOf(0L, player.duration))); touch() }) {
                                Icon(Icons.Filled.FastForward, "Avancer", tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        }
                        IconButton(onClick = {
                            fit = Fit.entries[(fit.ordinal + 1) % Fit.entries.size]
                            hint = fit.label; hintTick++; touch()
                        }) { Icon(Icons.Filled.AspectRatio, "Format", tint = Color.White) }
                    }
                }
            }
        }
    }
}

private fun currentBrightness(context: Context): Float {
    val w = (context as? Activity)?.window ?: return 0.5f
    val b = w.attributes.screenBrightness
    return if (b < 0f) 0.5f else b
}

private fun setBrightness(context: Context, v: Float) {
    val w = (context as? Activity)?.window ?: return
    val a = w.attributes
    a.screenBrightness = v.coerceIn(0.02f, 1f)
    w.attributes = a
}
