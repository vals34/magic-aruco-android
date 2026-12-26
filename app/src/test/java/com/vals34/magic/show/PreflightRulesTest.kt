package com.vals34.magic.show

import com.vals34.magic.data.Grade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreflightRulesTest {
    private val mb = 1024L * 1024L

    /** Tout est prêt : le cas le plus sain. */
    private fun allGood() = PreflightInput(
        videoReady = true,
        trackReady = true,
        trackQualityOk = true,
        freeBytes = 10 * 1024 * mb,
        batteryPercent = 90,
        charging = false,
        ignoresBatteryOptimizations = true,
        pinIsDefault = false,
        linkPaired = true,
    )

    private fun checkOf(checks: List<PreflightCheck>, id: String) = checks.first { it.id == id }

    @Test
    fun allGood_showIsReadyAndNoWarnNorFail() {
        val checks = PreflightRules.evaluate(allGood())
        assertTrue(PreflightRules.isShowReady(checks))
        assertTrue(checks.all { it.level == CheckLevel.OK })
    }

    @Test
    fun missingVideo_isBlockingFail() {
        val checks = PreflightRules.evaluate(allGood().copy(videoReady = false))
        val c = checkOf(checks, "video")
        assertEquals(CheckLevel.FAIL, c.level)
        assertNotNull(c.action)
        assertFalse(PreflightRules.isShowReady(checks))
    }

    @Test
    fun missingTrack_isBlockingFail() {
        val checks = PreflightRules.evaluate(allGood().copy(trackReady = false))
        assertEquals(CheckLevel.FAIL, checkOf(checks, "track").level)
        assertFalse(PreflightRules.isShowReady(checks))
    }

    @Test
    fun badTrackQuality_isBlockingFail() {
        val checks = PreflightRules.evaluate(allGood().copy(trackQualityOk = false))
        assertEquals(CheckLevel.FAIL, checkOf(checks, "track").level)
        assertFalse(PreflightRules.isShowReady(checks))
    }

    @Test
    fun mediocreTrackQuality_isWarnNotBlocking() {
        val checks = PreflightRules.evaluate(allGood().copy(trackGrade = Grade.ORANGE))
        assertEquals(CheckLevel.WARN, checkOf(checks, "track").level)
        assertTrue(PreflightRules.isShowReady(checks))
    }

    @Test
    fun explicitGradeOverridesQualityFlag() {
        // trackQualityOk=true mais note RED fournie : le GRADE réel fait foi.
        val checks = PreflightRules.evaluate(allGood().copy(trackGrade = Grade.RED))
        assertEquals(CheckLevel.FAIL, checkOf(checks, "track").level)
    }

    @Test
    fun freeSpaceThresholds_exactBoundaries() {
        // < 500 Mo : FAIL
        assertEquals(CheckLevel.FAIL, checkOf(PreflightRules.evaluate(allGood().copy(freeBytes = 500 * mb - 1)), "storage").level)
        // exactement 500 Mo : plus FAIL, mais < 2 Go donc WARN
        assertEquals(CheckLevel.WARN, checkOf(PreflightRules.evaluate(allGood().copy(freeBytes = 500 * mb)), "storage").level)
        // juste sous 2 Go : WARN
        assertEquals(CheckLevel.WARN, checkOf(PreflightRules.evaluate(allGood().copy(freeBytes = 2 * 1024 * mb - 1)), "storage").level)
        // exactement 2 Go : OK
        assertEquals(CheckLevel.OK, checkOf(PreflightRules.evaluate(allGood().copy(freeBytes = 2 * 1024 * mb)), "storage").level)
    }

    @Test
    fun lowFreeSpace_isBlockingFail() {
        val checks = PreflightRules.evaluate(allGood().copy(freeBytes = 100 * mb))
        assertEquals(CheckLevel.FAIL, checkOf(checks, "storage").level)
        assertFalse(PreflightRules.isShowReady(checks))
    }

    @Test
    fun batteryThresholds_withoutCharger() {
        fun level(pct: Int) = checkOf(PreflightRules.evaluate(allGood().copy(batteryPercent = pct)), "battery").level
        assertEquals(CheckLevel.FAIL, level(19))
        assertEquals(CheckLevel.WARN, level(20)) // seuil exact : plus FAIL
        assertEquals(CheckLevel.WARN, level(49))
        assertEquals(CheckLevel.OK, level(50)) // seuil exact : plus WARN
        assertEquals(CheckLevel.OK, level(100))
    }

    @Test
    fun chargingMakesLowBatteryNonBlocking() {
        val checks = PreflightRules.evaluate(allGood().copy(batteryPercent = 5, charging = true))
        assertEquals(CheckLevel.OK, checkOf(checks, "battery").level)
        assertTrue(PreflightRules.isShowReady(checks))
    }

    @Test
    fun notIgnoringBatteryOptimizations_isWarnWithAction() {
        val checks = PreflightRules.evaluate(allGood().copy(ignoresBatteryOptimizations = false))
        val c = checkOf(checks, "battery_optim")
        assertEquals(CheckLevel.WARN, c.level)
        assertEquals("Ouvrir les réglages batterie", c.action)
        assertTrue(PreflightRules.isShowReady(checks)) // non bloquant
    }

    @Test
    fun disabledPin_isOkNotWarn() {
        val checks = PreflightRules.evaluate(allGood().copy(pinEnabled = false, pinIsDefault = true))
        val c = checkOf(checks, "pin")
        assertEquals(CheckLevel.OK, c.level)
        assertTrue(PreflightRules.isShowReady(checks))
    }

    @Test
    fun disabledPinWithoutDefaultStillOk() {
        val checks = PreflightRules.evaluate(allGood().copy(pinEnabled = false, pinIsDefault = false))
        assertEquals(CheckLevel.OK, checkOf(checks, "pin").level)
    }

    @Test
    fun defaultPin_isWarnWithChangeCodeAction() {
        val checks = PreflightRules.evaluate(allGood().copy(pinIsDefault = true))
        val c = checkOf(checks, "pin")
        assertEquals(CheckLevel.WARN, c.level)
        assertEquals("Changer le code", c.action)
        assertTrue(PreflightRules.isShowReady(checks)) // non bloquant
    }

    @Test
    fun unpairedLink_isWarnNotBlocking_smsStillPossible() {
        val checks = PreflightRules.evaluate(allGood().copy(linkPaired = false))
        val c = checkOf(checks, "link")
        assertEquals(CheckLevel.WARN, c.level)
        assertTrue(c.detail.contains("SMS"))
        assertTrue(PreflightRules.isShowReady(checks)) // la liaison n'est pas bloquante
    }

    @Test
    fun orderIsStable_blockingFirstThenWarningsThenOk() {
        val checks = PreflightRules.evaluate(
            PreflightInput( // mélange : un FAIL, plusieurs WARN, le reste OK
                videoReady = false,
                trackReady = true,
                trackQualityOk = true,
                freeBytes = 600 * mb, // WARN (< 2 Go)
                batteryPercent = 30, // WARN
                charging = false,
                ignoresBatteryOptimizations = false, // WARN
                pinIsDefault = true, // WARN
                linkPaired = false, // WARN
            ),
        )
        val levels = checks.map { it.level }
        // Ordre strictement décroissant de gravité : FAIL, puis WARN, puis OK (tri stable).
        assertEquals(levels.sortedByDescending { it.ordinal }, levels)
        // Le premier point est bien bloquant.
        assertEquals(CheckLevel.FAIL, checks.first().level)
    }

    @Test
    fun everyCheckHasUserFacingTexts() {
        val checks = PreflightRules.evaluate(PreflightInput()) // tout par défaut (mauvais cas)
        assertTrue(checks.isNotEmpty())
        for (c in checks) {
            assertTrue(c.title.isNotBlank())
            assertTrue(c.detail.isNotBlank())
            assertTrue(c.id.isNotBlank())
        }
    }

    @Test
    fun defaultInput_producesSeveralFails() {
        val checks = PreflightRules.evaluate(PreflightInput())
        // vidéo absente, track absent, espace 0, batterie 100 mais débranchée... :
        assertTrue(checks.any { it.level == CheckLevel.FAIL })
        assertFalse(PreflightRules.isShowReady(checks))
    }

    @Test
    fun isShowReady_emptyListIsReady() {
        assertTrue(PreflightRules.isShowReady(emptyList()))
    }
}