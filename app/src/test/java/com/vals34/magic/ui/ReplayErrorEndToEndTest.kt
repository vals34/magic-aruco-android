package com.vals34.magic.ui

import com.vals34.magic.MagicDeps
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.LinkCrypto
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.ReceiverConfig
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.link.TcpReceiverEndpoint
import com.vals34.magic.show.ShowState
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.receiver.ShowViewModel
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * PR v0.8 fiabilité — relecture : « Relancer » après une erreur doit provoquer un second rendu
 * avec les VRAIS points TCP en boucle locale. Avant le correctif, replay() renvoyait le même id,
 * le récepteur le déduisait (seenIds) mais répondait ACK ok : rien ne redémarrait.
 */
@RunWith(RobolectricTestRunner::class)
class ReplayErrorEndToEndTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun waitFor(timeoutMs: Long = 10_000, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(20)
        }
        throw AssertionError("Délai dépassé : $what")
    }

    @Test
    fun replayAfterErrorStartsASecondRenderOverRealTcp() = runBlocking {
        val code = "482915"
        val secret = LinkCrypto.secretFromCode(code)
        val receiver = TcpReceiverEndpoint(
            ReceiverConfig(port = 0, advertisedHost = "127.0.0.1", code = code, secret = secret),
        )
        val emitter = TcpEmitterEndpoint(EmitterConfig(pingIntervalMs = 500))
        val base = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = Role.RECEIVER)))
        base.store.importBase("v".byteInputStream())
        base.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        base.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        base.fakeRenderer.failWith = IllegalStateException("décodeur indisponible")
        base.engine.launcher = { CoroutineScope(Dispatchers.IO).launch { base.engine.runPending() } }

        var pairing: PairingInfo? = null
        val d = object : MagicDeps by base {
            override fun receiverEndpoint() = receiver
            override fun emitterEndpoint() = emitter
            override fun parsePairing(payload: String): PairingInfo? = pairing
        }
        try {
            val showVm = ShowViewModel(d)
            val emitterVm = EmitterViewModel(d)
            waitFor(what = "écoute démarrée") { showVm.ui.value.pairing != null && receiver.boundPort > 0 }
            pairing = PairingInfo("127.0.0.1", receiver.boundPort, code, secret)

            emitterVm.connectQr("local")
            waitFor(what = "émetteur connecté") { emitterVm.ui.value.connected && showVm.ui.value.link is LinkState.Connected }

            emitterVm.pickCard("QH")
            emitterVm.send()
            waitFor(what = "premier rendu en échec") {
                base.engine.state.value is ShowState.Failed && emitterVm.ui.value.receiver is ReceiverStatus.Error
            }
            assertEquals("un premier rendu seulement", 1, base.fakeRenderer.requests.size)

            // La vidéo est de nouveau rendable : « Relancer » doit envoyer un NOUVEL identifiant.
            base.fakeRenderer.failWith = null
            emitterVm.replay()
            waitFor(what = "second rendu prêt") { base.engine.state.value is ShowState.Ready }
            assertEquals("un second rendu a eu lieu", 2, base.fakeRenderer.requests.size)
            val outs = base.fakeRenderer.requests.map { it.output.name }
            assertEquals("identifiants différents", 2, outs.toSet().size)
            assertTrue(emitterVm.ui.value.lastSent != null)
        } finally {
            receiver.stop()
            emitter.close()
        }
    }
}
