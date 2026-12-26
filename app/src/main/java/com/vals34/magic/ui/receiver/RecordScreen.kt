package com.vals34.magic.ui.receiver

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.ui.components.Dot
import com.vals34.magic.ui.theme.Bad
import com.vals34.magic.ui.theme.Ok
import com.vals34.magic.ui.theme.Warn
import com.vals34.magic.vision.Quad
import kotlin.math.hypot
import com.vals34.magic.vision.GrayFrame
import com.vals34.magic.vision.MarkerDetector
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/**
 * Seuil d'alerte en direct : les vidéos de test montrent des marqueurs de ~26-32 px mal détectés ;
 * on prévient dès ~55 px (équivalent 1080p), avant le seuil rouge de 40 px du rapport d'analyse.
 */
const val MIN_LIVE_SIDE_PX = 55f

/**
 * Choix de qualité vidéo et repli du tournage. Le FHD reste prioritaire ; s'il n'est pas offert
 * par la caméra, on descend vers HD puis SD (et on remonte si aucune qualité inférieure n'existe).
 * Aucune qualité/caméra compatible -> message affiché dans l'écran, jamais de fermeture de l'app.
 */
object CameraSetup {
    const val UNAVAILABLE_MESSAGE =
        "Aucune caméra ou qualité vidéo compatible n'est disponible pour filmer sur cet appareil."

    /** Ordre de préférence : FHD d'abord, puis HD, puis SD. */
    val PREFERRED_QUALITIES: List<Quality> = listOf(Quality.FHD, Quality.HD, Quality.SD)

    fun qualitySelector(): QualitySelector =
        QualitySelector.fromOrderedList(PREFERRED_QUALITIES, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))

    /**
     * Tente d'abord le montage complet (aperçu + vidéo + analyse de guidage), puis sans l'analyse.
     * Toute exception est rattrapée : Result.failure contient la cause, l'appelant affiche
     * [UNAVAILABLE_MESSAGE].
     */
    fun <T> bindWithGuidance(guided: () -> T, withoutGuidance: () -> T): Result<T> =
        runCatching(guided).recoverCatching { withoutGuidance() }
}

/** Côté moyen du quad, ramené à une image dont le petit côté fait 1080 px (l'analyse tourne en basse résolution). */
fun apparentSide1080(q: Quad, frameW: Int, frameH: Int): Float {
    val p = q.points()
    val mean = (0 until 4).map { i -> hypot(p[i].x - p[(i + 1) % 4].x, p[i].y - p[(i + 1) % 4].y) }.average().toFloat()
    return mean * 1080f / minOf(frameW, frameH).coerceAtLeast(1)
}

/** Bandeau de guidage par-dessus l'aperçu caméra (sans état CameraX : capturable en test). */
@Composable
fun RecordOverlay(
    expected: List<Int>,
    /** Marqueurs vus -> côté apparent en px ramené à une vidéo 1080p. */
    detected: Map<Int, Float>,
    detectorAvailable: Boolean,
    recording: Boolean,
    locked: Boolean,
    elapsedS: Long,
    onLock: () -> Unit,
    onRecord: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0x99000000)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                for (id in expected) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val side = detected[id]
                        val small = side != null && side < MIN_LIVE_SIDE_PX
                        Dot(if (side == null) Bad else if (small) Warn else Ok)
                        Text(if (small) "${com.vals34.magic.markerLabel(id)} trop petit" else com.vals34.magic.markerLabel(id), color = Color.White)
                    }
                }
            }
            Text(
                when {
                    !detectorAvailable -> "Détection en direct indisponible : vérifiez vous-même que les marqueurs sont bien visibles."
                    expected.any { id -> detected[id]?.let { it < MIN_LIVE_SIDE_PX } == true } ->
                        "Marqueur trop petit à l'écran (moins de ${MIN_LIVE_SIDE_PX.toInt()} px) : rapprochez-vous ou imprimez-le plus grand."
                    expected.all { it in detected } -> "Tous les marqueurs sont vus."
                    else -> "Cadrez pour que chaque point passe au vert."
                },
                color = Color.White, style = MaterialTheme.typography.bodySmall,
            )
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = locked, onClick = onLock, label = { Text(if (locked) "Expo/mise au point verrouillées" else "Verrouiller expo/mise au point", color = Color.White) })
                if (recording) Text("● %d:%02d".format(elapsedS / 60, elapsedS % 60), color = Bad)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onBack, enabled = !recording, modifier = Modifier.weight(1f).height(56.dp)) { Text("Retour", color = Color.White) }
                Button(
                    onClick = onRecord, modifier = Modifier.weight(1f).height(56.dp),
                    colors = if (recording) ButtonDefaults.buttonColors(containerColor = Bad) else ButtonDefaults.buttonColors(),
                ) { Text(if (recording) "Arrêter" else "Filmer") }
            }
        }
    }
}

