package com.vals34.magic.ui.receiver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vals34.magic.MagicDeps
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.show.ErrorReport
import com.vals34.magic.show.FailureContext
import com.vals34.magic.show.ShowState
import com.vals34.magic.show.toReceiverStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch

data class ShowUi(
    val pairing: PairingInfo? = null,
    val link: LinkState = LinkState.Stopped,
    val show: ShowState = ShowState.Waiting,
    val linkError: String? = null,
)

/**
 * Mode show du récepteur : ouvre l'écoute (:link), confie chaque prédiction au ShowEngine
 * (persistée puis rendue par le service unique) et renvoie l'état à l'émetteur.
 */
class ShowViewModel(private val deps: MagicDeps) : ViewModel() {
    private val endpoint = deps.receiverEndpoint()
    private val engine = deps.engine
    private val pairing = MutableStateFlow<PairingInfo?>(null)
    private val linkError = MutableStateFlow<String?>(null)

    val ui: StateFlow<ShowUi> = combine(pairing, endpoint.state, engine.state, linkError) { p, l, s, e ->
        ShowUi(p, l, s, e)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ShowUi(show = engine.state.value))

    init {
        viewModelScope.launch {
            runCatching { endpoint.start() }
                .onSuccess { pairing.value = it }
                .onFailure { linkError.value = it.message ?: "Écoute impossible" }
        }
        viewModelScope.launch {
            endpoint.predictions.collect { p ->
                runCatching { engine.submit(p) }
            }
        }
        viewModelScope.launch {
            engine.state.collect { s -> runCatching { endpoint.publishStatus(statusFor(s)) } }
        }
    }

    /** Statut envoyé à l'émetteur ; sur échec, joint un rapport de diagnostic borné et expurgé. */
    private fun statusFor(s: ShowState): ReceiverStatus =
        if (s is ShowState.Failed) {
            val report = ErrorReport.build(
                device = deps.deviceInfo(),
                video = deps.videoInfo(),
                ctx = FailureContext(
                    step = "rendu",
                    errorType = s.errorType ?: "Échec du rendu",
                    message = s.message,
                    causeType = s.causeType,
                    causeMessage = s.causeMessage,
                    errorCodeName = s.errorCodeName,
                    dateIso = java.time.OffsetDateTime.now().format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                ),
                redact = deps.redactionValues(),
            )
            ReceiverStatus.Error(s.message, report)
        } else s.toReceiverStatus()

    /** Nouveau tour : oublie la prédiction et revient à l'écran neutre (l'appairage reste). */
    fun reset() = engine.reset()

    fun retry() = engine.retry()

    /** Le magicien a lancé la vidéo rendue : l'émetteur affiche « En lecture ». */
    fun onPlaying() {
        viewModelScope.launch { runCatching { endpoint.publishStatus(ReceiverStatus.Playing) } }
    }

    override fun onCleared() {
        endpoint.stop()
    }
}
