package com.vals34.magic.communication

import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotType

/**
 * Parseur strict du protocole de prédiction.
 *
 * Format : `slot=<0-3>;type=TEXT|CARD[;marker=<id>][;scale=<0.25-4>][;dx=<±3>][;dy=<±3>];content=...`
 * Exemple : `slot=0;type=CARD;scale=1.4;dy=-0.2;content=As de pique`
 * `scale`, `dx`, `dy` placent l'overlay dans le plan du marqueur (unités = côté du marqueur).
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
        val scale = floatField(fields, "scale", 1f) ?: return Outcome.Err("scale non numérique")
        val dx = floatField(fields, "dx", 0f) ?: return Outcome.Err("dx non numérique")
        val dy = floatField(fields, "dy", 0f) ?: return Outcome.Err("dy non numérique")
        val error = Slot.validate(index, markerId, content) ?: Slot.validatePlacement(scale, dx, dy)
        if (error != null) return Outcome.Err(error)
        return Outcome.Ok(Slot(index, markerId, type, content, scale, dx, dy))
    }

    /** Valeur décimale (point) ; défaut si absente ; null si présente mais invalide. */
    private fun floatField(fields: Map<String, String>, key: String, default: Float): Float? {
        val raw = fields[key] ?: return default
        return raw.toFloatOrNull()?.takeIf { it.isFinite() }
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

    private val KNOWN_KEYS = setOf("slot", "type", "content", "marker", "scale", "dx", "dy")
    private const val CONTENT_PREFIX = "content="
    const val MAX_RAW_LENGTH: Int = 512
}
