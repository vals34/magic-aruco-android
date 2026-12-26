package com.vals34.magic.show

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PR v0.8 fiabilité : le rapport d'erreur est utile mais ne fuit jamais de donnée sensible. */
class ErrorReportTest {
    private val device = DeviceInfo("0.8.0", "OnePlus", "GM1925", "10 (API 29)")
    private val video = VideoInfo(1080, 1920, "video/avc")

    @Test
    fun reportContainsAllRequestedFields() {
        val ctx = FailureContext(
            step = "rendu",
            errorType = "IllegalArgumentException",
            message = "Unable to find selected quality",
            causeType = "IllegalStateException",
            causeMessage = "aucun codec",
            dateIso = "2026-12-26T10:00:00+01:00",
        )
        val text = ErrorReport.build(device, video, ctx)
        for (expected in listOf(
            "Rapport Magic ArUco", "2026-12-26T10:00:00+01:00", "0.8.0", "OnePlus GM1925", "10 (API 29)",
            "Étape : rendu", "IllegalArgumentException: Unable to find selected quality",
            "Cause : IllegalStateException: aucun codec", "1080x1920", "video/avc",
        )) assertTrue("manque : $expected", text.contains(expected))
    }

    @Test
    fun reportNeverContainsSensitiveValues() {
        val ctx = FailureContext(
            step = "rendu",
            errorType = "RuntimeException",
            message = "échec avec Dame de coeur et 9876 et 482915 sur 192.168.1.42 tel +33612345678",
            causeType = "IOException",
            causeMessage = "impossible de lire /storage/emulated/0/DCIM/secret_video.mp4 (fichier secret_video.mp4)",
            dateIso = "2026-12-26T10:00:00+01:00",
        )
        val text = ErrorReport.build(device, video, ctx, redact = listOf("Dame de coeur", "9876", "482915"))
        for (forbidden in listOf(
            "Dame de coeur", "9876", "482915", "192.168.1.42", "+33612345678",
            "secret_video.mp4", "/storage/emulated/0/DCIM",
        )) assertFalse("fuite : $forbidden dans\n$text", text.contains(forbidden))
        assertTrue(text.contains("[masqué]"))
    }

    @Test
    fun reportIsBounded() {
        val ctx = FailureContext("rendu", "E", "x".repeat(5000), dateIso = "2026-12-26T10:00:00+01:00")
        val text = ErrorReport.build(device, video, ctx)
        assertTrue(text.length <= ErrorReport.MAX_CHARS)
    }

    @Test
    fun knownFieldsAreNeverMaskedByShortRedactionValues() {
        val ctx = FailureContext(
            step = "rendu",
            errorType = "IllegalStateException",
            message = "échec au code 10",
            causeType = "IOException",
            causeMessage = "cause avec 10 dans le texte",
            errorCodeName = "ERROR_CODE_DECODING_FAILED",
            dateIso = "2026-12-26T10:00:00+01:00",
        )
        // Même avec « 10 » et « A » à masquer, les champs connus restent lisibles.
        val text = ErrorReport.build(device, video, ctx, redact = listOf("10", "A"))
        for (expected in listOf(
            "Android : 10 (API 29)", "Application : 0.8.0", "Téléphone : OnePlus GM1925",
            "Date : 2026-12-26T10:00:00+01:00", "1080x1920", "video/avc",
            "Code : ERROR_CODE_DECODING_FAILED",
        )) assertTrue("champ connu altéré : $expected\n$text", text.contains(expected))
        // Les textes libres, eux, sont expurgés (y compris les valeurs d'un seul caractère).
        assertFalse(text.contains("échec au code 10"))
        assertFalse(text.contains("cause avec 10"))
        assertTrue(text.contains("code [masqué]"))
        assertTrue(text.contains("cause avec [masqué] dans le texte"))
    }

    @Test
    fun singleCharRedactionMasksFreeText() {
        val text = ErrorReport.sanitize("lettre A dans le texte", redact = listOf("A"))
        assertTrue(text.contains("[masqué]"))
        assertFalse(text.contains("A"))
    }

    @Test
    fun fromThrowableCapturesTypeMessageAndCause() {
        val e = IllegalStateException("enveloppe", IllegalArgumentException("racine"))
        val ctx = ErrorReport.fromThrowable("analyse", e, "2026-12-26T10:00:00+01:00")
        assertTrue(ctx.errorType.contains("IllegalStateException"))
        assertTrue(ctx.message.contains("enveloppe"))
        assertTrue(ctx.causeType!!.contains("IllegalArgumentException"))
        assertTrue(ctx.causeMessage!!.contains("racine"))
        assertTrue(ctx.step == "analyse")
    }
}
