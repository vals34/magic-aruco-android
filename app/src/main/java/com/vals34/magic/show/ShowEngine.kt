package com.vals34.magic.show

import android.graphics.Bitmap
import android.net.Uri
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.render.RenderProgress
import com.vals34.magic.render.RenderRequest
import com.vals34.magic.render.SlotOverlaySpec
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ShowState {
    /** Pas de prédiction en cours : écran neutre. */
    data object Waiting : ShowState
    data class Rendering(val predictionId: String, val fraction: Float) : ShowState
    /** [video] est toujours la vidéo rendue (result.mp4), jamais base.mp4. */
    data class Ready(val predictionId: String, val video: File) : ShowState
    data class Failed(val predictionId: String?, val message: String) : ShowState
}

fun ShowState.toReceiverStatus(): ReceiverStatus = when (this) {
    ShowState.Waiting -> ReceiverStatus.Idle
    is ShowState.Rendering -> ReceiverStatus.Rendering(fraction)
    is ShowState.Ready -> ReceiverStatus.Ready
    is ShowState.Failed -> ReceiverStatus.Error(message)
}

/**
 * Machine d'état du mode show côté récepteur : prédiction reçue → persistée →
 * UN SEUL rendu (lancé par le service de premier plan via [launcher]) → prête.
 * Remplace RenderForegroundService + RenderWorker de la 0.5.1 (double lancement).
 */
