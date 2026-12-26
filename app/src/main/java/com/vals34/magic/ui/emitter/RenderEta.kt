package com.vals34.magic.ui.emitter

import kotlin.math.ceil

/** Résultat d'estimation : texte affichable et secondes retenues (pour la monotonie). */
data class EtaResult(val text: String, val seconds: Int?)

/**
 * Estimation du temps restant de rendu sur l'émetteur, à partir des seules progressions reçues
 * (aucun changement de protocole). Avant 10 %, utilise la durée du dernier rendu si connue,
 * sinon « Préparation… ». Arrondi à la seconde supérieure, jamais de remontée (la valeur
 * précédente sert de plafond), « Presque prêt » à la fin.
 */
object RenderEta {
    const val PREPARING = "Préparation…"
    const val ALMOST = "Presque prêt"
    private const val MIN_FRACTION = 0.10f
    private const val ALMOST_FRACTION = 0.95f

    fun estimate(elapsedMs: Long, fraction: Float, lastRenderMs: Long?, previousSeconds: Int?): EtaResult {
        val f = fraction.coerceIn(0f, 1f)
        if (f >= ALMOST_FRACTION) return EtaResult(ALMOST, null)
        val rawMs = (when {
            f >= MIN_FRACTION && elapsedMs > 0 -> ((elapsedMs.toDouble() / f) * (1.0 - f)).toLong()
            lastRenderMs != null -> (lastRenderMs - elapsedMs).coerceAtLeast(0L)
            else -> null
        }) ?: return EtaResult(PREPARING, null)
        if (rawMs <= 1_000L) return EtaResult(ALMOST, null)
        var seconds = ceil(rawMs / 1000.0).toInt().coerceAtLeast(1)
        // Remontée d'au plus 2 s : on garde la valeur affichée ; au-delà : on affiche la nouvelle.
        if (previousSeconds != null && seconds > previousSeconds && seconds - previousSeconds <= 2) {
            seconds = previousSeconds
        }
        return EtaResult("$seconds s", seconds)
    }
}
