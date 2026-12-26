package com.vals34.magic.ui.receiver

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vals34.magic.MagicDeps
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.data.SlotQuality
import com.vals34.magic.render.AnalysisProgress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

sealed interface AnalysisUi {
    data object NotStarted : AnalysisUi
    data class Running(val fraction: Float) : AnalysisUi
    data class Done(val summary: QualitySummary) : AnalysisUi
    data class Failed(val message: String) : AnalysisUi
}

data class SetupUi(
    val hasBaseVideo: Boolean = false,
    val importing: Boolean = false,
    val analysis: AnalysisUi = AnalysisUi.NotStarted,
    val slots: List<SlotConfig> = SlotConfig.defaults(),
    val message: String? = null,
) {
    val sheetStepDone get() = hasBaseVideo
    val analysisOk get() = (analysis as? AnalysisUi.Done)?.summary?.let { s -> enabledSlots.all { s.forMarker(it.markerId).detectedRatio > 0f } } ?: false
    val enabledSlots get() = slots.filter { it.enabled }
    val readyForShow get() = hasBaseVideo && analysis is AnalysisUi.Done && enabledSlots.isNotEmpty()
}

/** Étapes de préparation du récepteur : vidéo de base, analyse, slots. Tout est persisté par ProjectStore. */
class SetupViewModel(
    private val deps: MagicDeps,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val store = deps.store
    private val _ui = MutableStateFlow(load())
    val ui: StateFlow<SetupUi> = _ui.asStateFlow()
    private var analysisJob: Job? = null

    private fun load() = SetupUi(
        hasBaseVideo = store.hasBaseVideo(),
        analysis = store.loadSummary()?.let { AnalysisUi.Done(it) } ?: AnalysisUi.NotStarted,
        slots = store.loadSlots(),
    )

    fun refresh() { _ui.value = load().copy(message = _ui.value.message) }

    fun importVideo(open: () -> InputStream?) {
        _ui.update { it.copy(importing = true, message = null) }
        viewModelScope.launch {
            val ok = withContext(io) {
                runCatching { open()?.use { store.importBase(it) } != null }.getOrDefault(false)
            }
            _ui.value = load().copy(message = if (ok) "Vidéo importée. Lancez l'analyse." else "Impossible d'importer cette vidéo. La vidéo précédente est conservée.")
        }
    }

    fun onRecorded() {
        // Le déplacement atomique du fichier se fait hors du fil principal (grosse vidéo).
        viewModelScope.launch {
            val ok = withContext(io) { store.commitRecorded() }
            _ui.value = load().copy(message = if (ok) "Vidéo enregistrée. Lancez l'analyse." else "L'enregistrement a échoué. La vidéo précédente est conservée.")
        }
    }

    fun analyze() {
        if (!store.hasBaseVideo()) return
        analysisJob?.cancel()
        _ui.update { it.copy(analysis = AnalysisUi.Running(0f), message = null) }
        analysisJob = viewModelScope.launch {
            deps.analyzer.analyze(Uri.fromFile(store.baseVideo)).collect { p ->
                when (p) {
                    is AnalysisProgress.Running -> _ui.update { it.copy(analysis = AnalysisUi.Running(p.fraction.coerceIn(0f, 1f))) }
                    is AnalysisProgress.Done -> {
                        val wanted = (store.loadSlots().map { it.markerId } + p.report.perMarker.keys).distinct().sorted()
                        val summary = QualitySummary(
                            markers = wanted.map { id -> p.report.perMarker[id]?.let(SlotQuality::of) ?: SlotQuality.missing(id) },
                            warnings = p.report.warnings,
                        )
                        val saved = withContext(io) { runCatching { store.saveAnalysis(p.report.track, summary) } }
                        _ui.update {
                            it.copy(
                                analysis = saved.fold({ AnalysisUi.Done(summary) }, { e -> AnalysisUi.Failed("Enregistrement de l'analyse impossible : ${e.message}") }),
                            )
                        }
                    }
                    is AnalysisProgress.Failed -> _ui.update { it.copy(analysis = AnalysisUi.Failed(p.error.message ?: "Analyse impossible")) }
                }
            }
        }
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        _ui.update { it.copy(analysis = store.loadSummary()?.let { s -> AnalysisUi.Done(s) } ?: AnalysisUi.NotStarted) }
    }

    fun updateSlot(cfg: SlotConfig) {
        val next = withUniqueMarker(_ui.value.slots, cfg)
        store.saveSlots(next)
        _ui.update { it.copy(slots = next) }
    }

    companion object {
        /**
         * Remplace [cfg] dans [slots] ; si son marqueur est déjà pris par un autre emplacement, les deux
         * échangent leurs marqueurs (jamais deux prédictions sur le même marqueur).
         */
        fun withUniqueMarker(slots: List<SlotConfig>, cfg: SlotConfig): List<SlotConfig> {
            val old = slots.firstOrNull { it.slot == cfg.slot }
            return slots.map {
                when {
                    it.slot == cfg.slot -> cfg
                    old != null && it.markerId == cfg.markerId && old.markerId != cfg.markerId -> it.copy(markerId = old.markerId)
                    else -> it
                }
            }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}
