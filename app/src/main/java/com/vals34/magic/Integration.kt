package com.vals34.magic

import android.content.Context
import com.vals34.magic.data.PrefsSettingsStore
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SettingsStore
import com.vals34.magic.link.EmitterEndpoint
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverEndpoint
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.overlay.AssetOverlayFactory
import com.vals34.magic.render.AnalysisProgress
import com.vals34.magic.render.BaseVideoAnalyzer
import com.vals34.magic.render.Media3PredictionRenderer
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.show.RenderService
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.vision.MarkerDetector
import com.vals34.magic.vision.MarkerSheet
import com.vals34.magic.vision.OpenCvArucoDetector
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import java.io.File

/**
 * SEUL point de branchement des modules :vision, :render et :link dans l'appli.
 * INTÉGRATION : quand W1/W2 sont fusionnés, remplacer les « NotYet* » par leurs
 * implémentations (BaseVideoAnalyzer Android, ReceiverEndpoint/EmitterEndpoint réseau).
 */
class AndroidDeps(private val context: Context) : MagicDeps {
    override val store = ProjectStore(File(context.filesDir, "project"))
    override val settings: SettingsStore = PrefsSettingsStore(context)
    // Faces de cartes CC0 + police Caveat (OFL) depuis les assets de l'appli.
    // INTÉGRATION : utiliser l'OverlayFactory de :render si W1 en fournit une meilleure.
    override val overlays: OverlayFactory = AssetOverlayFactory(context)
    override val engine = ShowEngine(store, renderer(), overlays, launcher = { RenderService.start(context) })
    override val analyzer: BaseVideoAnalyzer = NotYetAnalyzer

    override fun renderer(): PredictionRenderer = Media3PredictionRenderer(context)
    override fun receiverEndpoint(): ReceiverEndpoint = NotYetReceiver
    override fun emitterEndpoint(): EmitterEndpoint = NotYetEmitter()
    override fun liveDetector(): MarkerDetector = OpenCvArucoDetector()
    override fun markerBits(id: Int): Array<BooleanArray> = MarkerSheet.markerBits(id)
    override fun parsePairing(payload: String): PairingInfo? = runCatching { PairingInfo.fromQrPayload(payload) }.getOrNull()
}

private const val NOT_YET = "Module :link pas encore intégré dans cette version"

private object NotYetAnalyzer : BaseVideoAnalyzer {
    override fun analyze(source: android.net.Uri): Flow<AnalysisProgress> =
        flowOf(AnalysisProgress.Failed(IllegalStateException("Module :render (analyse) pas encore intégré dans cette version")))
}

private object NotYetReceiver : ReceiverEndpoint {
    override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.Failed(NOT_YET))
    override val predictions: Flow<Prediction> = emptyFlow()
    override suspend fun start(): PairingInfo = throw IllegalStateException(NOT_YET)
    override suspend fun publishStatus(status: ReceiverStatus) = Unit
    override fun stop() = Unit
}

private class NotYetEmitter : EmitterEndpoint {
    override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.Stopped)
    override val receiverStatus: Flow<ReceiverStatus> = emptyFlow()
    override suspend fun connect(pairing: PairingInfo): Result<Unit> = Result.failure(IllegalStateException(NOT_YET))
    override suspend fun connectByCode(code: String): Result<Unit> = Result.failure(IllegalStateException(NOT_YET))
    override suspend fun send(prediction: Prediction): Result<Unit> = Result.failure(IllegalStateException(NOT_YET))
    override fun close() = Unit
}
