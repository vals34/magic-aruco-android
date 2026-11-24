package com.vals34.magic.communication

import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Point d'entrée unique des prédictions, qu'elles arrivent par réseau local ou SMS.
 * Au plus [Slot.MAX_SLOTS] emplacements, mis à jour atomiquement.
 */
class PredictionReceiver {
    private val _slots = MutableStateFlow(defaultSlots())
    val slots: StateFlow<List<Slot>> = _slots.asStateFlow()

    fun applyPrediction(raw: String): ApplyResult {
        return when (val parsed = PredictionParser.parse(raw)) {
            is PredictionParser.Outcome.Err -> ApplyResult.Rejected(parsed.reason)
            is PredictionParser.Outcome.Ok -> {
                val incoming = parsed.slot
                val updated = _slots.value.map { slot ->
                    if (slot.index == incoming.index) incoming else slot
                }
                _slots.value = updated
                ApplyResult.Accepted(incoming, updated)
            }
        }
    }

    fun filledSlots(): List<Slot> = Slot.readyForRender(_slots.value) ?: emptyList()

    fun hasRenderableSlots(): Boolean = Slot.readyForRender(_slots.value) != null

    fun reset() {
        _slots.value = defaultSlots()
    }

    private fun defaultSlots(): List<Slot> = List(Slot.MAX_SLOTS) { i ->
        Slot(index = i, markerId = i, type = SlotType.TEXT, content = null)
    }

    sealed class ApplyResult {
        data class Accepted(val slot: Slot, val all: List<Slot>) : ApplyResult()
        data class Rejected(val reason: String) : ApplyResult()
    }
}
