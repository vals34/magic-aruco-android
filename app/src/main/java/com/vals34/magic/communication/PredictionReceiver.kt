package com.vals34.magic.communication

import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Point d'entrée unique des prédictions, qu'elles arrivent par réseau local ou SMS.
 *
 * Format visé (à figer) : `slot=<0-3>;type=TEXT|CARD;content=...`
 * Exemple : `slot=0;type=CARD;content=As de pique`
 *
 * TODO: authentification sommaire (jeton partagé), file d'attente, accusé de réception.
 */
class PredictionReceiver {
    private val _slots = MutableStateFlow(defaultSlots())
    val slots: StateFlow<List<Slot>> = _slots.asStateFlow()

    fun applyPrediction(raw: String): List<Slot> {
        val parsed = parse(raw) ?: return _slots.value
        _slots.value = _slots.value.map { slot ->
            if (slot.index == parsed.index) {
                slot.copy(type = parsed.type, content = parsed.content)
            } else {
                slot
            }
        }
        return _slots.value
    }

    fun allFilled(): Boolean = _slots.value.filter { it.content != null }.size.let { filled ->
        // Un show peut n'utiliser qu'une partie des 4 slots : on rend dès qu'au moins un est rempli.
        filled > 0
    }

    private fun parse(raw: String): Slot? {
        // TODO: parser robuste, trim, encodage SMS, caractères spéciaux.
        val parts = raw.split(';').associate { piece ->
            val idx = piece.indexOf('=')
            if (idx <= 0) "" to piece else piece.take(idx).trim().lowercase() to piece.substring(idx + 1).trim()
        }
        val index = parts["slot"]?.toIntOrNull() ?: return null
        if (index !in 0 until Slot.MAX_SLOTS) return null
        val type = runCatching { SlotType.valueOf(parts["type"]?.uppercase() ?: "TEXT") }.getOrDefault(SlotType.TEXT)
        val content = parts["content"]?.ifBlank { null } ?: return null
        return Slot(index = index, markerId = index, type = type, content = content)
    }

    private fun defaultSlots(): List<Slot> = List(Slot.MAX_SLOTS) { i ->
        Slot(index = i, markerId = i, type = SlotType.TEXT, content = null)
    }
}
