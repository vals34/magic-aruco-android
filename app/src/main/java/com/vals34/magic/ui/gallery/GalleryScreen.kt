package com.vals34.magic.ui.gallery

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.show.ShowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Bg = Color(0xFF121212)
private val Sub = Color(0xFF9E9E9E)

/** Étapes de l'ouverture de la vidéo du tour, hors Compose (testées en JVM). */
object TrickFlow {
    const val MIN_LOADING_MS: Long = 1800

    /** Le chargement s'efface seulement quand le rendu est prêt ET après un minimum crédible. */
    fun canPlay(show: ShowState, loadingSinceMs: Long, nowMs: Long): Boolean =
        show is ShowState.Ready && nowMs - loadingSinceMs >= MIN_LOADING_MS

    fun videoPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    /** La vidéo du tour demande-t-elle le code PIN ? (réglage partagé, lu à chaque ouverture) */
    fun needsCode(item: VideoItem, settings: AppSettings): Boolean = item.trick && settings.askCode
}

private sealed interface Screen {
    data object Grid : Screen
    data class Loading(val item: VideoItem, val since: Long) : Screen
    data class Playing(val uri: Uri, val title: String, val trick: Boolean) : Screen
}

/**
 * Galerie du téléphone de show (v0.7). Vraies vidéos du téléphone (MediaStore), la vidéo du tour
 * en 3e position. Vidéo du tour : code → écran « Analyse de la médiathèque… » (aucun pourcentage)
 * tant que le rendu n'est pas prêt → lecteur façon VLC. Appui long sur « Vidéos » = écrans opérateur ;
 * appui long sur l'écran de chargement = mode show opérateur (appairage, état).
 */
@Composable
fun GalleryHost(
    store: ProjectStore,
    settings: AppSettings,
    show: ShowState,
    onRetry: () -> Unit,
    onPlaying: () -> Unit,
    onOperator: () -> Unit,
    onOperatorShow: () -> Unit,
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Grid) }
    var codeFor by remember { mutableStateOf<VideoItem?>(null) }
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, TrickFlow.videoPermission()) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(TrickFlow.videoPermission()) }
    var reload by remember { mutableIntStateOf(0) }
    val items by produceState<List<VideoItem>?>(null, granted, reload) {
        value = withContext(Dispatchers.IO) {
            val real = if (granted) MediaVideos.query(context) else emptyList()
            val track = if (store.hasBaseVideo()) runCatching { store.loadTrack() }.getOrNull() else null
            GalleryLogic.withTrick(real, track?.let { TrickVideo.item(store, it, real) })
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            (context as? Activity)?.window?.let { w -> val a = w.attributes; a.screenBrightness = -1f; w.attributes = a }
        }
    }
    when (val s = screen) {
        Screen.Grid -> GalleryGrid(
            items, granted, store,
            onOpen = { item ->
                when {
                    !item.trick -> item.uri?.let { screen = Screen.Playing(it, item.name, false) }
                    TrickFlow.needsCode(item, settings) -> codeFor = item
                    else -> screen = Screen.Loading(item, SystemClock.elapsedRealtime())
                }
            },
            onAskPermission = { ask.launch(TrickFlow.videoPermission()) },
            onOperator = onOperator,
        )
        is Screen.Loading -> {
            BackHandler { screen = Screen.Grid }
            val folders = remember(items) { items.orEmpty().map { it.folder }.filter { it.isNotBlank() }.distinct().ifEmpty { listOf("DCIM/Camera", "Movies", "Download") } }
            LibraryScanScreen(folders, failed = show is ShowState.Failed, onRetry = onRetry, onLongPress = onOperatorShow)
            LaunchedEffect(show, s.since) {
                while (true) {
                    if (TrickFlow.canPlay(show, s.since, SystemClock.elapsedRealtime())) {
                        val f = (show as ShowState.Ready).video
                        screen = Screen.Playing(Uri.fromFile(f), s.item.name, true)
                        break
                    }
                    delay(150)
                }
            }
        }
        is Screen.Playing -> {
            BackHandler { screen = Screen.Grid; reload++ }
            VlcLikePlayer(s.uri, s.title, onBack = { screen = Screen.Grid; reload++ }, onFirstPlay = { if (s.trick) onPlaying() })
        }
    }
    codeFor?.let { item ->
        CodeDialog(
            check = settings::codeMatches,
            onOk = { codeFor = null; screen = Screen.Loading(item, SystemClock.elapsedRealtime()) },
            onCancel = { codeFor = null },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGrid(
    items: List<VideoItem>?,
    granted: Boolean,
    store: ProjectStore,
    onOpen: (VideoItem) -> Unit,
    onAskPermission: () -> Unit,
    onOperator: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Vidéos", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f).testTag("gallery-title").pointerInput(Unit) { detectTapGestures(onLongPress = { onOperator() }) },
            )
            Icon(Icons.Filled.Search, "Rechercher", tint = Color.White, modifier = Modifier.padding(12.dp))
            Icon(Icons.Filled.MoreVert, "Plus", tint = Color.White, modifier = Modifier.padding(12.dp))
        }
        if (!granted) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Autorisez l'accès aux vidéos pour afficher la médiathèque.", color = Sub, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onAskPermission) { Text("Autoriser") }
            }
        }
        if (items == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = PlayerOrange, trackColor = Color.Transparent)
            return@Column
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Filled.VideoLibrary, null, tint = Sub, modifier = Modifier.size(64.dp))
                Text("Aucune vidéo", color = Sub)
            }
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(160.dp), contentPadding = PaddingValues(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.testTag("gallery-grid"),
        ) {
            itemsIndexed(items, key = { _, it -> it.key }) { i, item ->
                VideoTile(item, store, Modifier.testTag("gallery-item-" + i).combinedClickable(onClick = { onOpen(item) }))
            }
        }
    }
}