class ShowEngine(
    private val store: ProjectStore,
    private val renderer: PredictionRenderer,
    private val overlays: OverlayFactory,
    /** Démarre l'exécution de [runPending] (service de premier plan en prod, coroutine en test). */
    var launcher: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<ShowState>(ShowState.Waiting)
    val state: StateFlow<ShowState> = _state
    private val mutex = Mutex()

    /** Au démarrage de l'appli : reprend une prédiction en attente ou réaffiche le dernier résultat. */
    fun restore() {
        val pending = store.loadPending()
        if (pending != null) {
            _state.value = ShowState.Rendering(pending.id, 0f)
            launcher()
            return
        }
        val id = store.lastResultId()
        val file = store.resultFor(id)
        _state.value = if (id != null && file != null) ShowState.Ready(id, file) else ShowState.Waiting
    }

    fun submit(prediction: Prediction) {
        val current = _state.value
        if (current is ShowState.Rendering && current.predictionId == prediction.id) return
        val existing = store.resultFor(prediction.id)
        if (existing != null && store.loadPending() == null) {
            _state.value = ShowState.Ready(prediction.id, existing)
            return
        }
        store.savePending(prediction)
        store.clearResult()
        _state.value = ShowState.Rendering(prediction.id, 0f)
        launcher()
    }

    /**
     * Exécute le rendu de la prédiction persistée. Appels concurrents ignorés (un seul rendu).
     * Toute transition d'état (Running/Done/Failed, y compris l'échec de buildRequest) n'est
     * appliquée que si la prédiction est TOUJOURS celle en attente : si une nouvelle prédiction
     * arrive pendant un rendu, le résultat de l'ancienne est entièrement ignoré (ni copie, ni
     * markResult, ni clearPending, ni changement d'état) et la boucle reprend avec la dernière
     * prédiction en attente. Un id en échec n'est jamais relancé en boucle. Après unlock, la
     * file est revérifiée pour couvrir une arrivée concurrente survenue pendant le rendu.
     */
    suspend fun runPending() {
        if (!mutex.tryLock()) return
        var lastAttempted: String? = null
        try {
            var prediction = store.loadPending()
            while (prediction != null) {
                lastAttempted = prediction.id
                renderOnce(prediction)
                val next = store.loadPending()
                if (next == null || next.id == prediction.id) break
                prediction = next
            }
        } finally {
            mutex.unlock()
        }
        // Revérifier la file après unlock : une prédiction soumise pendant notre rendu (dont le
        // launcher a heurté le mutex) serait sinon perdue. Repli sur Dispatchers.Default.
        val leftover = store.loadPending()
        if (leftover != null && leftover.id != lastAttempted) {
            withContext(Dispatchers.Default) { runPending() }
        }
    }

    /** Rend [prediction] ; chaque écriture d'état/fichier n'a lieu que si elle est toujours en attente. */
    private suspend fun renderOnce(prediction: Prediction) {
        val id = prediction.id
        val started = clock()
        val outcome = runCatching { buildRequest(prediction) }
        val request = outcome.getOrNull()
        if (request == null) {
            if (isPending(id)) fail(id, outcome.exceptionOrNull()?.message ?: "Préparation du rendu impossible")
            return
        }
        if (!isPending(id)) return
        _state.value = ShowState.Rendering(id, 0f)
        renderer.render(request).collect { p ->
            when (p) {
                is RenderProgress.Running ->
                    if (isPending(id)) _state.value = ShowState.Rendering(id, p.fraction.coerceIn(0f, 1f))
                is RenderProgress.Done ->
                    if (isPending(id)) {
                        if (p.output.canonicalPath != store.resultVideo.canonicalPath) p.output.copyTo(store.resultVideo, overwrite = true)
                        store.markResult(id)
                        store.clearPending()
                        _state.value = ShowState.Ready(id, store.resultVideo)
                        lastRenderMs = clock() - started
                    }
                is RenderProgress.Failed ->
                    if (isPending(id)) fail(id, p.error.message ?: p.error.javaClass.simpleName)
            }
        }
        val stalled = _state.value
        if (stalled is ShowState.Rendering && stalled.predictionId == id && isPending(id)) {
            fail(id, "Le rendu s'est arrêté sans résultat")
        }
    }

    private fun isPending(id: String): Boolean = store.loadPending()?.id == id

    /** Diagnostic : dessine les coins suivis dans la vidéo rendue (réglage « Diagnostic »). */
    var debugCorners: () -> Boolean = { false }

    var lastRenderMs: Long? = null
        private set

    fun reset() {
        store.clearPending()
        store.clearResult()
        _state.value = ShowState.Waiting
    }

    private fun fail(id: String?, message: String) {
        // On garde pending.json : l'utilisateur peut relancer (ou l'émetteur renvoyer).
        _state.value = ShowState.Failed(id, message)
    }

    fun retry() {
        val pending = store.loadPending() ?: return
        _state.value = ShowState.Rendering(pending.id, 0f)
        launcher()
    }

    internal fun buildRequest(prediction: Prediction): RenderRequest {
        require(store.hasBaseVideo()) { "Pas de vidéo de base" }
        val track: TrackData = store.loadTrack() ?: error("Vidéo non analysée")
        val resolved = resolveSlots(store.loadSlots(), prediction)
        val ids = assignMarkers(resolved.map { it.first }, track.markerIds())
        val specs = resolved.mapIndexed { i, (cfg, type, value) ->
            SlotOverlaySpec(cfg.placement().copy(markerId = ids[i]), bitmapFor(type, value))
        }
        require(specs.isNotEmpty()) { "Aucun slot à remplir" }
        return RenderRequest(
            Uri.fromFile(store.baseVideo), track, specs, File(store.dir, "result.part.mp4"),
            eraseUnassigned = true, debug = debugCorners(),
        )
    }

    private fun bitmapFor(type: ContentType, value: String): Bitmap = when (type) {
        ContentType.CARD -> overlays.card(value)
        ContentType.TEXT, ContentType.NUMBER -> overlays.text(value)
    }

    companion object {
        /**
         * Un marqueur par emplacement (régression du test réel du 17/12 : deux prédictions dessinées
         * sur le même marqueur). Si deux emplacements visent le même identifiant, le second prend
         * son identifiant par défaut (n° d'emplacement) s'il est libre et vu à l'analyse, sinon le
         * premier identifiant vu et libre.
         */
        fun assignMarkers(slots: List<SlotConfig>, seen: Set<Int>): List<Int> {
            val used = HashSet<Int>()
            return slots.map { cfg ->
                val id = when {
                    cfg.markerId !in used -> cfg.markerId
                    cfg.slot !in used && cfg.slot in seen -> cfg.slot
                    else -> seen.sorted().firstOrNull { it !in used } ?: cfg.markerId
                }
                used += id
                id
            }
        }

        /**
         * Contenu final de chaque emplacement (revue PR #9) : TOUTES les valeurs envoyées par
         * l'émetteur sont d'abord incluses — y compris celles visant un emplacement désactivé ou
         * inconnu, qui ne doivent jamais être perdues — puis complétées par les valeurs par
         * défaut des emplacements actifs non envoyés. Les valeurs vides sont ignorées des deux côtés.
         */
        fun resolveSlots(slots: List<SlotConfig>, prediction: Prediction): List<Triple<SlotConfig, ContentType, String>> {
            val bySlot = slots.associateBy { it.slot }
            val sent = prediction.slots.mapNotNull { content ->
                val value = content.value.trim()
                if (value.isEmpty()) null
                else Triple(
                    bySlot[content.slot] ?: SlotConfig(slot = content.slot, markerId = content.slot, enabled = true),
                    content.type,
                    value,
                )
            }
            val sentSlots = sent.map { it.first.slot }.toSet()
            val defaults = slots.filter { it.enabled && it.slot !in sentSlots && it.defaultValue.isNotBlank() }
                .map { Triple(it, it.type, it.defaultValue) }
            return sent + defaults
        }
    }
}
