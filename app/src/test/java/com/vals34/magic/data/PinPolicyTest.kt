package com.vals34.magic.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinPolicyTest {
    @Test
    fun validFormats_acceptDigitsOnlyBetween4And8() {
        assertTrue(PinPolicy.isValidFormat("1234"))
        assertTrue(PinPolicy.isValidFormat("0000"))
        assertTrue(PinPolicy.isValidFormat("12345"))
        assertTrue(PinPolicy.isValidFormat("12345678")) // max autorisé
    }

    @Test
    fun validFormats_rejectTooShortTooLongAndNonDigits() {
        assertFalse(PinPolicy.isValidFormat(""))
        assertFalse(PinPolicy.isValidFormat("123")) // 3 : sous le minimum
        assertFalse(PinPolicy.isValidFormat("123456789")) // 9 : au-dessus du maximum
        assertFalse(PinPolicy.isValidFormat("12a4"))
        assertFalse(PinPolicy.isValidFormat("12 34")) // espace interdit
        assertFalse(PinPolicy.isValidFormat(" 1234"))
        assertFalse(PinPolicy.isValidFormat("1234 "))
        assertFalse(PinPolicy.isValidFormat("12-4"))
        assertFalse(PinPolicy.isValidFormat("＋１２３４")) // chiffres non ASCII
        assertFalse(PinPolicy.isValidFormat("１２３４")) // chiffres pleine largeur interdits
    }

    @Test
    fun isDefault_onlyExactDefaultCode() {
        assertTrue(PinPolicy.isDefault("1234"))
        assertFalse(PinPolicy.isDefault("12345"))
        assertFalse(PinPolicy.isDefault("01234"))
        assertFalse(PinPolicy.isDefault(" 1234")) // pas de trim : comparaison stricte
        assertFalse(PinPolicy.isDefault(""))
        assertEquals(CodeHash.DEFAULT_CODE, "1234") // cohérence avec le hashage existant
    }

    @Test
    fun lockoutMillis_noLockBeforeFiveFailures() {
        assertEquals(0L, PinPolicy.lockoutMillis(0))
        assertEquals(0L, PinPolicy.lockoutMillis(1))
        assertEquals(0L, PinPolicy.lockoutMillis(4))
    }

    @Test
    fun lockoutMillis_growingDelayCappedAtFiveMinutes() {
        assertEquals(30_000L, PinPolicy.lockoutMillis(5)) // 5 échecs : 30 s
        assertEquals(60_000L, PinPolicy.lockoutMillis(6)) // 60 s
        assertEquals(120_000L, PinPolicy.lockoutMillis(7)) // 120 s
        assertEquals(240_000L, PinPolicy.lockoutMillis(8)) // 240 s
        assertEquals(300_000L, PinPolicy.lockoutMillis(9)) // plafonné à 5 min
        assertEquals(300_000L, PinPolicy.lockoutMillis(100)) // toujours plafonné
    }

    @Test
    fun remainingAttempts_neverNegative() {
        assertEquals(5, PinPolicy.remainingAttempts(0))
        assertEquals(1, PinPolicy.remainingAttempts(4))
        assertEquals(0, PinPolicy.remainingAttempts(5))
        assertEquals(0, PinPolicy.remainingAttempts(6))
        assertEquals(0, PinPolicy.remainingAttempts(99))
        assertEquals(5, PinPolicy.remainingAttempts(-1)) // valeur négative traitée comme 0 échec
    }

    @Test
    fun constants_matchSpec() {
        assertEquals(4, PinPolicy.MIN_LENGTH)
        assertEquals(8, PinPolicy.MAX_LENGTH)
        assertEquals(5, PinPolicy.MAX_ATTEMPTS)
    }
}