private val thumbCache = mutableStateMapOf<String, Bitmap?>()

@Composable
private fun VideoTile(item: VideoItem, store: ProjectStore, modifier: Modifier) {
    val context = LocalContext.current
    val thumb by produceState(thumbCache[item.key], item.key) {
        if (!thumbCache.containsKey(item.key)) {
            val b = withContext(Dispatchers.IO) {
                if (item.trick) store.loadTrack()?.let { TrickVideo.thumbnail(store, it) } else MediaVideos.thumbnail(context, item)
            }
            thumbCache[item.key] = b
            value = b
        }
    }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(Color(0xFF2A2A2A))) {
            thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Text(
                GalleryLogic.formatDuration(item.durationMs), color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Color(0x99000000), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(item.name.substringBeforeLast('.'), color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val res = GalleryLogic.resolutionLabel(item.width, item.height)
        Text(
            SimpleDateFormat("d MMM yyyy", Locale.FRANCE).format(Date(item.dateMs)) + if (res.isEmpty()) "" else " · " + res,
            color = Sub, fontSize = 11.sp, maxLines = 1,
        )
    }
}

/** Saisie du code (masquée) avant la vidéo du tour : ressemble à un dossier sécurisé ordinaire. */
@Composable
fun CodeDialog(check: (String) -> Boolean, onOk: () -> Unit, onCancel: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Dossier sécurisé") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Saisissez le code pour ouvrir cette vidéo.")
                OutlinedTextField(
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(8); wrong = false },
                    singleLine = true, isError = wrong, label = { Text("Code") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.testTag("code-field"),
                )
                if (wrong) Text("Code incorrect", color = Color(0xFFE53935), fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { if (check(code)) onOk() else wrong = true }, modifier = Modifier.testTag("code-ok")) { Text("OK") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Annuler") } },
    )
}

/**
 * Écran « Analyse de la médiathèque… » : barre indéterminée orange et dossiers réels du téléphone
 * qui défilent, AUCUN pourcentage. Masque le temps de rendu. Appui long = mode show opérateur.
 */
@Composable
fun LibraryScanScreen(folders: List<String>, failed: Boolean, onRetry: () -> Unit, onLongPress: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(450); tick++ } }
    Column(
        Modifier.fillMaxSize().background(Bg).systemBarsPadding().testTag("library-scan")
            .pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) },
    ) {
        Text("Vidéos", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 12.dp))
        if (!failed) LinearProgressIndicator(Modifier.fillMaxWidth(), color = PlayerOrange, trackColor = Color(0x33FF8800))
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (failed) {
                Text("Impossible de lire cette vidéo", color = Color.White, fontSize = 17.sp)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onRetry) { Text("Réessayer") }
            } else {
                Icon(Icons.Filled.VideoLibrary, null, tint = PlayerOrange, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(16.dp))
                Text("Analyse de la médiathèque…", color = Color.White, fontSize = 17.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    "/storage/emulated/0/" + folders[tick % folders.size], color = Sub, fontSize = 12.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("library-scan-folder"),
                )
            }
        }
    }
}
