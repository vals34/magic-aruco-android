package com.vals34.magic.data

import com.vals34.magic.link.ContentType
import com.vals34.magic.markerLabel
import com.vals34.magic.vision.MarkerQuality
import com.vals34.magic.vision.MarkerSheet
import com.vals34.magic.vision.SlotPlacement
import kotlinx.serialization.Serializable

enum class Role { RECEIVER, EMITTER }

/** Réglage persistant d'un slot (slots.json). Remplace les slots « en mémoire seulement » de la 0.5.1. */
@Serializable
data class SlotConfig(
    val slot: Int,
    val enabled: Boolean = true,
    val markerId: Int = slot,
    val type: ContentType = ContentType.TEXT,
    /** Contenu par défaut si l'émetteur n'envoie rien pour ce slot. */
    val defaultValue: String = "",
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
) {
    fun placement(): SlotPlacement = SlotPlacement(markerId = markerId, scale = scale, dx = dx, dy = dy)

    companion object {
        const val MAX_SLOTS = 4
        fun defaults(): List<SlotConfig> =
            MarkerSheet.DEFAULT_IDS.take(MAX_SLOTS).mapIndexed { i, id -> SlotConfig(slot = i, markerId = id, enabled = i == 0) }
    }
}

enum class Grade { GREEN, ORANGE, RED }

/** Résumé lisible d'un marqueur après analyse (persisté dans report.json). */
@Serializable
data class SlotQuality(
    val markerId: Int,
    val detectedRatio: Float,
    val longestGapMs: Long,
    val meanSidePx: Float,
) {
    val grade: Grade get() = QualityRules.grade(this)
    val advice: String? get() = QualityRules.advice(this)

    companion object {
        fun of(q: MarkerQuality) = SlotQuality(q.id, q.detectedRatio, q.longestGapMs, q.meanSidePx)
        fun missing(id: Int) = SlotQuality(id, 0f, Long.MAX_VALUE, 0f)
    }
}

@Serializable
data class QualitySummary(val markers: List<SlotQuality>, val warnings: List<String>) {
    fun forMarker(id: Int): SlotQuality = markers.firstOrNull { it.markerId == id } ?: SlotQuality.missing(id)
}

/**
 * Seuils du rapport. Repris du plan v0.6 : trous comblés jusqu'à 400 ms (AnalyzerConfig.maxGapMs)
 * et marqueur trop petit sous ~40 px de côté.
 */
object QualityRules {
    const val MIN_SIDE_PX = 40f
    const val MAX_GAP_MS = 400L

    fun grade(q: SlotQuality): Grade = when {
        q.detectedRatio >= 0.9f && q.longestGapMs <= MAX_GAP_MS && q.meanSidePx >= MIN_SIDE_PX -> Grade.GREEN
        q.detectedRatio >= 0.6f && q.meanSidePx >= MIN_SIDE_PX * 0.6f -> Grade.ORANGE
        else -> Grade.RED
    }

    fun advice(q: SlotQuality): String? = when {
        q.detectedRatio == 0f -> "${markerLabel(q.markerId)} jamais vu : vérifiez qu'il est imprimé, entier et bien visible dans le cadre."
        q.meanSidePx < MIN_SIDE_PX -> "${markerLabel(q.markerId)} trop petit (${q.meanSidePx.toInt()} px) : rapprochez-vous ou imprimez-le plus grand."
        q.detectedRatio < 0.6f -> "${markerLabel(q.markerId)} vu sur ${(q.detectedRatio * 100).toInt()} % des images : plus de lumière, moins de mouvement, pas de main devant."
        q.longestGapMs > MAX_GAP_MS -> "${markerLabel(q.markerId)} perdu ${q.longestGapMs} ms d'affilée : évitez de le masquer ou de bouger vite."
        q.detectedRatio < 0.9f -> "${markerLabel(q.markerId)} vu sur ${(q.detectedRatio * 100).toInt()} % des images : ça peut passer, un nouveau tournage serait plus sûr."
        else -> null
    }
}
