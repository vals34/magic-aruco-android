package com.vals34.magic.link

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests sur appareil / émulateur (job CI « emulator ») : NSD réel, sockets Android, QR zxing. */
@RunWith(AndroidJUnit4::class)
class LinkDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val card = Prediction("dev1", listOf(SlotContent(0, ContentType.CARD, "QH")))

    @Test
    fun emitterAndReceiverOnDevice() = runBlocking<Unit> {
        val r = TcpReceiverEndpoint(ReceiverConfig(port = 0, advertisedHost = "127.0.0.1"))
        val e = TcpEmitterEndpoint()
        try {
            val info = r.start()
            assertTrue(e.connect(PairingInfo.fromQrPayload(info.toQrPayload())!!).isSuccess)
            assertTrue(e.send(card).isSuccess)
            assertEquals(card, withTimeout(5_000) { r.predictions.first() })
            r.publishStatus(ReceiverStatus.Ready)
            withTimeout(5_000) { e.receiverStatus.first { it == ReceiverStatus.Ready } }
        } finally {
            e.close()
            r.stop()
        }
    }

    /** Le récepteur s'annonce par NSD, l'émetteur le trouve avec le seul code à 6 chiffres. */
    @Test
    fun connectByCodeWithNsd() = runBlocking<Unit> {
        val code = LinkCrypto.randomCode()
        val r = TcpReceiverEndpoint(ReceiverConfig(port = 0, code = code), NsdDiscovery(context))
        val e = TcpEmitterEndpoint(EmitterConfig(discoveryTimeoutMs = 20_000), NsdDiscovery(context))
        try {
            r.start()
            val res = e.connectByCode(code)
            assertTrue("connectByCode : " + res.exceptionOrNull(), res.isSuccess)
            assertTrue(e.send(card).isSuccess)
            assertEquals(card, withTimeout(5_000) { r.predictions.first() })
        } finally {
            e.close()
            r.stop()
        }
    }

    @Test
    fun qrBitmapIsGenerated() {
        val info = PairingInfo("192.168.43.1", 8742, "123456", LinkCrypto.randomSecret())
        val bmp = PairingQr.bitmap(info, 512)
        assertEquals(512, bmp.width)
        assertNotNull(PairingQr.scanOptions())
    }

    @Test
    fun pbkdf2IsAvailableOnDevice() {
        assertEquals(32, LinkCrypto.secretFromCode("123456").size)
    }
}