/**
 * Tournage de la vidéo de base. Repris du sample android/camera-samples « CameraXVideo »
 * (Preview + VideoCapture<Recorder> + FileOutputOptions), avec en plus une ImageAnalysis
 * qui passe le plan Y au détecteur ArUco de :vision pour le guidage en direct, et un
 * verrouillage AE/AWB (Camera2Interop) + mise au point fixée au centre.
 */
@OptIn(ExperimentalCamera2Interop::class)
@SuppressLint("MissingPermission")
@Composable
fun RecordRoute(store: ProjectStore, expected: List<Int>, detectorFactory: () -> MarkerDetector, onRecorded: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val audio = remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r[Manifest.permission.CAMERA] == true
        audio.value = r[Manifest.permission.RECORD_AUDIO] == true
    }
    LaunchedEffect(Unit) {
        audio.value = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    if (!granted) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("L'appareil photo est nécessaire pour filmer la vidéo de base.")
            Button(onClick = { launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }) { Text("Autoriser") }
            OutlinedButton(onClick = onBack) { Text("Retour") }
        }
        return
    }

    var detected by remember { mutableStateOf(emptyMap<Int, Float>()) }
    var detectorOk by remember { mutableStateOf(true) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var locked by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val previewView = remember { PreviewView(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val recorder = remember { Recorder.Builder().setQualitySelector(CameraSetup.qualitySelector()).build() }
    val videoCapture = remember { VideoCapture.withOutput(recorder) }

    DisposableEffect(owner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val detector = runCatching(detectorFactory).getOrNull()
        var lastRun = 0L
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrElse {
                cameraError = CameraSetup.UNAVAILABLE_MESSAGE
                return@addListener
            }
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(analysisExecutor) { image ->
                image.use {
                    val now = System.currentTimeMillis()
                    if (detector == null || now - lastRun < 200) return@use
                    lastRun = now
                    val plane = it.planes[0]
                    val buf = plane.buffer
                    val bytes = ByteArray(buf.remaining()).also { b -> buf.get(b) }
                    val frame = GrayFrame(it.width, it.height, bytes, plane.rowStride)
                    runCatching { detector.detect(frame) }
                        .onSuccess { d -> detected = d.associate { x -> x.id to apparentSide1080(x.corners, it.width, it.height) } }
                        .onFailure { detectorOk = false }
                }
            }
            CameraSetup.bindWithGuidance(
                guided = {
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture, analysis)
                },
                withoutGuidance = {
                    // Appareils LEGACY : 3 cas d'usage impossibles ensemble -> sans guidage.
                    detectorOk = false
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture)
                },
            ).onSuccess { cam ->
                camera = cam
                cameraError = null
            }.onFailure {
                camera = null
                detectorOk = false
                runCatching { provider.unbindAll() }
                cameraError = CameraSetup.UNAVAILABLE_MESSAGE
            }
        }, ContextCompat.getMainExecutor(context))
        if (detector == null) detectorOk = false
        onDispose {
            recording?.stop()
            runCatching { providerFuture.get().unbindAll() }
            analysisExecutor.shutdown()
        }
    }
    LaunchedEffect(recording) {
        elapsed = 0
        while (recording != null) { delay(1000); elapsed++ }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        cameraError?.let { message ->
            Text(
                message, color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(24.dp).testTag("camera-error"),
            )
        }
        RecordOverlay(
            expected = expected, detected = detected, detectorAvailable = detectorOk, recording = recording != null,
            locked = locked, elapsedS = elapsed,
            onLock = {
                val cam = camera ?: return@RecordOverlay
                locked = !locked
                val c2 = Camera2CameraControl.from(cam.cameraControl)
                c2.captureRequestOptions = CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, locked)
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, locked)
                    .build()
                if (locked) {
                    val point = previewView.meteringPointFactory.createPoint(previewView.width / 2f, previewView.height / 2f)
                    cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).disableAutoCancel().build())
                } else {
                    cam.cameraControl.cancelFocusAndMetering()
                }
            },
            onRecord = record@{
                if (cameraError != null) return@record
                val current = recording
                if (current != null) {
                    current.stop()
                    recording = null
                } else {
                    val out = FileOutputOptions.Builder(store.recordingTarget()).build()
                    recording = recorder.prepareRecording(context, out)
                        .apply { if (audio.value) withAudioEnabled() }
                        .start(ContextCompat.getMainExecutor(context)) { e ->
                            if (e is VideoRecordEvent.Finalize) {
                                recording = null
                                if (!e.hasError()) onRecorded()
                            }
                        }
                }
            },
            onBack = onBack,
        )
    }
}
