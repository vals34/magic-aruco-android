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
    /** Taille de l'overlay relative au marqueur (1 = recouvre exactement le carré ArUco). */
    val scale: Float = 1f,
    /** Décalage du centre, en largeurs / hauteurs de marqueur, dans le plan du marqueur. */
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    init {
        val error = validate(index, markerId, content) ?: validatePlacement(scale, offsetX, offsetY)
        require(error == null) { error ?: "slot invalide" }
    }

    val isFilled: Boolean get() = !content.isNullOrBlank()

    companion object {
        const val MAX_SLOTS: Int = 4
        const val MAX_CONTENT_LENGTH: Int = 160

        /**
         * @return un message d'erreur, ou null si les champs sont acceptables.
         */
        fun validate(index: Int, markerId: Int, content: String?): String? {
            if (index !in 0 until MAX_SLOTS) {
                return "index de slot hors plage 0..${MAX_SLOTS - 1}"
            }
            if (markerId < 0) {
                return "markerId négatif"
            }
            if (content != null) {
                if (content.isBlank()) {
                    return "contenu vide"
                }
                if (content.length > MAX_CONTENT_LENGTH) {
                    return "contenu trop long (max $MAX_CONTENT_LENGTH)"
                }
                if (content.any { it.isISOControl() && it != '\n' && it != '\t' }) {
                    return "contenu : caractère de contrôle interdit"
                }
            }
            return null
        }

        const val MIN_SCALE: Float = 0.25f
        const val MAX_SCALE: Float = 4f
        const val MAX_OFFSET: Float = 3f

        /** Placement dans le plan du marqueur ; null si acceptable. */
        fun validatePlacement(scale: Float, offsetX: Float, offsetY: Float): String? {
            if (!scale.isFinite() || scale < MIN_SCALE || scale > MAX_SCALE) {
                return "scale hors plage $MIN_SCALE..$MAX_SCALE"
            }
            if (!offsetX.isFinite() || !offsetY.isFinite() || kotlin.math.abs(offsetX) > MAX_OFFSET || kotlin.math.abs(offsetY) > MAX_OFFSET) {
                return "décalage hors plage ±$MAX_OFFSET"
            }
            return null
        }

        fun of(index: Int, markerId: Int, type: SlotType, content: String?): Slot? {
            if (validate(index, markerId, content) != null) return null
            return Slot(index, markerId, type, content)
        }

        /**
         * Slots remplis prêts pour un rendu : au moins un, au plus [MAX_SLOTS],
         * sans index en double.
         */
        fun readyForRender(slots: List<Slot>): List<Slot>? {
            val filled = slots.filter { it.isFilled }
            if (filled.isEmpty() || filled.size > MAX_SLOTS) return null
            if (filled.map { it.index }.toSet().size != filled.size) return null
            if (filled.map { it.markerId }.toSet().size != filled.size) return null
            return filled
        }
    }
}

enum class SlotType {
    TEXT,
    CARD,
}
