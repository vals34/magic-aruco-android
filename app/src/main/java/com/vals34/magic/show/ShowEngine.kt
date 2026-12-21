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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /** Exécute le rendu de la prédiction persistée. Appels concurrents ignorés (un seul rendu). */
    suspend fun runPending() {
        if (!mutex.tryLock()) return
        try {
            val prediction = store.loadPending() ?: return
            val started = clock()
            val outcome = runCatching { buildRequest(prediction) }
            val request = outcome.getOrElse {
                fail(prediction.id, it.message ?: "Préparation du rendu impossible")
                return
            }
            _state.value = ShowState.Rendering(prediction.id, 0f)
            renderer.render(request).collect { p ->
                when (p) {
                    is RenderProgress.Running -> _state.value = ShowState.Rendering(prediction.id, p.fraction.coerceIn(0f, 1f))
                    is RenderProgress.Done -> {
                        if (p.output.canonicalPath != store.resultVideo.canonicalPath) p.output.copyTo(store.resultVideo, overwrite = true)
                        store.markResult(prediction.id)
                        store.clearPending()
                        _state.value = ShowState.Ready(prediction.id, store.resultVideo)
                        lastRenderMs = clock() - started
                    }
                    is RenderProgress.Failed -> fail(prediction.id, p.error.message ?: p.error.javaClass.simpleName)
                }
            }
            if (_state.value is ShowState.Rendering) fail(prediction.id, "Le rendu s'est arrêté sans résultat")
        } finally {
            mutex.unlock()
        }
    }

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
         * Contenu final de chaque slot actif : valeur envoyée par l'émetteur, sinon valeur par défaut.
         * Si aucun slot actif n'a de valeur (par ex. seul l'emplacement 1 était activé par défaut mais
         * l'émetteur a rempli l'emplacement 2), on utilise les slots explicitement envoyés plutôt que
         * d'échouer sur « Aucun slot à remplir ».
         */
        fun resolveSlots(slots: List<SlotConfig>, prediction: Prediction): List<Triple<SlotConfig, ContentType, String>> {
            val primary = slots.filter { it.enabled }.mapNotNull { cfg ->
                val sent = prediction.slots.firstOrNull { it.slot == cfg.slot }
                val type = sent?.type ?: cfg.type
                val value = sent?.value?.takeIf { it.isNotBlank() } ?: cfg.defaultValue
                if (value.isBlank()) null else Triple(cfg, type, value)
            }
            if (primary.isNotEmpty()) return primary
            val bySlot = slots.associateBy { it.slot }
            return prediction.slots.mapNotNull { sent ->
                val value = sent.value.trim()
                if (value.isBlank()) null
                else Triple(bySlot[sent.slot] ?: SlotConfig(slot = sent.slot, markerId = sent.slot, enabled = true), sent.type, value)
            }
        }
    }
}
