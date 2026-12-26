package com.vals34.magic.ui.emitter

import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.ReceiverStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lot 2 — point 4 : estimation affichée par l'émetteur (horloge simulée). */
@RunWith(RobolectricTestRunner::class)
class EmitterEtaTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun etaStartsFromZeroUsesLastRenderDurationClearsAndNeverJumpsUp() {
        val d = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = com.vals34.magic.data.Role.EMITTER)))
        var clock = 1_000L
        var n = 0
        val v = EmitterViewModel(d, { "id${++n}" }, { clock })
        v.connectCode("482915")
        v.pickCard("AH")
        v.send()

        // Début : avant 10 %, sans durée connue -> « Préparation… ».
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.05f))
        assertEquals("Préparation…", v.ui.value.eta)

        clock = 5_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.2f)) // 4 s écoulées, 20 % -> reste 16 s
        assertEquals("16 s", v.ui.value.eta)

        clock = 6_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.4f)) // 5 s, 40 % -> 7,5 s -> 8 s
        assertEquals("8 s", v.ui.value.eta)

        clock = 7_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.5f)) // 6 s -> 6 s
        assertEquals("6 s", v.ui.value.eta)

        clock = 7_500L
        // Calcul 7,9 s -> 8 s, mais la valeur précédente était 6 s : jamais de remontée.
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.45f))
        assertEquals("6 s", v.ui.value.eta)

        clock = 9_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.96f))
        assertEquals("Presque prêt", v.ui.value.eta)

        // Ready efface l'estimation et retient la durée du rendu (9 s).
        clock = 10_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Ready)
        assertNull(v.ui.value.eta)

        // Nouveau rendu : l'estimation repart de zéro et utilise la durée du dernier rendu avant 10 %.
        v.send()
        clock = 20_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.02f))
        assertEquals("9 s", v.ui.value.eta)
        clock = 21_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.05f))
        assertEquals("8 s", v.ui.value.eta)

        // Error efface l'estimation.
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Error("échec"))
        assertNull(v.ui.value.eta)

        // Coupure de liaison : efface aussi l'estimation.
        clock = 30_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.3f))
        assertTrue(v.ui.value.eta != null)
        d.emitter.state.value = LinkState.Stopped
        assertNull(v.ui.value.eta)
    }

    @Test
    fun lastRenderDurationIsPersistedAndReusedWithoutReplayOverwrite() {
        val store = InMemorySettingsStore(AppSettings(role = com.vals34.magic.data.Role.EMITTER))
        val d = FakeDeps(tmp.newFolder(), store)
        var clock = 1_000L
        var n = 0
        val v = EmitterViewModel(d, { "id${++n}" }, { clock }, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        v.connectCode("482915")
        v.pickCard("AH")
        v.send()
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.5f)) // début à 1 s
        clock = 4_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Ready)
        org.junit.Assert.assertEquals(3_000L, store.settings.value.lastRenderMs)

        // Renvoi du même identifiant (aucun rendu refait) : la durée n'est pas écrasée.
        v.replay()
        clock = 100_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Ready)
        org.junit.Assert.assertEquals(3_000L, store.settings.value.lastRenderMs)

        // Nouveau ViewModel sur le même stockage : la durée est retrouvée et sert avant 10 %.
        val v2 = EmitterViewModel(d, { "x" }, { clock }, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        v2.connectCode("482915")
        v2.pickCard("AH")
        v2.send()
        clock = 100_000L
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.05f))
        org.junit.Assert.assertEquals("3 s", v2.ui.value.eta)
    }
}
