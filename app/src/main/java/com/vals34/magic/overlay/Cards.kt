package com.vals34.magic.overlay

/** Codes cartes partagés avec :link ("QH" = dame de cœur, "10S" = dix de pique). */
object Cards {
    val RANKS = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
    val SUITS = listOf("S", "H", "D", "C")
    val ALL: List<String> = SUITS.flatMap { s -> RANKS.map { r -> r + s } }

    private val rankNames = mapOf("A" to "As", "J" to "Valet", "Q" to "Dame", "K" to "Roi")
    private val suitNames = mapOf("S" to "pique", "H" to "cœur", "D" to "carreau", "C" to "trèfle")
    val SUIT_SYMBOL = mapOf("S" to "♠", "H" to "♥", "D" to "♦", "C" to "♣")

    fun normalize(code: String): String = code.trim().uppercase().let { if (it.startsWith("T")) "10" + it.drop(1) else it }

    fun isValid(code: String): Boolean = normalize(code) in ALL

    fun rank(code: String) = normalize(code).dropLast(1)
    fun suit(code: String) = normalize(code).takeLast(1)

    /** « Dame de cœur », « 10 de pique ». */
    fun frenchName(code: String): String {
        if (!isValid(code)) return code
        val rn = rankNames[rank(code)] ?: rank(code)
        return "$rn de ${suitNames.getValue(suit(code))}"
    }

    fun short(code: String): String = if (isValid(code)) rank(code) + SUIT_SYMBOL.getValue(suit(code)) else code

    fun isRed(code: String) = suit(code) == "H" || suit(code) == "D"
}
