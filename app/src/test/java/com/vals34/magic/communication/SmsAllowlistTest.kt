package com.vals34.magic.communication

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsAllowlistTest {
    @Test
    fun allowlist() {
        assertTrue(SmsAllowlist.accepts("", "+261340000000"))
        assertTrue(SmsAllowlist.accepts("+261 34 00 000 00, 0321111111", "+261340000000"))
        assertFalse(SmsAllowlist.accepts("0321111111", "+261340000000"))
    }
}
