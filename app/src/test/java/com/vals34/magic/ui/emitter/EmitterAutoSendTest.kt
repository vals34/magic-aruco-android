package com.vals34.magic.ui.emitter

import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.Role
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lot 2 — point 5 : envoi automatique de la carte en 2 appuis, horloge simulée. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EmitterAutoSendTest {
    private val dispatcher = StandardTestDispatcher()
    @get:Rule val main = MainDispatcherRule(dispatcher)
    @get:Rule val tmp = TemporaryFolder()

    private fun setup(auto: Boolean = true, connect: Boolean = true): Pair<FakeDeps, EmitterViewModel> {
        val d = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = Role.EMITTER, autoSendCard = auto)))
        var n = 0
        val v = EmitterViewModel(d, { "id${++n}" }, { 0L })
        if (connect) v.connectCode("482915")
        return d to v
    }

    @Test
    fun disabledByDefault() {
        assertEquals(false, AppSettings().autoSendCard)
        runTest(dispatcher) {
            val (d, v) = setup(auto = false)
            runCurrent()
            v.pickCard("QH")
            assertNull(v.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d.emitter.sent.isEmpty())
        }
    }

    @Test
    fun autoSendWaitsTwoSecondsThenSendsOnce() {
        runTest(dispatcher) {
            val (d, v) = setup()
            runCurrent()
            v.pickCard("QH")
            assertEquals(2_000L, v.ui.value.autoSendRemainingMs)
            assertTrue(d.emitter.sent.isEmpty())

            advanceTimeBy(1_999)
            runCurrent()
            assertTrue("pas d'envoi avant 2 s", d.emitter.sent.isEmpty())

            advanceTimeBy(1)
            runCurrent()
            assertEquals(1, d.emitter.sent.size)
            assertEquals(ContentType.CARD, d.emitter.sent.single().slots.single().type)
            assertEquals("QH", d.emitter.sent.single().slots.single().value)
            assertNull(v.ui.value.autoSendRemainingMs)

            // Un seul envoi possible par décompte.
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(1, d.emitter.sent.size)
        }
    }

    @Test
    fun noCountdownWhenMultipleSlotsFilledOrTextOrNumber() {
        runTest(dispatcher) {
            val (d, v) = setup()
            runCurrent()
            // Plusieurs emplacements remplis : jamais d'envoi automatique.
            v.pickCard("QH")
            v.selectSlot(1)
            v.pickCard("AS")
            assertNull(v.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d.emitter.sent.isEmpty())

            // Texte ou nombre : jamais d'envoi automatique.
            val (d2, v2) = setup()
            runCurrent()
            v2.setText("Paris")
            assertNull(v2.ui.value.autoSendRemainingMs)
            v2.clearSlot()
            v2.setNumber("42")
            assertNull(v2.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d2.emitter.sent.isEmpty())
        }
    }

    @Test
    fun noCountdownWhenDisconnectedAndCancelStopsSending() {
        runTest(dispatcher) {
            val (d, v) = setup(connect = false)
            runCurrent()
            v.pickCard("QH")
            assertNull(v.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d.emitter.sent.isEmpty())

            val (d2, v2) = setup()
            runCurrent()
            v2.pickCard("QH")
            assertEquals(2_000L, v2.ui.value.autoSendRemainingMs)
            v2.cancelAutoSend()
            assertNull(v2.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d2.emitter.sent.isEmpty())
        }
    }

    @Test
    fun changingCardRestartsCountdown() {
        runTest(dispatcher) {
            val (d, v) = setup()
            runCurrent()
            v.pickCard("QH")
            advanceTimeBy(1_500)
            runCurrent()
            v.pickCard("KH") // nouveau choix : le décompte repart de 2 s
            assertEquals(2_000L, v.ui.value.autoSendRemainingMs)
            advanceTimeBy(1_999)
            runCurrent()
            assertTrue(d.emitter.sent.isEmpty())
            advanceTimeBy(1)
            runCurrent()
            assertEquals(1, d.emitter.sent.size)
            assertEquals("KH", d.emitter.sent.single().slots.single().value)
        }
    }

    @Test
    fun onStopAndDisconnectionCancelCountdown() {
        runTest(dispatcher) {
            val (d, v) = setup()
            runCurrent()
            v.pickCard("QH")
            v.onStop()
            assertNull(v.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d.emitter.sent.isEmpty())

            val (d2, v2) = setup()
            runCurrent()
            v2.pickCard("QH")
            d2.emitter.state.value = LinkState.Stopped
            runCurrent()
            assertNull(v2.ui.value.autoSendRemainingMs)
            advanceTimeBy(3_000)
            runCurrent()
            assertTrue(d2.emitter.sent.isEmpty())
        }
    }
}
