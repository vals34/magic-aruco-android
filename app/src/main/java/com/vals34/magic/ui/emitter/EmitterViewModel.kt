package com.vals34.magic.ui.emitter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vals34.magic.MagicDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.PredictionRules
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.overlay.Cards
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Delivery { NONE, SENDING, RECEIVED, FAILED }

data class EmitterUi(
    val link: LinkState = LinkState.Stopped,
    val connecting: Boolean = false,
    val connectError: String? = null,
    val selectedSlot: Int = 0,
    val contents: Map<Int, SlotContent> = emptyMap(),
    val delivery: Delivery = Delivery.NONE,
    val deliveryError: String? = null,
    val lastSent: Prediction? = null,
    val receiver: ReceiverStatus? = null,
    /** Le dernier rendu a échoué (posé par ReceiverStatus.Error, effacé quand un renvoi est accepté). */
    val renderFailed: Boolean = false,
    /** Temps restant estimé pendant un rendu (« 7 s », « Presque prêt »…), null sinon. */
    val eta: String? = null,
    /** Décompte d'envoi automatique de carte (ms restantes), null si aucun décompte. */
    val autoSendRemainingMs: Long? = null,
) {
    val connected get() = link is LinkState.Connected
    val canSend get() = connected && contents.isNotEmpty() && delivery != Delivery.SENDING
}

