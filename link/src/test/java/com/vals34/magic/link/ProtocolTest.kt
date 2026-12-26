package com.vals34.magic.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ProtocolTest {
    private val secret = LinkCrypto.randomSecret()
    private val p = Prediction("abc123", listOf(SlotContent(0, ContentType.CARD, "QH"), SlotContent(1, ContentType.TEXT, "Tour \"Eiffel\", ,\"sig\":\"x")))

    @Test
    fun lineRoundTripIsJsonAndSigned() {
        val line = PredictionCodec.encodeLine(p, secret)
        assertTrue(line.startsWith("{") && line.endsWith("\"}"))
        assertTrue(line.contains("\"sig\":\""))
        assertEquals(p, PredictionCodec.decodeLine(line, secret))
        // Le JSON reste lisible par un parseur standard.
        assertNotNull(LinkProtocol.json.parseToJsonElement(line))
    }

    @Test
    fun wrongSecretOrTamperingIsRejected() {
        val line = PredictionCodec.encodeLine(p, secret)
        assertNull(PredictionCodec.decodeLine(line, LinkCrypto.randomSecret()))
        assertNull(PredictionCodec.decodeLine(line.replace("QH", "KS"), secret))
        assertNull(PredictionCodec.decodeLine(line.replace("\"sig\":\"", "\"sig\":\"A").dropLast(3) + "\"}", secret))
        assertNull(PredictionCodec.decodeLine(line.substringBefore(",\"sig\"") + "}", secret)) // non signée
        assertNull(PredictionCodec.decodeLine("slot=0;type=CARD;content=QH", secret)) // ancien protocole 0.5.1
    }

    @Test
    fun invalidPredictionIsRejectedEvenIfSigned() {
        val bad = Prediction("x", listOf(SlotContent(0, ContentType.CARD, "ZZ")))
        val line = LinkProtocol.encode(Envelope(t = FrameType.PRED, id = "x", pred = bad), secret)
        assertNull(PredictionCodec.decodeLine(line, secret))
    }

    @Test
    fun tooLongLineIsRejected() {
        val big = Prediction("big", listOf(SlotContent(0, ContentType.TEXT, "a".repeat(5000))))
        val line = LinkProtocol.encode(Envelope(t = FrameType.PRED, pred = big), secret)
        assertNull(LinkProtocol.decode(line, secret))
    }

    @Test
    fun statusesSerialize() {
        listOf(ReceiverStatus.Idle, ReceiverStatus.Rendering(0.42f), ReceiverStatus.Ready, ReceiverStatus.Playing, ReceiverStatus.Error("disque plein"))
            .forEach { s ->
                val line = LinkProtocol.encode(Envelope(t = FrameType.STATUS, status = s, sid = "s", seq = 3), secret)
                val env = LinkProtocol.decode(line, secret)!!
                assertEquals(s, env.status)
                assertEquals(3L, env.seq)
            }
    }

    @Test
    fun oldStatusWithoutReportStillDecodes() {
        // Ancien format (0.7.0) : pas de champ "report" dans le statut d'erreur.
        val unsigned = LinkProtocol.json.encodeToString(
            Envelope.serializer(),
            Envelope(t = FrameType.STATUS, status = ReceiverStatus.Error("disque plein"), sid = "s", seq = 1),
        ).replace(",\"report\":\"\"", "")
        val line = unsigned.dropLast(1) + ",\"sig\":\"" + LinkCrypto.hmacB64(secret, unsigned) + "\"}"
        val env = LinkProtocol.decode(line, secret)!!
        assertEquals(ReceiverStatus.Error("disque plein"), env.status)
    }

    @Test
    fun reportTravelsAndIsBounded() {
        val withReport = ReceiverStatus.Error("rendu impossible", "Rapport\nÉtape : rendu")
        val line = LinkProtocol.encode(Envelope(t = FrameType.STATUS, status = withReport, sid = "s", seq = 2), secret)
        assertEquals(withReport, LinkProtocol.decode(line, secret)!!.status)
        val tooLong = ReceiverStatus.Error("m", "x".repeat(2000))
        val line2 = LinkProtocol.encode(Envelope(t = FrameType.STATUS, status = tooLong, sid = "s", seq = 2), secret)
        val decoded = LinkProtocol.decode(line2, secret)!!.status as ReceiverStatus.Error
        assertEquals(ReceiverStatus.Error.MAX_REPORT_CHARS, decoded.report.length)
        assertEquals("m", decoded.message)
    }

    @Test(expected = LineTooLongException::class)
    fun lineReaderBoundsInput() {
        LineReader(ByteArrayInputStream(ByteArray(10_000) { 'a'.code.toByte() }), 4096).readLine()
    }

    @Test
    fun lineReaderSplitsLines() {
        val r = LineReader(ByteArrayInputStream("un\r\ndeux\npartiel".toByteArray()))
        assertEquals("un", r.readLine())
        assertEquals("deux", r.readLine())
        assertNull(r.readLine())
    }

    @Test
    fun rulesValidateContent() {
        fun v(type: ContentType, value: String) = PredictionRules.validate(Prediction("i", listOf(SlotContent(0, type, value))))
        listOf("AS", "10H", "QD", "2C", "KS", "JH").forEach { assertNull(it, v(ContentType.CARD, it)) }
        listOf("1S", "11H", "qh", "Q", "QX", "dame de coeur").forEach { assertNotNull(it, v(ContentType.CARD, it)) }
        assertNull(v(ContentType.NUMBER, "42"))
        assertNull(v(ContentType.NUMBER, "-3,5"))
        assertNotNull(v(ContentType.NUMBER, "quarante"))
        assertNotNull(v(ContentType.TEXT, " "))
        assertNotNull(v(ContentType.TEXT, "a\u0000b"))
        assertNotNull(PredictionRules.validate(Prediction("i", emptyList())))
        assertNotNull(PredictionRules.validate(Prediction("bad id!", listOf(SlotContent(0, ContentType.TEXT, "x")))))
        assertNotNull(PredictionRules.validate(Prediction("i", listOf(SlotContent(0, ContentType.TEXT, "x"), SlotContent(0, ContentType.TEXT, "y")))))
        assertNotNull(PredictionRules.validate(Prediction("i", listOf(SlotContent(16, ContentType.TEXT, "x")))))
    }
}
