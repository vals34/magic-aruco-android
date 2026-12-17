package com.vals34.magic.link

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/** Vrai récepteur + vrai émetteur sur des sockets en boucle locale (127.0.0.1). */
class LoopbackIntegrationTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private val closers = mutableListOf<() -> Unit>()
    private val card = Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH"), SlotContent(1, ContentType.TEXT, "Tour Eiffel")))

    private fun receiver(port: Int = 0, discovery: Discovery? = null, code: String = "123456") =
        TcpReceiverEndpoint(ReceiverConfig(port = port, bindHost = "127.0.0.1", advertisedHost = "127.0.0.1", code = code, readTimeoutMs = 3_000), discovery)
            .also { closers += it::stop }

    private fun emitter(discovery: Discovery? = null) = TcpEmitterEndpoint(
        EmitterConfig(connectTimeoutMs = 1_000, readTimeoutMs = 2_000, pingIntervalMs = 200, ackTimeoutMs = 1_500, reconnectInitialMs = 50, reconnectMaxMs = 200, discoveryTimeoutMs = 5_000),
        discovery,
    ).also { closers += it::close }

    @After
    fun tearDown() = closers.reversed().forEach { runCatching { it() } }

    private suspend fun eventually(timeoutMs: Long = 5_000, block: () -> Any?) {
        withTimeout(timeoutMs) {
            while (block() == null) delay(20)
        }
    }

    @Test
    fun sendIsAckedAndDelivered() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val got = async(Dispatchers.IO) { withTimeout(5_000) { r.predictions.first() } }
        val e = emitter()
        assertTrue(e.connect(info).isSuccess)
        assertTrue(e.state.value is LinkState.Connected)
        assertTrue(e.send(card).isSuccess)
        assertEquals(card, got.await())
        assertEquals(Delivery.Acked("p1"), e.delivery.value)
        eventually { (r.state.value as? LinkState.Connected)?.takeIf { it.peerName == "émetteur" } }
    }

    @Test
    fun statusUpdatesFlowBackToEmitter() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val e = emitter()
        e.connect(info).getOrThrow()
        e.send(card).getOrThrow()
        r.publishStatus(ReceiverStatus.Rendering(0.4f))
        eventually { (e.delivery.value as? Delivery.Rendering)?.takeIf { it.fraction == 0.4f } }
        r.publishStatus(ReceiverStatus.Ready)
        eventually { e.delivery.value as? Delivery.Ready }
        r.publishStatus(ReceiverStatus.Playing)
        eventually { e.delivery.value as? Delivery.Playing }
        assertEquals(ReceiverStatus.Playing, e.receiverStatus.first())
    }

    @Test
    fun wrongSecretIsRejected() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val e = emitter()
        val res = e.connect(info.copy(secret = LinkCrypto.secretFromCode("000000")))
        assertTrue(res.exceptionOrNull() is PairingRejectedException)
        assertTrue(e.state.value is LinkState.Failed)
        assertTrue(r.state.value is LinkState.Waiting)
    }

    @Test
    fun reconnectsAfterConnectionDrop() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val e = emitter()
        e.connect(info).getOrThrow()
        val states = Collections.synchronizedList(mutableListOf<LinkState>())
        val watch = launch(Dispatchers.IO) { e.state.collect { states += it } }
        delay(100)
        r.dropActiveConnection()
        // Parcourir une synchronizedList exige son verrou (sinon ConcurrentModificationException vue en CI).
        eventually { synchronized(states) { states.lastOrNull { it is LinkState.Waiting } } }
        watch.cancel()
        eventually { e.state.value as? LinkState.Connected }
        assertTrue(e.send(card).isSuccess)
        assertEquals(card, withTimeout(2_000) { r.predictions.first() })
    }

    @Test
    fun reconnectsWhenReceiverRestartsOnSamePort() = runBlocking<Unit> {
        val port = ServerSocket(0).use { it.localPort }
        val r1 = receiver(port)
        val info = r1.start()
        assertEquals(port, info.port)
        val e = emitter()
        e.connect(info).getOrThrow()
        r1.stop()
        eventually { e.state.value as? LinkState.Waiting }
        delay(300) // l'émetteur échoue quelques fois (récepteur absent), puis…
        val r2 = receiver(port)
        r2.start()
        eventually { e.state.value as? LinkState.Connected }
        assertTrue(e.send(card).isSuccess)
        assertEquals(card, withTimeout(2_000) { r2.predictions.first() })
    }

    @Test
    fun resentPredictionIsAckedButDeliveredOnce() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val received = Collections.synchronizedList(mutableListOf<Prediction>())
        val job = launch(Dispatchers.IO) { r.predictions.collect { received += it } }
        val e = emitter()
        e.connect(info).getOrThrow()
        assertTrue(e.send(card).isSuccess)
        assertTrue(e.send(card).isSuccess)
        assertTrue(e.send(card.copy(id = "p2")).isSuccess)
        delay(300)
        assertEquals(listOf("p1", "p2"), synchronized(received) { received.map { it.id } })
        job.cancel()
    }

    @Test
    fun invalidPredictionFailsLocally() = runBlocking<Unit> {
        val e = emitter()
        val res = e.send(Prediction("x", listOf(SlotContent(0, ContentType.CARD, "dame"))))
        assertTrue(res.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun connectByCodeUsesUdpDiscovery() = runBlocking<Unit> {
        val udpPort = DatagramSocket(0).use { it.localPort }
        val r = receiver(discovery = UdpDiscovery(port = udpPort, targets = { listOf(loopback) }).also { closers += it::stop }, code = "731904")
        r.start()
        val e = emitter(UdpDiscovery(port = udpPort, targets = { listOf(loopback) }, queryIntervalMs = 100))
        assertTrue(e.connectByCode("731904").isSuccess)
        assertTrue(e.send(card).isSuccess)
        assertEquals(card, withTimeout(2_000) { r.predictions.first() })
    }

    @Test
    fun wrongCodeIsNotDiscovered() = runBlocking<Unit> {
        val udpPort = DatagramSocket(0).use { it.localPort }
        receiver(discovery = UdpDiscovery(port = udpPort, targets = { listOf(loopback) }).also { closers += it::stop }, code = "731904").start()
        val e = TcpEmitterEndpoint(EmitterConfig(discoveryTimeoutMs = 800), UdpDiscovery(port = udpPort, targets = { listOf(loopback) }, queryIntervalMs = 100))
            .also { closers += it::close }
        assertTrue(e.connectByCode("731905").isFailure)
    }

    /** Client brut : rejoue une trame captée → refusée, connexion coupée, une seule prédiction. */
    @Test
    fun replayedFrameIsRejected() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val received = Collections.synchronizedList(mutableListOf<Prediction>())
        val job = launch(Dispatchers.IO) { r.predictions.collect { received += it } }
        Socket(loopback, info.port).use { s ->
            s.soTimeout = 2_000
            val out = s.getOutputStream()
            val reader = LineReader(s.getInputStream())
            fun write(line: String) { out.write((line + "\n").toByteArray()); out.flush() }
            write(LinkProtocol.encode(Envelope(t = FrameType.HELLO, n = "n1", peer = "brut"), info.secret))
            val welcome = LinkProtocol.decode(reader.readLine()!!, info.secret)!!
            assertEquals("n1", welcome.re)
            val pred = LinkProtocol.encode(Envelope(t = FrameType.PRED, sid = welcome.sid, seq = 1, id = "p1", pred = card), info.secret)
            write(pred)
            val ack = LinkProtocol.decode(reader.readLine()!!, info.secret)!!
            assertEquals(FrameType.ACK, ack.t)
            assertEquals(true, ack.ok)
            write(pred) // rejeu à l'identique (même seq)
            assertNull(runCatching { reader.readLine() }.getOrNull())
        }
        // Rejeu dans une autre session : le sid ne correspond pas.
        Socket(loopback, info.port).use { s ->
            s.soTimeout = 2_000
            val out = s.getOutputStream()
            val reader = LineReader(s.getInputStream())
            out.write((LinkProtocol.encode(Envelope(t = FrameType.HELLO, n = "n2"), info.secret) + "\n").toByteArray())
            reader.readLine()!!
            out.write((LinkProtocol.encode(Envelope(t = FrameType.PRED, sid = "ancien", seq = 5, id = "p9", pred = card.copy(id = "p9")), info.secret) + "\n").toByteArray())
            out.flush()
            assertNull(runCatching { reader.readLine() }.getOrNull())
        }
        delay(200)
        assertEquals(listOf("p1"), synchronized(received) { received.map { it.id } })
        job.cancel()
    }

    @Test
    fun receiverNacksInvalidPredictionFromRawClient() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        Socket(loopback, info.port).use { s ->
            s.soTimeout = 2_000
            val out = s.getOutputStream()
            val reader = LineReader(s.getInputStream())
            out.write((LinkProtocol.encode(Envelope(t = FrameType.HELLO, n = "n"), info.secret) + "\n").toByteArray())
            val w = LinkProtocol.decode(reader.readLine()!!, info.secret)!!
            val bad = Prediction("b", listOf(SlotContent(0, ContentType.CARD, "ZZ")))
            out.write((LinkProtocol.encode(Envelope(t = FrameType.PRED, sid = w.sid, seq = 1, id = "b", pred = bad), info.secret) + "\n").toByteArray())
            out.flush()
            val ack = LinkProtocol.decode(reader.readLine()!!, info.secret)!!
            assertEquals(false, ack.ok)
            assertEquals("code carte invalide", ack.err)
        }
    }

    @Test
    fun oversizedOrUnsignedInputIsDroppedAndServerKeepsWorking() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        Socket(loopback, info.port).use { s ->
            s.soTimeout = 2_000
            s.getOutputStream().write(ByteArray(10_000) { 'x'.code.toByte() })
            assertNull(runCatching { LineReader(s.getInputStream()).readLine() }.getOrNull())
        }
        Socket(loopback, info.port).use { s ->
            s.soTimeout = 2_000
            s.getOutputStream().write("slot=0;type=CARD;content=QH\n".toByteArray()) // ancien protocole non signé
            assertNull(runCatching { LineReader(s.getInputStream()).readLine() }.getOrNull())
        }
        val e = emitter()
        e.connect(info).getOrThrow()
        assertTrue(e.send(card).isSuccess)
    }

    @Test
    fun newEmitterReplacesOldOne() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val e1 = emitter()
        e1.connect(info).getOrThrow()
        val e2 = TcpEmitterEndpoint(EmitterConfig(deviceName = "deuxième", pingIntervalMs = 200)).also { closers += it::close }
        e2.connect(info).getOrThrow()
        eventually { (r.state.value as? LinkState.Connected)?.takeIf { it.peerName == "deuxième" } }
        assertTrue(e2.send(card).isSuccess)
        eventually { e1.state.value as? LinkState.Failed } // l'ancien ne reprend pas la main
        delay(500)
        assertEquals(LinkState.Connected("deuxième"), r.state.value)
        assertTrue(e1.send(card.copy(id = "p2")).isFailure)
    }

    @Test
    fun smsFallbackFeedsReceiverWithReplayProtection() = runBlocking<Unit> {
        val r = receiver()
        val info = r.start()
        val sms = PredictionCodec.toSms(card, info.secret)
        val res = r.deliverFromSms(sms)
        assertEquals(SmsResult.Accepted(card), res)
        assertEquals(card, withTimeout(1_000) { r.predictions.first() })
        assertTrue(r.deliverFromSms(sms) is SmsResult.Rejected)
        assertTrue(r.deliverFromSms(PredictionCodec.toSms(card.copy(id = "p2"))) is SmsResult.Rejected) // non signé
        assertTrue(r.deliverFromSms(PredictionCodec.toSms(card.copy(id = "p3"), info.secret, System.currentTimeMillis() - 3_600_000)) is SmsResult.Rejected)
    }

    @Test
    fun qrOnlyPairingUsesRandomSecret() = runBlocking<Unit> {
        val r = TcpReceiverEndpoint(ReceiverConfig(port = 0, bindHost = "127.0.0.1", advertisedHost = "127.0.0.1", codePairing = false)).also { closers += it::stop }
        val info = r.start()
        assertTrue(!info.secret.contentEquals(LinkCrypto.secretFromCode(info.code)))
        val fromQr = PairingInfo.fromQrPayload(info.toQrPayload())!!
        val e = emitter()
        assertTrue(e.connect(fromQr).isSuccess)
        assertTrue(e.send(card).isSuccess)
    }
}
