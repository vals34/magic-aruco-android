package com.vals34.magic.render

/**
 * Codes de cartes (format du lien SMS « QH », « 10S », « AS »…) → fichier
 * assets/cards/<code>.webp (cartes CC0 d'AustinGabriel/Public-Domain-and-CC0-Playing-Cards,
 * redimensionnées en 400x560).
 */
object CardCodes {
    private val RANKS = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "T", "J", "Q", "K")
    private val SUITS = listOf("S", "H", "D", "C")
    val ALL: List<String> = SUITS.flatMap { s -> RANKS.map { it + s } }

    /** Normalise (« 10h », « qh », « Q♥ », « 1H » pour l'as) ; null si inconnu. */
    fun normalize(code: String): String? {
        var c = code.trim().uppercase()
            .replace("♠", "S").replace("♥", "H").replace("♦", "D").replace("♣", "C")
            .replace("♤", "S").replace("♡", "H").replace("♢", "D").replace("♧", "C")
        if (c.length < 2) return null
        val suit = c.last().toString()
        var rank = c.dropLast(1)
        rank = when (rank) {
            "10" -> "T"
            "1", "AS" -> "A"
            "V" -> "J" // valet
            "D" -> "Q" // dame
            "R" -> "K" // roi
            else -> rank
        }
        c = rank + suit
        return c.takeIf { rank in RANKS && suit in SUITS }
    }

    fun assetPath(code: String): String? = normalize(code)?.let { "cards/$it.webp" }
}
