package com.lifelens.core.security.pin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinPolicyTest {

    private fun check(pin: String) = PinPolicy.validate(pin.toCharArray())

    @Test
    fun `accepts a non-trivial six digit pin`() {
        assertNull(check("418093"))
        assertNull(check("418093275512"))
    }

    @Test
    fun `rejects wrong length and non digits`() {
        assertEquals(PinProblem.TOO_SHORT, check("41809"))
        assertEquals(PinProblem.TOO_SHORT, check(""))
        assertEquals(PinProblem.TOO_LONG, check("4180932755123"))
        assertEquals(PinProblem.NOT_DIGITS, check("41809a"))
        assertEquals(PinProblem.NOT_DIGITS, check("４１８０９３")) // full-width digits are not 0-9
    }

    @Test
    fun `rejects repeated digits and sequences`() {
        assertEquals(PinProblem.REPEATED_DIGIT, check("000000"))
        assertEquals(PinProblem.SEQUENCE, check("123456"))
        assertEquals(PinProblem.SEQUENCE, check("987654"))
        assertEquals(PinProblem.SEQUENCE, check("890123"))
        assertEquals(PinProblem.SEQUENCE, check("210987"))
    }
}
