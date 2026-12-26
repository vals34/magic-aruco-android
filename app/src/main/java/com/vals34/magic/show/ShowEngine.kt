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
import java.io.File

sealed interface ShowState {
    /** Pas de prédiction en cours : écran neutre. */
    data object Waiting : ShowState
    data class Rendering(val predictionId: String, val fraction: Float) : ShowState
    /** [video] est toujours la vidéo rendue (result.mp4), jamais base.mp4. */
    data class Ready(val predictionId: String, val video: File) : ShowState
    /** Échec : le texte sert à l'affichage, les champs détaillés au rapport. */
    data class Failed(
        val predictionId: String?,
        val message: String,
        val errorType: String? = null,
        val causeType: String? = null,
        val causeMessage: String? = null,
        val errorCodeName: String? = null,
    ) : ShowState
}

/** Échec détaillé (type, message, cause, code ExportException) transporté jusqu'au rapport. */
data class FailureDetails(
    val message: String,
    val errorType: String? = null,
    val causeType: String? = null,
    val causeMessage: String? = null,
    val errorCodeName: String? = null,
)

/** Détails d'une exception, y compris le code lisible de Media3 ExportException. */
fun failureDetailsOf(error: Throwable): FailureDetails {
    val cause = error.cause
    val codeName = runCatching {
        if (error.javaClass.simpleName == "ExportException") {
            error.javaClass.getMethod("getErrorCodeName").invoke(error) as? String
        } else null
    }.getOrNull()
    return FailureDetails(
        message = error.message ?: error.javaClass.simpleName,
        errorType = error.javaClass.simpleName,
        causeType = cause?.javaClass?.simpleName,
        causeMessage = cause?.message,
        errorCodeName = codeName,
    )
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

    /**
     * Verrou des mutations file/résultat (revue 2 PR #9) : sérialise le commit d'un rendu
     * (vérification de la file -> publication -> markResult -> clearPending -> état) face aux
     * submit()/retry()/reset() concurrents. Ainsi une arrivée de B ne peut pas être avalée par
     * le clearPending de A (ni inversement). Ne tenir ce verrou que sur des opérations locales.
     */
    private val commitLock = Any()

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

    /**
     * Soumission d'une prédiction. Décision + mutations (savePending/clearResult/état) se font
     * sous [commitLock] : un commit de rendu en cours ne peut jamais avaler une prédiction
     * fraîchement soumise (revue 2 PR #9). [launcher] est appelé HORS verrou.
     */
    fun submit(prediction: Prediction) {
        val launch = synchronized(commitLock) {
            val current = _state.value
            if (current is ShowState.Rendering && current.predictionId == prediction.id) {
                false // même id déjà en cours de rendu : rien à faire
            } else {
                val existing = store.resultFor(prediction.id)
                if (existing != null && store.loadPending() == null) {
                    _state.value = ShowState.Ready(prediction.id, existing)
                    false // déjà rendu : on l'affiche, on ne relance pas
                } else {
                    store.savePending(prediction)
                    store.clearResult()
                    _state.value = ShowState.Rendering(prediction.id, 0f)
                    true
                }
            }
        }
        if (launch) launcher()
    }

    /**
     * Exécute les rendus en attente. Un seul rendu à la fois ([mutex]) ; chaque transition
     * d'état n'est appliquée que si la prédiction est TOUJOURS celle en attente (voir
     * [renderOnce]). La file est revérifiée APRÈS unlock, DANS LE MÊME contexte : si une
     * prédiction différente de la dernière traitée [last] est arrivée entre-temps (soumission
     * concurrente dont le launcher a heurté le mutex, ou arrivée pendant le commit), elle est
     * traitée ici — sinon elle serait orpheline. Pas de changement de dispatcher : le rendu
     * peut exiger le thread appelant. Si [mutex] est déjà détenu par un autre appel, on sort
     * sans rien arrêter — ce job bouclera de son côté. Un id en échec n'est jamais relancé en
     * boucle (sa prédiction reste en file, mais [last] y est égal → sortie).
     */
    suspend fun runPending() {
        var last: String? = null
        while (true) {
            if (!mutex.tryLock()) return
            try {
                var prediction = store.loadPending()
                while (prediction != null) {
                    last = prediction.id
                    renderOnce(prediction)
                    val next = store.loadPending()
                    if (next == null || next.id == prediction.id) break
                    prediction = next
                }
            } finally {
                mutex.unlock()
            }
            val left = store.loadPending()
            if (left == null || left.id == last) return
        }
    }

    /**
     * Fait échouer la prédiction en attente avec [message] (revue PR #9 : le repli coroutine et
     * le service de premier plan remontent l'erreur du rendu à l'écran au lieu de la seul-loguer,
     * ce qui laissait l'état bloqué sur Rendering). Sans id identifiable, ne fait rien.
     */
    fun failPending(message: String) {
        val id = store.loadPending()?.id ?: (state.value as? ShowState.Rendering)?.predictionId ?: return
        failIfPending(id) { FailureDetails(message) }
    }

    /** Variante qui conserve type, cause et code (ExportException) dans [ShowState.Failed]. */
    fun failPending(error: Throwable) {
        val id = store.loadPending()?.id ?: (state.value as? ShowState.Rendering)?.predictionId ?: return
        failIfPending(id) { failureDetailsOf(error) }
    }

    /**
     * Rend [prediction] dans un fichier d'étape PROPRE à son id (`result-<id>.part.mp4`) : le
     * renderer n'écrit jamais result.mp4 directement. Chaque écriture d'état/fichier n'a lieu
     * que si la prédiction est toujours en attente ; le COMMIT (publication vers result.mp4,
     * markResult, clearPending, état Ready) est atomique sous [commitLock] face à submit().
     */
    private suspend fun renderOnce(prediction: Prediction) {
        val id = prediction.id
        val started = clock()
        val outcome = runCatching { buildRequest(prediction) }
        val request = outcome.getOrNull()
        if (request == null) {
            val e = outcome.exceptionOrNull()
            failIfPending(id) { e?.let { failureDetailsOf(it) } ?: FailureDetails("Préparation du rendu impossible") }
            return
        }
        if (!isPending(id)) return
        var proceed = false
        stateIfPending(id) {
            _state.value = ShowState.Rendering(id, 0f)
            proceed = true
        }
        if (!proceed) return
        var committed = false
        // Exception du renderer (décodeur, Media3…) : remonter l'erreur à l'écran via Failed
        // au lieu de laisser l'état bloqué sur Rendering (revue PR #9).
        try {
            renderer.render(request).collect { p ->
                when (p) {
                    is RenderProgress.Running ->
                        stateIfPending(id) { _state.value = ShowState.Rendering(id, p.fraction.coerceIn(0f, 1f)) }
                    is RenderProgress.Done ->
                        if (isPending(id)) {
                            synchronized(commitLock) {
                                // Révérification SOUS verrou : entre l'isPending et le commit, un
                                // submit(B) concurrent aurait pu prendre la file — B ne doit jamais
                                // être avalé par le clearPending de A (revue 2 PR #9).
                                if (store.loadPending()?.id != id) return@synchronized
                                val target = store.resultVideo
                                if (p.output.canonicalPath != target.canonicalPath) {
                                    // Renommage (instantané, atomique même dossier) si possible, copie
                                    // en repli : le verrou commitLock ne doit jamais contenir d'I/O lourde.
                                    if (!p.output.renameTo(target)) {
                                        p.output.copyTo(target, overwrite = true)
                                        p.output.delete()
                                    }
                                }
                                store.markResult(id)
                                store.clearPending()
                                _state.value = ShowState.Ready(id, target)
                                lastRenderMs = clock() - started
                                committed = true
                            }
                        }
                    is RenderProgress.Failed ->
                        failIfPending(id) { failureDetailsOf(p.error) }
                }
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e // annulation : ne pas masquer
            failIfPending(id) { failureDetailsOf(e) }
            if (!committed) runCatching { request.output.delete() } // pas de résidu d'étape
            return
        }
        if (!committed) runCatching { request.output.delete() } // étape périmée ou échec : pas de résidu
        val stalled = _state.value
        if (stalled is ShowState.Rendering && stalled.predictionId == id && isPending(id)) {
            failIfPending(id) { FailureDetails("Le rendu s'est arrêté sans résultat") }
        }
    }

    private fun isPending(id: String): Boolean = store.loadPending()?.id == id

    /**
     * Transition d'état PROTÉGÉE (revue 2 PR #9) : check-and-set atomique sous [commitLock]
     * face à submit()/retry()/reset() — un résultat périmé (A) ne peut pas écraser l'état
     * d'une prédiction plus récente (B) arrivée entre la vérification et l'écriture.
     * Bloc non suspendable : uniquement des opérations locales rapides.
     */
    private fun stateIfPending(id: String, block: () -> Unit) {
        synchronized(commitLock) {
            if (isPending(id)) block()
        }
    }

    /** Échec seulement si [id] est toujours en attente — pending.json est CONSERVÉ (retry possible). */
    private fun failIfPending(id: String, details: () -> FailureDetails) {
        stateIfPending(id) {
            val d = details()
            _state.value = ShowState.Failed(id, d.message, d.errorType, d.causeType, d.causeMessage, d.errorCodeName)
        }
    }

    /** Diagnostic : dessine les coins suivis dans la vidéo rendue (réglage « Diagnostic »). */
    var debugCorners: () -> Boolean = { false }

    var lastRenderMs: Long? = null
        private set

    fun reset() {
        synchronized(commitLock) {
            store.clearPending()
            store.clearResult()
            _state.value = ShowState.Waiting
        }
    }

    fun retry() {
        val launch = synchronized(commitLock) {
            val pending = store.loadPending() ?: return@synchronized false
            _state.value = ShowState.Rendering(pending.id, 0f)
            true
        }
        if (launch) launcher()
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
            Uri.fromFile(store.baseVideo), track, specs, stagingFile(prediction.id),
            eraseUnassigned = true, debug = debugCorners(),
        )
    }

    /**
     * Fichier d'étape PROPRE à la prédiction (revue 2 PR #9) : deux rendus successives ou un
     * rendu périmé n'écrivent jamais le même fichier, et result.mp4 n'est publié que par le
     * commit. Les ids sont validés en amont ([A-Za-z0-9_-]{1,32}) ; filtrage défensif quand même.
     */
    private fun stagingFile(id: String): File {
        val safe = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "pred" }
        return File(store.dir, "result-$safe.part.mp4")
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
         * Contenu final de chaque emplacement (revues PR #9) : TOUTES les valeurs envoyées par
         * l'émetteur sont d'abord incluses — y compris celles visant un emplacement désactivé ou
         * inconnu, qui ne doivent jamais être perdues — puis complétées par les valeurs par
         * défaut des emplacements actifs non envoyés. Un même emplacement envoyé plusieurs fois
         * ne garde que SA DERNIÈRE valeur (revue 2). Les valeurs vides sont ignorées des deux côtés.
         */
        fun resolveSlots(slots: List<SlotConfig>, prediction: Prediction): List<Triple<SlotConfig, ContentType, String>> {
            val bySlot = slots.associateBy { it.slot }
            // LinkedHashMap : position de première occurrence, DERNIÈRE valeur envoyée gagnante.
            val sentByName = LinkedHashMap<Int, Triple<SlotConfig, ContentType, String>>()
            prediction.slots.forEach { content ->
                val value = content.value.trim()
                if (value.isEmpty()) return@forEach
                val cfg = bySlot[content.slot] ?: SlotConfig(slot = content.slot, markerId = content.slot, enabled = true)
                sentByName[content.slot] = Triple(cfg, content.type, value)
            }
            val sent = sentByName.values.toList()
            val sentSlots = sentByName.keys
            val defaults = slots.filter { it.enabled && it.slot !in sentSlots && it.defaultValue.isNotBlank() }
                .map { Triple(it, it.type, it.defaultValue) }
            return sent + defaults
        }
    }
}
