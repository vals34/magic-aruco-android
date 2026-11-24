package com.vals34.magic.overlay

/**
 * Emplacement dynamique dans la vidéo de base, ancré sur un marqueur ArUco.
 *
 * Au plus [MAX_SLOTS] slots sont actifs simultanément (contrainte de perf
 * et de lisibilité de l'effet).
 */
data class Slot(
    /** Indice logique 0..3. */
    val index: Int,
    /** Identifiant du marqueur ArUco (DICT_6X6_250 par défaut). */
    val markerId: Int,
    val type: SlotType,
    /** Texte ou nom de carte à insérer ; null tant que la prédiction n'est pas arrivée. */
    val content: String? = null,
) {
    init {
        require(index in 0 until MAX_SLOTS) { "index de slot hors plage 0..${MAX_SLOTS - 1}" }
    }

    val isFilled: Boolean get() = !content.isNullOrBlank()

    companion object {
        const val MAX_SLOTS: Int = 4
    }
}

enum class SlotType {
    TEXT,
    CARD,
}
