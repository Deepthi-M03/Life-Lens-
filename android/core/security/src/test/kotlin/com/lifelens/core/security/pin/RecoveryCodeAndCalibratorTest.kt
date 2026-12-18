package com.lifelens.core.security.pin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class RecoveryCodeTest {

    @Test
    fun `generated code has four groups of five unambiguous symbols`() {
        val code = String(RecoveryCode.generate())

        assertTrue(code, Regex("^[0-9A-HJKMNP-TV-Z]{5}(-[0-9A-HJKMNP-TV-Z]{5}){3}$").matches(code))
    }

    @Test
    fun `codes are random`() {
        val codes = (1..50).map { String(RecoveryCode.generate(SecureRandom())) }.toSet()
        assertEquals(50, codes.size)
    }

    @Test
    fun `normalize accepts how a parent might type it back`() {
        val code = RecoveryCode.generate()
        val canonical = String(RecoveryCode.normalize(code)!!)

        assertEquals(RecoveryCode.SYMBOLS, canonical.length)
        assertEquals(canonical, String(RecoveryCode.normalize(String(code).lowercase().replace("-", " ").toCharArray())!!))
        assertEquals("0111ABCDEFGHJKMNPQRS", String(RecoveryCode.normalize("oIl1a-bcdef-ghjkm-npqrs".toCharArray())!!))
    }

    @Test
    fun `normalize rejects anything that cannot be a code`() {
        assertNull(RecoveryCode.normalize("ABCDE-FGHJK-MNPQR".toCharArray())) // too short
        assertNull(RecoveryCode.normalize("ABCDE-FGHJK-MNPQR-STVWX-Y".toCharArray())) // too long
        assertNull(RecoveryCode.normalize("ABCDE-FGHJK-MNPQR-STVWU".toCharArray())) // U is not in the alphabet
        assertNull(RecoveryCode.normalize("ABCDE_FGHJK_MNPQR_STVWX".toCharArray()))
    }

    @Test
    fun `normalized code round trips through the hasher`() {
        val hasher = SecretHasher(SecureRandom(), minIterations = 1_000)
        val code = RecoveryCode.generate()
        val verifier = hasher.hash(RecoveryCode.normalize(code)!!, 1_000)

        assertTrue(hasher.verify(RecoveryCode.normalize(String(code).lowercase().toCharArray())!!, verifier))
    }
}

class IterationCalibratorTest {

    @Test
    fun `scales to the time budget`() {
        // 210,000 iterations take 70 ms here, so 350 ms allows 1,050,000.
        assertEquals(1_050_000, IterationCalibrator(timeOneRun = { 70L }, targetMillis = 350).calibrate())
    }

    @Test
    fun `never goes below the floor or above the cap`() {
        assertEquals(SecretHasher.MIN_ITERATIONS, IterationCalibrator(timeOneRun = { 5_000L }).calibrate())
        assertEquals(2_000_000, IterationCalibrator(timeOneRun = { 0L }).calibrate())
        assertNotEquals(0, IterationCalibrator(timeOneRun = { -3L }).calibrate())
    }
}
