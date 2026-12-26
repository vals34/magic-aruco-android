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
    fun neverJumpsUpwards() {
        // Calcul 8 s mais la valeur précédemment affichée était 6 s : on garde 6 s.
        val res = text(6_500, 0.45f, previous = 6)
        assertEquals("6 s", res.text)
        assertEquals(6, res.seconds)
        // Une valeur plus basse reste permise.
        assertEquals("3 s", text(9_000, 0.75f, previous = 6).text)
    }

    @Test
    fun almostReadyAtTheEnd() {
        assertEquals("Presque prêt", text(10_000, 0.96f).text)
        assertEquals("Presque prêt", text(9_800, 0.99f).text)
        assertEquals("Presque prêt", text(1_000, 0.5f, lastRenderMs = 1_500).text)
    }
}
