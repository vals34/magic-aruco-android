package com.vals34.magic.ui

import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.show.ShowState
import com.vals34.magic.ui.emitter.Delivery
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.receiver.ShowViewModel
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/**
 * Finition lot 1 : « Rejouer » ne relance un rendu que si le dernier rendu a échoué.
 * (a) vidéo prête + coupure réseau -> même id, un seul rendu au total ;
 * (b) erreur de rendu -> Relancer échoue réseau -> Relancer encore -> nouvel id, second rendu.
 */
@RunWith(RobolectricTestRunner::class)
class ReplayNetworkFailureTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun waitFor(what: String, timeoutMs: Long = 8_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(20)
        }
        throw AssertionError("Délai dépassé : $what")
    }

    private fun readyDeps(): FakeDeps {
        val d = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = Role.RECEIVER)))
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.IO).launch { d.engine.runPending() } }
        return d
    }

    @Test
    fun readyVideoAndNetworkFailureReplaysSameIdWithSingleRender() {
        val d = readyDeps()
        val show = ShowViewModel(d)
        val emitter = EmitterViewModel(d)
        emitter.connectCode("482915")
        emitter.pickCard("AH")
        emitter.send()
        val first = d.emitter.sent.single()
        d.receiver.deliver(first)
        waitFor("premier rendu prêt") { d.engine.state.value is ShowState.Ready }
        assertEquals(1, d.fakeRenderer.requests.size)
        d.emitter.receiverStatus.tryEmit(com.vals34.magic.link.ReceiverStatus.Ready)
        assertFalse(emitter.ui.value.renderFailed)

        // Coupure réseau : le récepteur a déjà la vidéo prête, rien à re-rendre.
        d.emitter.sendResult = Result.failure(IOException("coupure"))
        emitter.replay()
        waitFor("échec réseau") { emitter.ui.value.delivery == Delivery.FAILED }
        assertFalse("l'échec réseau ne vaut pas erreur de rendu", emitter.ui.value.renderFailed)

        d.emitter.sendResult = Result.success(Unit)
        emitter.replay()
        waitFor("renvoi accepté") { emitter.ui.value.delivery == Delivery.RECEIVED }
        val second = d.emitter.sent.last()
        assertEquals("même identifiant", first.id, second.id)
        d.receiver.deliver(second)
        Thread.sleep(200)
        assertEquals("un seul rendu au total", 1, d.fakeRenderer.requests.size)
        assertTrue(d.engine.state.value is ShowState.Ready)
    }

    @Test
    fun renderErrorThenNetworkFailureThenRetryRendersAgain() {
        val d = readyDeps()
        d.fakeRenderer.failWith = IllegalStateException("décodeur")
        val show = ShowViewModel(d)
        val emitter = EmitterViewModel(d)
        emitter.connectCode("482915")
        emitter.pickCard("AH")
        emitter.setText("Paris")
        emitter.send()
        val first = d.emitter.sent.single()
        d.receiver.deliver(first)
        waitFor("premier rendu en échec") { d.engine.state.value is ShowState.Failed }
        val err = d.receiver.published.last() as com.vals34.magic.link.ReceiverStatus.Error
        d.emitter.receiverStatus.tryEmit(err)
        waitFor("erreur retenue côté émetteur") { emitter.ui.value.renderFailed }
        assertTrue(emitter.ui.value.renderFailed)
        assertEquals(1, d.fakeRenderer.requests.size)

        // « Relancer » échoue sur le réseau : l'information d'erreur reste retenue.
        d.emitter.sendResult = Result.failure(IOException("coupure"))
        emitter.replay()
        waitFor("échec réseau") { emitter.ui.value.delivery == Delivery.FAILED }
        assertTrue("erreur de rendu encore retenue", emitter.ui.value.renderFailed)
        assertNotNull("le statut d'erreur reste affiché", emitter.ui.value.receiver)
        assertEquals(1, d.emitter.sent.size)

        // « Relancer » encore : nouvel identifiant, second rendu effectué.
        d.fakeRenderer.failWith = null
        d.emitter.sendResult = Result.success(Unit)
        emitter.replay()
        waitFor("second envoi accepté") { emitter.ui.value.delivery == Delivery.RECEIVED }
        val second = d.emitter.sent.last()
        assertTrue("nouvel identifiant", second.id != first.id)
        assertEquals(first.slots, second.slots)
        assertFalse(emitter.ui.value.renderFailed)
        d.receiver.deliver(second)
        waitFor("second rendu prêt") { d.engine.state.value is ShowState.Ready }
        assertEquals("second rendu effectué", 2, d.fakeRenderer.requests.size)
    }

    @Test
    fun receiverRetryThenReplayKeepsSameIdAndDoesNotRenderAgain() {
        val d = readyDeps()
        d.fakeRenderer.failWith = IllegalStateException("décodeur")
        val show = ShowViewModel(d)
        val emitter = EmitterViewModel(d)
        emitter.connectCode("482915")
        emitter.pickCard("AH")
        emitter.send()
        val first = d.emitter.sent.single()
        d.receiver.deliver(first)
        waitFor("premier rendu en échec") { d.engine.state.value is ShowState.Failed }
        waitFor("statut Error publié") { d.receiver.published.any { it is com.vals34.magic.link.ReceiverStatus.Error } }
        val err = d.receiver.published.last { it is com.vals34.magic.link.ReceiverStatus.Error } as com.vals34.magic.link.ReceiverStatus.Error
        d.emitter.receiverStatus.tryEmit(err)
        waitFor("erreur retenue") { emitter.ui.value.renderFailed }
        assertEquals(1, d.fakeRenderer.requests.size)

        // Le magicien appuie sur « Réessayer » sur le téléphone de show : le récepteur relance son rendu.
        d.fakeRenderer.failWith = null
        show.retry()
        waitFor("rendu relancé côté récepteur") { d.engine.state.value is ShowState.Ready }
        d.emitter.receiverStatus.tryEmit(com.vals34.magic.link.ReceiverStatus.Rendering(1f))
        d.emitter.receiverStatus.tryEmit(com.vals34.magic.link.ReceiverStatus.Ready)
        waitFor("réussite du récepteur efface l'erreur") { !emitter.ui.value.renderFailed }
        assertEquals(2, d.fakeRenderer.requests.size)

        // « Rejouer » renvoie le même identifiant : rien à re-rendre.
        emitter.replay()
        waitFor("renvoi accepté") { emitter.ui.value.delivery == Delivery.RECEIVED }
        val second = d.emitter.sent.last()
        assertEquals("même identifiant", first.id, second.id)
        d.receiver.deliver(second)
        Thread.sleep(200)
        assertEquals("aucun rendu de plus", 2, d.fakeRenderer.requests.size)
        assertTrue(d.engine.state.value is ShowState.Ready)
    }
}
