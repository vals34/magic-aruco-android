package com.vals34.magic.fakes

import android.graphics.Bitmap
import android.net.Uri
import com.vals34.magic.MagicDeps
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SettingsStore
import com.vals34.magic.data.TrackIo
import com.vals34.magic.link.EmitterEndpoint
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverEndpoint
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.render.AnalysisProgress
import com.vals34.magic.render.BaseVideoAnalyzer
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.render.RenderProgress
import com.vals34.magic.render.RenderRequest
import com.vals34.magic.render.TextStyle
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.vision.GrayFrame
import com.vals34.magic.vision.MarkerDetector
import com.vals34.magic.vision.RawDetection
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** track.bin factice : TrackCodec (W1) n'est pas encore implémenté. */
class FakeTrackIo : TrackIo {
    var stored: TrackData? = null
    override fun write(track: TrackData, out: OutputStream) { stored = track; out.write(1) }
    override fun read(input: InputStream): TrackData = stored ?: error("pas de piste")
}

class FakeRenderer(var steps: List<Float> = listOf(0.25f, 0.5f, 1f), var failWith: Throwable? = null) : PredictionRenderer {
    val requests = mutableListOf<RenderRequest>()
    /** Si non null, le rendu attend un élément avant de finir (pour tester les états intermédiaires). */
    var gate: Channel<Unit>? = null
    override fun render(request: RenderRequest): Flow<RenderProgress> = flow {
        requests += request
        for (s in steps) emit(RenderProgress.Running(s))
        gate?.receive()
        val err = failWith
        if (err != null) { emit(RenderProgress.Failed(err)); return@flow }
        request.output.writeText("rendu:" + request.overlays.size)
        emit(RenderProgress.Done(request.output, 10))
    }
}

class FakeAnalyzer(var result: () -> AnalysisProgress) : BaseVideoAnalyzer {
    val sources = mutableListOf<Uri>()
    override fun analyze(source: Uri): Flow<AnalysisProgress> = flow {
        sources += source
        emit(AnalysisProgress.Running(0.5f))
        emit(result())
    }
}

class FakeOverlays : OverlayFactory {
    val calls = mutableListOf<String>()
    override fun text(text: String, style: TextStyle): Bitmap { calls += "T:$text"; return Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
    override fun card(code: String): Bitmap { calls += "C:$code"; return Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
}

class FakeReceiverEndpoint(private val pairing: PairingInfo = samplePairing()) : ReceiverEndpoint {
    override val state = MutableStateFlow<LinkState>(LinkState.Stopped)
    private val incoming = Channel<Prediction>(Channel.UNLIMITED)
    override val predictions: Flow<Prediction> = incoming.receiveAsFlow()
    val published = mutableListOf<ReceiverStatus>()
    var stopped = false
    override suspend fun start(): PairingInfo { state.value = LinkState.Waiting(pairing); return pairing }
    override suspend fun publishStatus(status: ReceiverStatus) { published += status }
    override fun stop() { stopped = true; state.value = LinkState.Stopped }
    fun deliver(p: Prediction) { state.value = LinkState.Connected("émetteur"); incoming.trySend(p) }
}

class FakeEmitterEndpoint : EmitterEndpoint {
    override val state = MutableStateFlow<LinkState>(LinkState.Stopped)
    override val receiverStatus = MutableSharedFlow<ReceiverStatus>(replay = 1)
    val sent = mutableListOf<Prediction>()
    var connectResult: Result<Unit> = Result.success(Unit)
    var sendResult: Result<Unit> = Result.success(Unit)
    var duringSend: (() -> Unit)? = null
    var lastCode: String? = null
    var lastPairing: PairingInfo? = null
    override suspend fun connect(pairing: PairingInfo): Result<Unit> { lastPairing = pairing; return connectResult.also { onConnect(it) } }
    override suspend fun connectByCode(code: String): Result<Unit> { lastCode = code; return connectResult.also { onConnect(it) } }
    private fun onConnect(r: Result<Unit>) { if (r.isSuccess) state.value = LinkState.Connected("récepteur") }
    override suspend fun send(prediction: Prediction): Result<Unit> {
        duringSend?.invoke()
        if (sendResult.isSuccess) sent += prediction
        return sendResult
    }
    override fun close() { state.value = LinkState.Stopped }
}

class FakeDetector(var ids: List<Int> = emptyList()) : MarkerDetector {
    override fun detect(frame: GrayFrame): List<RawDetection> = emptyList()
}

fun samplePairing() = PairingInfo("192.168.1.20", 8742, "482915", ByteArray(32) { it.toByte() })

/** Grille 8x8 fixe (bordure noire + motif) : sert uniquement à dessiner les écrans en test. */
fun sampleBits(@Suppress("UNUSED_PARAMETER") id: Int): Array<BooleanArray> =
    Array(8) { y -> BooleanArray(8) { x -> x == 0 || y == 0 || x == 7 || y == 7 || ((x * 7 + y * 3 + id) % 3 == 0) } }

class FakeDeps(
    dir: File,
    override val settings: SettingsStore = InMemorySettingsStore(),
    val trackIo: FakeTrackIo = FakeTrackIo(),
    val fakeRenderer: FakeRenderer = FakeRenderer(),
    val fakeOverlays: FakeOverlays = FakeOverlays(),
    var analyzerResult: () -> AnalysisProgress = { AnalysisProgress.Failed(IllegalStateException("non configuré")) },
) : MagicDeps {
    override val store = ProjectStore(dir, trackIo)
    override val overlays: OverlayFactory = fakeOverlays
    override val engine = ShowEngine(store, fakeRenderer, fakeOverlays)
    override val analyzer = FakeAnalyzer { analyzerResult() }
    val receiver = FakeReceiverEndpoint()
    val emitter = FakeEmitterEndpoint()
    var pairingParser: (String) -> PairingInfo? = { if (it.startsWith("magic://")) samplePairing() else null }
    override fun receiverEndpoint(): ReceiverEndpoint = receiver
    override fun emitterEndpoint(): EmitterEndpoint = emitter
    override fun liveDetector(): MarkerDetector = FakeDetector()
    override fun markerBits(id: Int): Array<BooleanArray> = sampleBits(id)
    override fun parsePairing(payload: String): PairingInfo? = pairingParser(payload)
    override fun renderer(): PredictionRenderer = fakeRenderer
}
