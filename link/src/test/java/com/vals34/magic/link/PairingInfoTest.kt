package com.vals34.magic.link

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.BarcodeFormat
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingInfoTest {
    private val secret = ByteArray(32) { it.toByte() }

    @Test
    fun qrPayloadRoundTrip() {
        val info = PairingInfo("192.168.43.17", 8742, "042519", secret)
        val payload = info.toQrPayload()
        assertTrue(payload.startsWith("magic://192.168.43.17:8742?c=042519&k="))
        assertEquals(info, PairingInfo.fromQrPayload(payload))
    }

    @Test
    fun ipv6HostIsBracketed() {
        val info = PairingInfo("fe80::1", 9000, "123456", secret)
        assertTrue(info.toQrPayload().startsWith("magic://[fe80::1]:9000"))
        assertEquals(info, PairingInfo.fromQrPayload(info.toQrPayload()))
    }

    @Test
    fun rejectsMalformedPayloads() {
        val k = LinkCrypto.b64url(secret)
        listOf(
            "", "hello", "http://1.2.3.4:8742?c=123456&k=" + k,
            "magic://1.2.3.4?c=123456&k=" + k, // pas de port
            "magic://1.2.3.4:8742?c=12345&k=" + k, // code à 5 chiffres
            "magic://1.2.3.4:8742?c=12a456&k=" + k,
            "magic://1.2.3.4:8742?c=123456", // pas de secret
            "magic://1.2.3.4:8742?c=123456&k=" + LinkCrypto.b64url(ByteArray(8)), // secret trop court
            "magic://1.2.3.4:8742?c=123456&k=***",
        ).forEach { assertNull(it, PairingInfo.fromQrPayload(it)) }
    }

    @Test
    fun toStringHidesSecret() {
        val s = PairingInfo("h", 1, "123456", secret).toString()
        assertFalse(s.contains(LinkCrypto.b64url(secret)))
        assertTrue(s.contains("***"))
    }

    /** Encode le payload en vrai QR (ZXing) puis le relit : la chaîne passe telle quelle. */
    @Test
    fun payloadSurvivesRealQrEncodeDecode() {
        val info = PairingInfo("10.0.0.5", 8742, "999001", LinkCrypto.randomSecret())
        val matrix = QRCodeWriter().encode(info.toQrPayload(), BarcodeFormat.QR_CODE, 400, 400)
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix.get(i % matrix.width, i / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width, matrix.height, pixels)))
        val text = QRCodeReader().decode(bitmap).text
        assertEquals(info, PairingInfo.fromQrPayload(text))
    }

    @Test
    fun codeDerivedSecretIsStableAndCodeSpecific() {
        val a = LinkCrypto.secretFromCode("123456")
        assertTrue(a.contentEquals(LinkCrypto.secretFromCode("123456")))
        assertFalse(a.contentEquals(LinkCrypto.secretFromCode("123457")))
        assertEquals(32, a.size)
        assertEquals(12, LinkCrypto.discoveryTag("123456").length)
        assertFalse(LinkCrypto.discoveryTag("123456").contains("123456"))
    }
}
