package com.vals34.magic.ui.emitter

import org.junit.Assert.assertEquals
import org.junit.Test

/** Lot 2 — point 4 : estimation du temps restant, fonction pure. */
class RenderEtaTest {
    private fun text(elapsedMs: Long, fraction: Float, lastRenderMs: Long? = null, previous: Int? = null) =
        RenderEta.estimate(elapsedMs, fraction, lastRenderMs, previous)

    @Test
    fun beforeTenPercentWithoutLastDurationShowsPreparing() {
        assertEquals("Préparation…", text(1_000, 0.05f).text)
        assertEquals("Préparation…", text(0, 0.5f).text) // pas de temps écoulé : pas d'estimation
    }

    @Test
    fun beforeTenPercentUsesLastRenderDuration() {
        // Avant 10 %, la durée du dernier rendu sert de base (moins le temps déjà écoulé).
        assertEquals("18 s", text(2_000, 0.04f, lastRenderMs = 20_000).text)
        assertEquals("20 s", text(0, 0.02f, lastRenderMs = 20_000).text)
    }

    @Test
    fun roundsUpToUpperSecond() {
        // 50 % en 4,3 s => reste 4,3 s => arrondi à la seconde supérieure : 5 s.
        assertEquals("5 s", text(4_300, 0.5f).text)
        assertEquals("Presque prêt", text(500, 0.5f).text)
    }

    @Test
    fun smallRiseIsIgnoredLargeRiseIsShown() {
        // Remontée d'au plus 2 s : on garde la valeur affichée (6 s).
        assertEquals("6 s", text(6_500, 0.45f, previous = 6).text) // ~8 s, écart 2 s
        assertEquals("9 s", text(7_000, 0.45f, previous = 6).text) // ~9 s, écart 3 s -> affiché
        // Remontée de plus de 2 s : la nouvelle valeur est affichée.
        val big = text(9_000, 0.45f, previous = 6) // ~11 s
        assertEquals("11 s", big.text)
        assertEquals(11, big.seconds)
        // Une valeur plus basse reste permise.
        assertEquals("3 s", text(9_000, 0.75f, previous = 6).text)
    }

    @Test
    fun almostReadyCanComeBackToACount() {
        // Dernier rendu de 5 s (trop court) : « Presque prêt » arrive avant 95 %.
        val almost = text(elapsedMs = 4_200, fraction = 0.05f, lastRenderMs = 5_000)
        assertEquals("Presque prêt", almost.text)
        // Le rendu réel dure 30 s : au-delà de 10 %, le compte revient et affiche 54 s.
        val back = text(elapsedMs = 6_000, fraction = 0.10f, lastRenderMs = 5_000, previous = almost.seconds)
        assertEquals("54 s", back.text)
        assertEquals(54, back.seconds)
    }

    @Test
    fun almostReadyAtTheEnd() {
        assertEquals("Presque prêt", text(10_000, 0.96f).text)
        assertEquals("Presque prêt", text(9_800, 0.99f).text)
        assertEquals("Presque prêt", text(1_000, 0.5f, lastRenderMs = 1_500).text)
    }
}
