package com.vals34.magic.ui

import com.vals34.magic.MagicDeps
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.PredictionRules
import com.vals34.magic.link.ReceiverConfig
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.link.TcpReceiverEndpoint
import com.vals34.magic.ui.emitter.Delivery
import com.vals34.magic.ui.emitter.EmitterViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Émetteur (EmitterViewModel réel, identifiant par défaut) → vrai :link en boucle locale → récepteur réel.
 * Reproduit « Échec de l'envoi : identifiant invalide » vu par Val sur deux vrais téléphones (v0.6.0).
 */
@RunWith(RobolectricTestRunner::class)
class EmitterRealLinkTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    private val closers = mutableListOf<() -> Unit>()

    @After fun tearDown() = closers.reversed().forEach { runCatching { it() } }

    private suspend fun waitFor(timeoutMs: Long = 8_000, block: () -> Boolean) =
        withTimeout(timeoutMs) { while (!block()) delay(20) }

    @Test
    fun defaultEmitterSendsCardToRealReceiver() = runBlocking<Unit> {
        val r = TcpReceiverEndpoint(ReceiverConfig(port = 0, bindHost = "127.0.0.1", advertisedHost = "127.0.0.1", code = "482915", readTimeoutMs = 3_000))
            .also { closers += it::stop }
        val info = r.start()
        val e = TcpEmitterEndpoint(EmitterConfig(connectTimeoutMs = 2_000, readTimeoutMs = 3_000, pingIntervalMs = 500, ackTimeoutMs = 2_000))
            .also { closers += it::close }
        val deps = object : MagicDeps by FakeDeps(tmp.newFolder()) {
            override fun emitterEndpoint() = e
            override fun parsePairing(payload: String) = com.vals34.magic.link.PairingInfo.fromQrPayload(payload)
        }
        // Identifiant par défaut de l'appli (pas celui injecté par les autres tests).
        val vm = EmitterViewModel(deps)
        vm.connectQr(info.toQrPayload())
        waitFor { vm.ui.value.connected }

        val got = async(Dispatchers.IO) { withTimeout(8_000) { r.predictions.first() } }
        vm.pickCard("QH")
        vm.send()
        waitFor { vm.ui.value.delivery != Delivery.SENDING }

        assertNull("erreur affichée : ${vm.ui.value.deliveryError}", vm.ui.value.deliveryError)
        assertEquals(Delivery.RECEIVED, vm.ui.value.delivery)
        val p: Prediction = got.await()
        assertEquals("QH", p.slots.single().value)
        assertTrue(PredictionRules.isValidId(p.id))
    }
}
