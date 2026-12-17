package com.vals34.magic.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsFormatTest {
    private val secret = LinkCrypto.secretFromCode("123456")
    private val now = 1_797_000_000_000L
    private val p = Prediction("k3J9xQ", listOf(SlotContent(1, ContentType.TEXT, "Tour Eiffel 100%"), SlotContent(0, ContentType.CARD, "QH")))

    @Test
    fun unsignedMatchesPlanExample() {
        val sample = Prediction("x", listOf(SlotContent(0, ContentType.CARD, "QH"), SlotContent(1, ContentType.TEXT, "Paris")))
        assertEquals("MA1 0:C:QH 1:T:Paris", PredictionCodec.toSms(sample))
        val back = PredictionCodec.fromSms("MA1 0:C:QH 1:T:Paris")!!
        assertEquals(sample.slots, back.slots)
    }

    @Test
    fun signedRoundTrip() {
        val sms = PredictionCodec.toSms(p, secret, now)
        assertTrue(sms, sms.startsWith("MA1 0:C:QH 1:T:Tour%20Eiffel%20100%25 i=k3J9xQ t="))
        assertTrue("court : " + sms.length, sms.length <= 160)
        val parsed = SmsFormat.parse(sms, secret)!!
        assertEquals(p.copy(slots = p.slots.sortedBy { it.slot }), parsed.prediction)
        assertEquals(now / 1000 * 1000, parsed.timestampMs)
        assertTrue(parsed.signed)
    }

    @Test
    fun signedSmsToleratesCaseAndSpacing() {
        val sms = PredictionCodec.toSms(p, secret, now)
        val messy = "  ma1  " + sms.removePrefix("MA1 ").replace(" ", "\n ") + " "
        assertNotNull(PredictionCodec.fromSms(messy, secret))
    }

    @Test
    fun signatureIsEnforcedWithSecret() {
        val sms = PredictionCodec.toSms(p, secret, now)
        assertNull(PredictionCodec.fromSms(sms, LinkCrypto.secretFromCode("654321")))
        assertNull(PredictionCodec.fromSms(sms.replace("0:C:QH", "0:C:KS"), secret))
        assertNull(PredictionCodec.fromSms(sms.substringBefore(" s="), secret)) // signature retirée
        assertNull(PredictionCodec.fromSms("MA1 0:C:QH 1:T:Paris", secret)) // non signé
        assertNull(PredictionCodec.fromSms(sms + " 2:T:ajout", secret)) // s= doit être le dernier jeton
    }

    @Test
    fun malformedSmsIsRejected() {
        listOf(
            "", "Bonjour", "MA2 0:C:QH", "MA1", "MA1 0:X:QH", "MA1 0:C:ZZ", "MA1 a:C:QH", "MA1 0C:QH",
            "MA1 0:T:abc%2", "MA1 0:T:%ZZ", "MA1 0:C:QH 0:C:KS", "MA1 0:T:" + "x".repeat(600),
            "MA1 0:C:QH t=!!", "MA1 0:C:QH i=a i=b",
        ).forEach { assertNull(it, PredictionCodec.fromSms(it)) }
    }

    @Test
    fun percentEncodingRoundTripsUnicode() {
        val v = "Dame de cœur 50% \t ok"
        assertEquals(v, SmsFormat.decode(SmsFormat.encode(v)))
        assertTrue(!SmsFormat.encode(v).contains(' '))
    }

    @Test
    fun replayGuardChecksWindowAndIds() {
        var clock = now
        val g = SmsReplayGuard(windowMs = 60_000, maxFutureMs = 10_000, clock = { clock })
        assertNull(g.check("a", now))
        assertEquals("SMS rejoué", g.check("a", now))
        assertEquals("SMS expiré", g.check("b", now - 61_000))
        assertEquals("SMS daté du futur", g.check("c", now + 11_000))
        assertEquals("SMS non horodaté", g.check("d", null))
        clock += 5_000
        assertNull(g.check("e", now))
    }
}
