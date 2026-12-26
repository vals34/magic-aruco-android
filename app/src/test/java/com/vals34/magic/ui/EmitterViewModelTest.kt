package com.vals34.magic.ui

import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.ui.emitter.Delivery
import com.vals34.magic.ui.emitter.EmitterViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EmitterViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun vm(deps: FakeDeps = FakeDeps(tmp.newFolder())): Pair<FakeDeps, EmitterViewModel> {
        var n = 0
        return deps to EmitterViewModel(deps, newId = { "id${++n}" })
    }

    @Test
    fun codeMustHaveSixDigits() {
        val (d, v) = vm()
        v.connectCode("12 34")
        assertEquals("Le code fait 6 chiffres", v.ui.value.connectError)
        assertNull(d.emitter.lastCode)
        v.connectCode("482 915")
        assertEquals("482915", d.emitter.lastCode)
        assertTrue(v.ui.value.connected)
        assertNull(v.ui.value.connectError)
    }

    @Test
    fun qrConnects() {
        val (d, v) = vm()
        v.connectQr("bonjour")
        assertNotNull(v.ui.value.connectError)
        v.connectQr("magic://192.168.1.20:8742?c=482915&k=abc")
        assertEquals("482915", d.emitter.lastPairing!!.code)
        assertTrue(v.ui.value.connected)
    }

    @Test
    fun connectionFailureIsShown() {
        val d = FakeDeps(tmp.newFolder())
        d.emitter.connectResult = Result.failure(IllegalStateException("Récepteur introuvable"))
        val (_, v) = vm(d)
        v.connectCode("111111")
        assertEquals("Récepteur introuvable", v.ui.value.connectError)
        assertFalse(v.ui.value.connected)
    }

    @Test
    fun sendBuildsPredictionFromSlotsThenReplayAndReset() {
        val (d, v) = vm()
        v.connectCode("482915")
        assertFalse(v.ui.value.canSend)
        v.pickCard("QH")
        v.selectSlot(2)
        v.setText("Paris")
        v.send()
        val p = d.emitter.sent.single()
        assertEquals("id1", p.id)
        assertEquals(listOf(SlotContent(0, ContentType.CARD, "QH"), SlotContent(2, ContentType.TEXT, "Paris")), p.slots)
        assertEquals(Delivery.RECEIVED, v.ui.value.delivery)
        v.replay()
        assertEquals(listOf("id1", "id1"), d.emitter.sent.map { it.id })
        v.reset()
        assertTrue(v.ui.value.contents.isEmpty())
        assertNull(v.ui.value.lastSent)
        assertTrue("la connexion reste ouverte", v.ui.value.connected)
    }

    @Test
    fun emptyTextClearsSlotAndNumbersAreFiltered() {
        val (_, v) = vm()
        v.setNumber("4a2")
        assertEquals("42", v.ui.value.contents[0]!!.value)
        v.setText("")
        assertTrue(v.ui.value.contents.isEmpty())
    }

    @Test
    fun sendFailureAndReceiverStatus() {
        val (d, v) = vm()
        v.connectCode("482915")
        v.pickCard("AS")
        d.emitter.sendResult = Result.failure(IllegalStateException("pas d'accusé"))
        v.send()
        assertEquals(Delivery.FAILED, v.ui.value.delivery)
        assertEquals("pas d'accusé", v.ui.value.deliveryError)
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Rendering(0.4f))
        assertEquals(ReceiverStatus.Rendering(0.4f), v.ui.value.receiver)
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Ready)
        assertEquals(ReceiverStatus.Ready, v.ui.value.receiver)
    }

    @Test
    fun replayAfterReceiverErrorUsesNewIdWithSameContent() {
        val (d, v) = vm()
        v.connectCode("482915")
        v.pickCard("QH")
        v.setText("Paris")
        v.send()
        val first = d.emitter.sent.single()
        d.emitter.receiverStatus.tryEmit(ReceiverStatus.Error("rendu impossible"))
        assertEquals(ReceiverStatus.Error("rendu impossible"), v.ui.value.receiver)
        v.replay()
        assertEquals(2, d.emitter.sent.size)
        val second = d.emitter.sent.last()
        assertTrue("nouvel identifiant", second.id != first.id)
        assertEquals(first.slots, second.slots)
    }

    @Test
    fun errorStatusDuringSendKeepsRenderFailedAndReplayUsesNewId() {
        val (d, v) = vm()
        v.connectCode("482915")
        v.pickCard("QH")
        v.setText("Paris")
        // Le statut Error arrive pendant le send() (avant l'accusé de fin d'envoi).
        d.emitter.duringSend = { d.emitter.receiverStatus.tryEmit(ReceiverStatus.Error("rendu raté")) }
        v.send()
        assertEquals(Delivery.RECEIVED, v.ui.value.delivery)
        assertTrue("l'erreur reçue pendant l'envoi ne doit pas être effacée", v.ui.value.renderFailed)
        d.emitter.duringSend = null
        v.replay()
        assertEquals(2, d.emitter.sent.size)
        assertTrue("nouvel identifiant", d.emitter.sent[0].id != d.emitter.sent[1].id)
    }
}