/** Téléphone discret : appairage, saisie rapide, envoi, suivi du récepteur, rejouer / remettre à zéro. */
class EmitterViewModel(
    deps: MagicDeps,
    private val newId: () -> String = { PredictionRules.newId() },
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) : ViewModel() {
    private val endpoint = deps.emitterEndpoint()
    private val parse = deps::parsePairing
    private val settings = deps.settings
    private val _ui = MutableStateFlow(EmitterUi())
    val ui: StateFlow<EmitterUi> = _ui.asStateFlow()

    // Suivi du temps restant de rendu (émetteur seulement).
    private var renderStartMs: Long? = null
    private var lastShownSeconds: Int? = null
    private var lastRenderMs: Long? = settings.settings.value.lastRenderMs
    // Décompte d'envoi automatique de carte (2 s).
    private var autoSendJob: kotlinx.coroutines.Job? = null

    init {
        viewModelScope.launch {
            endpoint.state.collect { s ->
                _ui.update { it.copy(link = s) }
                if (s !is LinkState.Connected) {
                    cancelAutoSend()
                    resetEta()
                }
            }
        }
        viewModelScope.launch {
            endpoint.receiverStatus.collect { s ->
                val etaUpdate = etaFor(s)
                _ui.update {
                    it.copy(
                        receiver = s,
                        renderFailed = when (s) {
                            is ReceiverStatus.Error -> true
                            is ReceiverStatus.Rendering, ReceiverStatus.Ready, ReceiverStatus.Playing -> false
                            else -> it.renderFailed
                        },
                        eta = etaUpdate,
                    )
                }
            }
        }
    }

    private fun etaFor(s: ReceiverStatus): String? {
        val t = now()
        return when (s) {
            is ReceiverStatus.Rendering -> {
                val start = renderStartMs ?: t.also { renderStartMs = it }
                val res = RenderEta.estimate(
                    elapsedMs = (t - start).coerceAtLeast(0L),
                    fraction = s.fraction,
                    lastRenderMs = lastRenderMs,
                    previousSeconds = lastShownSeconds,
                )
                lastShownSeconds = res.seconds
                res.text
            }
            ReceiverStatus.Ready -> {
                renderStartMs?.let { start ->
                    val duration = (t - start).coerceAtLeast(0L)
                    lastRenderMs = duration
                    persistLastRender(duration)
                }
                renderStartMs = null
                lastShownSeconds = null
                null
            }
            is ReceiverStatus.Error, ReceiverStatus.Playing, ReceiverStatus.Idle -> {
                renderStartMs = null
                lastShownSeconds = null
                null
            }
        }
    }

    /** Écriture hors du fil principal : durée du dernier rendu conservée entre deux lancements. */
    private fun persistLastRender(durationMs: Long) {
        viewModelScope.launch(ioDispatcher) {
            settings.update { it.copy(lastRenderMs = durationMs) }
        }
    }

    private fun resetEta() {
        renderStartMs = null
        lastShownSeconds = null
        _ui.update { if (it.eta != null) it.copy(eta = null) else it }
    }

    fun connectQr(payload: String) {
        val info = parse(payload)
        if (info == null) {
            _ui.update { it.copy(connectError = "QR non reconnu : scannez le QR affiché par le récepteur") }
            return
        }
        connect { endpoint.connect(info) }
    }

    fun connectCode(code: String) {
        val digits = code.filter(Char::isDigit)
        if (digits.length != 6) {
            _ui.update { it.copy(connectError = "Le code fait 6 chiffres") }
            return
        }
        connect { endpoint.connectByCode(digits) }
    }

    private fun connect(block: suspend () -> Result<Unit>) {
        _ui.update { it.copy(connecting = true, connectError = null) }
        viewModelScope.launch {
            val r = runCatching { block() }.getOrElse { Result.failure(it) }
            _ui.update {
                it.copy(connecting = false, connectError = r.exceptionOrNull()?.let { e -> e.message ?: "Connexion impossible" })
            }
        }
    }

    fun selectSlot(slot: Int) = _ui.update { it.copy(selectedSlot = slot.coerceIn(0, 3)) }

    fun pickCard(code: String) {
        put(ContentType.CARD, Cards.normalize(code))
        val only = _ui.value.contents.values.singleOrNull()
        val auto = settings.settings.value.autoSendCard
        if (auto && only != null && only.type == ContentType.CARD && _ui.value.connected) startAutoSend()
        else cancelAutoSend()
    }

    fun setText(text: String) {
        put(ContentType.TEXT, text.filterNot { it.isISOControl() }.take(MAX_TEXT))
        cancelAutoSend()
    }

    fun setNumber(n: String) {
        put(ContentType.NUMBER, n.filter { it.isDigit() || it == '-' || it == ',' || it == '.' }.take(12))
        cancelAutoSend()
    }

    private fun put(type: ContentType, value: String) = _ui.update {
        val slot = it.selectedSlot
        val next = if (value.isBlank()) it.contents - slot else it.contents + (slot to SlotContent(slot, type, value))
        it.copy(contents = next)
    }

    fun clearSlot() {
        _ui.update { it.copy(contents = it.contents - it.selectedSlot) }
        cancelAutoSend()
    }

    /** Décompte de 2 s pour l'envoi automatique d'une carte : grand bouton « Annuler » côté écran. */
    private fun startAutoSend() {
        autoSendJob?.cancel()
        _ui.update { it.copy(autoSendRemainingMs = AUTO_SEND_MS) }
        autoSendJob = viewModelScope.launch {
            var remaining = AUTO_SEND_MS
            while (remaining > 0) {
                val step = minOf(100L, remaining)
                delay(step)
                remaining -= step
                if (remaining > 0) _ui.update { it.copy(autoSendRemainingMs = remaining) }
            }
            autoSendJob = null
            _ui.update { it.copy(autoSendRemainingMs = null) }
            sendInternal()
        }
    }

    /** Annule le décompte en cours (bouton « Annuler », changement de carte, sortie d'écran, coupure). */
    fun cancelAutoSend() {
        autoSendJob?.cancel()
        autoSendJob = null
        if (_ui.value.autoSendRemainingMs != null) _ui.update { it.copy(autoSendRemainingMs = null) }
    }

    /** Appelé quand l'écran quitte le premier plan ou est quitté : le décompte s'annule. */
    fun onStop() = cancelAutoSend()

    fun send() {
        cancelAutoSend()
        sendInternal()
    }

    private fun sendInternal() {
        val s = _ui.value
        if (!s.canSend) return
        val normalized = s.contents.values.sortedBy { it.slot }.map { sc ->
            when (sc.type) {
                ContentType.NUMBER -> sc.copy(value = sc.value.trim().trimEnd('.', ','))
                ContentType.TEXT -> sc.copy(value = sc.value.filterNot { it.isISOControl() }.trim())
                ContentType.CARD -> sc.copy(value = Cards.normalize(sc.value))
            }
        }
        deliver(Prediction(newId(), normalized))
    }

    /**
     * Renvoie la dernière prédiction. Si la vidéo est déjà prête (aucune erreur de rendu retenue),
     * même identifiant : le récepteur réaffiche sans refaire le rendu, même après une coupure
     * réseau. Si le dernier rendu a échoué, nouvel identifiant avec le même contenu : le récepteur
     * ne déduplique pas (le rejet sur `seenIds` ferait croire à un succès) et un récepteur 0.7.0
     * accepte aussi un nouvel id. L'erreur retenue n'est effacée que quand un renvoi est accepté.
     */
    fun replay() {
        val ui = _ui.value
        val last = ui.lastSent ?: return
        if (ui.delivery == Delivery.SENDING) return
        deliver(if (ui.renderFailed) last.copy(id = newId()) else last)
    }

    private fun deliver(p: Prediction) {
        val previousFailed = _ui.value.renderFailed
        // Nouveau rendu : l'estimation repart de zéro (la durée du dernier rendu est conservée).
        renderStartMs = null
        lastShownSeconds = null
        // Remis à false AVANT l'envoi : une erreur qui arrive pendant l'envoi reste vraie.
        _ui.update {
            it.copy(
                delivery = Delivery.SENDING,
                deliveryError = null,
                renderFailed = false,
                eta = null,
            )
        }
        viewModelScope.launch {
            val r = runCatching { endpoint.send(p) }.getOrElse { Result.failure(it) }
            _ui.update {
                if (r.isSuccess) it.copy(delivery = Delivery.RECEIVED, lastSent = p)
                else it.copy(
                    delivery = Delivery.FAILED,
                    deliveryError = explainSendError(r.exceptionOrNull()),
                    renderFailed = previousFailed || it.renderFailed,
                )
            }
        }
    }

    /** Nouveau tour : efface la saisie et le suivi (la connexion reste ouverte). */
    fun reset() = _ui.update { EmitterUi(link = it.link) }

    override fun onCleared() = endpoint.close()

    companion object {
        const val MAX_TEXT = 40
        const val AUTO_SEND_MS = 2_000L

        /**
         * Message clair pour le magicien : ce qui ne va pas et quoi faire.
         * Les raisons de :link sont courtes (« identifiant invalide », « code carte invalide »…).
         */
        fun explainSendError(e: Throwable?): String {
            val reason = e?.message?.trim().orEmpty()
            return when (reason) {
                "identifiant invalide" -> "erreur interne de l'émetteur (identifiant de prédiction refusé). Mettez l'appli à jour sur les deux téléphones."
                "aucun slot" -> "aucun choix à envoyer. Choisissez une carte, un texte ou un nombre."
                "code carte invalide" -> "carte non reconnue. Choisissez une carte dans la grille."
                "nombre invalide" -> "nombre non reconnu. Tapez seulement des chiffres (virgule ou point acceptés)."
                "contenu vide" -> "le choix est vide. Remplissez l'emplacement avant d'envoyer."
                "contenu trop long" -> "le texte est trop long. Raccourcissez-le."
                "caractère de contrôle" -> "le texte contient un caractère interdit. Retapez-le."
                "slot hors limites", "trop de slots", "slot en double" -> "emplacements incorrects ($reason). Touchez « Remettre à zéro » puis refaites le choix."
                "prédiction vide" -> "le récepteur n'a rien reçu. Renvoyez le choix."
                "pas connecté" -> "émetteur non connecté au téléphone de show. Reconnectez-vous avec le QR ou le code."
                "" -> "envoi impossible. Vérifiez que les deux téléphones sont sur le même Wi-Fi (ou partage de connexion), puis renvoyez."
                else -> reason
            }
        }

        /** Explique en français clair une erreur renvoyée par le téléphone récepteur. */
        fun explainReceiverError(message: String): String = when (message.trim()) {
            "Pas de vidéo de base" -> "aucune vidéo de base sur le récepteur. Importez ou filmez une vidéo dans ctl."
            "Vidéo non analysée" -> "la vidéo du récepteur n'est pas encore analysée. Lancez l'analyse dans ctl."
            "Aucun slot à remplir" -> "aucun emplacement actif ne correspond. Vérifiez les emplacements dans ctl → Prédictions."
            else -> message
        }
    }
}
