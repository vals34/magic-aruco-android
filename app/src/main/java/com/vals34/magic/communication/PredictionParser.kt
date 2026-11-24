package com.vals34.magic.communication

import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotType

/**
 * Parseur strict du protocole de prédiction.
 *
 * Format : `slot=<0-3>;type=TEXT|CARD;content=...`
 * Exemple : `slot=0;type=CARD;content=As de pique`
 *
 * Les clés sont insensibles à la casse. Le contenu conserve sa casse et peut
 * contenir des `;` s'il est en dernière position. Tout le reste est rejeté
 * (pas de typo silencieuse sur le type, pas de débordement de longueur).
 */
object PredictionParser {

    fun parse(raw: String): Outcome {
        val trimmed = raw.trim().trim('\uFEFF')
        if (trimmed.isEmpty()) return Outcome.Err("message vide")
        if (trimmed.length > MAX_RAW_LENGTH) return Outcome.Err("message trop long")

        val fields = linkedMapOf<String, String>()
        val pieces = splitFields(trimmed)
        if (pieces.isEmpty()) return Outcome.Err("aucun champ")

        for (piece in pieces) {
            val eq = piece.indexOf('=')
            if (eq <= 0) return Outcome.Err("champ mal formé")
            val key = piece.take(eq).trim().lowercase()
            val value = piece.substring(eq + 1).trim()
            if (key.isEmpty()) return Outcome.Err("clé vide")
            if (key in fields) return Outcome.Err("clé en double : $key")
            fields[key] = value
        }

        val index = fields["slot"]?.toIntOrNull()
            ?: return Outcome.Err("slot manquant ou non numérique")
        val typeRaw = fields["type"]?.uppercase() ?: "TEXT"
        val type = runCatching { SlotType.valueOf(typeRaw) }.getOrNull()
            ?: return Outcome.Err("type inconnu")
        val content = fields["content"] ?: return Outcome.Err("content manquant")

        val unknown = fields.keys - KNOWN_KEYS
        if (unknown.isNotEmpty()) return Outcome.Err("clés inconnues")

        val markerId = fields["marker"]?.toIntOrNull() ?: index
        val error = Slot.validate(index, markerId, content)
        if (error != null) return Outcome.Err(error)
        return Outcome.Ok(Slot(index, markerId, type, content))
    }

    /**
     * Découpe sur `;` sauf à l'intérieur de `content=` (dernier champ pour
     * autoriser un point-virgule dans le texte).
     */
    private fun splitFields(raw: String): List<String> {
        val contentIdx = raw.indexOf(CONTENT_PREFIX, ignoreCase = true)
        return if (contentIdx >= 0) {
            val head = raw.take(contentIdx).trimEnd(';', ' ', '\t')
            val tail = raw.substring(contentIdx)
            (if (head.isBlank()) emptyList() else head.split(';').map { it.trim() }.filter { it.isNotEmpty() }) + tail
        } else {
            raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    sealed class Outcome {
        data class Ok(val slot: Slot) : Outcome()
        data class Err(val reason: String) : Outcome()
    }

    private val KNOWN_KEYS = setOf("slot", "type", "content", "marker")
    private const val CONTENT_PREFIX = "content="
    const val MAX_RAW_LENGTH: Int = 512
}
