package com.vals34.magic.link

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Vérification (revue PR #9) : [TcpReceiverEndpoint] doit pouvoir redémarrer après [stop],
 * car SharedReceiverHost réutilise la même instance entre Galerie et Télécommande
 * (refs 0 → stop, puis acquire → start sur la MÊME instance).
 */
class TcpReceiverRestartTest {

    private fun receiver() = TcpReceiverEndpoint(
        ReceiverConfig(port = 0, bindHost = "127.0.0.1", advertisedHost = "127.0.0.1", code = "482915", readTimeoutMs = 3_000),
    )

    private fun emitter() = TcpEmitterEndpoint(
        EmitterConfig(connectTimeoutMs = 2_000, readTimeoutMs = 3_000, pingIntervalMs = 500, ackTimeoutMs = 2_000),
    )

    @Test
    fun sameInstanceRestartsAfterStop() = runBlocking<Unit> {
        val r = receiver()
        val e1 = emitter()
        try {
            val info1 = r.start()
            assertTrue(e1.connect(info1).isSuccess)
            val got1 = async(Dispatchers.IO) { withTimeout(5_000) { r.predictions.first() } }
            assertTrue(e1.send(Prediction("r1", listOf(SlotContent(0, ContentType.CARD, "QH")))).isSuccess)
            assertEquals("r1", got1.await().id)
        } finally {
            runCatching { e1.close() }
        }
        r.stop()
        assertEquals("le serveur doit être fermé après stop()", -1, r.boundPort)

        // Redémarrage de la MÊME instance : nouveau socket, nouvelle connexion, nouvelle prédiction.
        val e2 = emitter()
        try {
            val info2 = r.start()
            assertTrue(r.state.value is LinkState.Waiting)
            assertTrue("port rebinder après redémarrage", r.boundPort > 0)
            assertTrue("reconnexion après redémarrage", e2.connect(info2).isSuccess)
            val got2 = async(Dispatchers.IO) { withTimeout(5_000) { r.predictions.first() } }
            assertTrue(e2.send(Prediction("r2", listOf(SlotContent(0, ContentType.TEXT, "Lyon")))).isSuccess)
            assertEquals("r2", got2.await().id)
        } finally {
            runCatching { e2.close() }
            runCatching { r.stop() }
        }
    }
}