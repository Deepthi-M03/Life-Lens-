package com.lifelens.core.security.pin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class SecretHasherTest {

    /** Low cost so the tests are fast; the production floor is tested separately. */
    private val hasher = SecretHasher(SecureRandom(), minIterations = TEST_ITERATIONS)

    @Test
    fun `correct pin verifies, wrong pin does not`() {
        val verifier = hasher.hash("418093".toCharArray(), TEST_ITERATIONS)

        assertTrue(hasher.verify("418093".toCharArray(), verifier))
        assertFalse(hasher.verify("418094".toCharArray(), verifier))
        assertFalse(hasher.verify("4180930".toCharArray(), verifier))
        assertFalse(hasher.verify(CharArray(0), verifier))
    }

    @Test
    fun `same pin gets a different salt and hash every time`() {
        val a = hasher.hash("418093".toCharArray(), TEST_ITERATIONS)
        val b = hasher.hash("418093".toCharArray(), TEST_ITERATIONS)

        assertEquals(SecretHasher.SALT_BYTES, a.salt.size)
        assertEquals(SecretHasher.HASH_BYTES, a.hash.size)
        assertFalse(a.salt.contentEquals(b.salt))
        assertFalse(a.hash.contentEquals(b.hash))
        assertNotEquals(a, b)
    }

    @Test
    fun `same salt and cost give the same hash (deterministic)`() {
        val fixed = FixedRandom()
        val first = SecretHasher(fixed, TEST_ITERATIONS).hash("418093".toCharArray(), TEST_ITERATIONS)
        val second = SecretHasher(FixedRandom(), TEST_ITERATIONS).hash("418093".toCharArray(), TEST_ITERATIONS)

        assertEquals(first, second)
    }

    @Test
    fun `the pin itself is never stored or printed`() {
        val pin = "418093"
        val verifier = hasher.hash(pin.toCharArray(), TEST_ITERATIONS)
        val stored = verifier.salt + verifier.hash
        val pinBytes = pin.toByteArray(Charsets.US_ASCII)

        assertFalse(stored.toList().windowed(pinBytes.size).any { it == pinBytes.toList() })
        assertFalse(verifier.toString().contains(pin))
        assertEquals("SecretVerifier(iterations=$TEST_ITERATIONS)", verifier.toString())
    }

    @Test
    fun `verifier hands out copies, so its bytes cannot be changed from outside`() {
        val verifier = hasher.hash("418093".toCharArray(), TEST_ITERATIONS)
        verifier.hash.fill(0)
        verifier.salt.fill(0)

        assertTrue(hasher.verify("418093".toCharArray(), verifier))
    }

    @Test
    fun `tampered verifier does not verify`() {
        val v = hasher.hash("418093".toCharArray(), TEST_ITERATIONS)
        val flipped = v.hash.also { it[0] = (it[0].toInt() xor 1).toByte() }

        assertFalse(hasher.verify("418093".toCharArray(), SecretVerifier(v.salt, v.iterations, flipped)))
        assertFalse(hasher.verify("418093".toCharArray(), SecretVerifier(v.salt, v.iterations + 1, v.hash)))
    }

    @Test
    fun `production hasher refuses a cost below the floor, for hashing and verifying`() {
        val production = SecretHasher(SecureRandom())
        val weak = hasher.hash("418093".toCharArray(), TEST_ITERATIONS)

        assertThrows(IllegalArgumentException::class.java) {
            production.hash("418093".toCharArray(), SecretHasher.MIN_ITERATIONS - 1)
        }
        assertFalse(production.verify("418093".toCharArray(), weak))
    }

    @Test
    fun `production hasher round trip at the floor`() {
        val production = SecretHasher(SecureRandom())
        val verifier = production.hash("418093".toCharArray(), SecretHasher.MIN_ITERATIONS)

        assertTrue(production.verify("418093".toCharArray(), verifier))
        assertFalse(production.verify("418092".toCharArray(), verifier))
    }

    @Test
    fun `known answer for PBKDF2-HMAC-SHA256`() {
        // RFC 7914 section 11 test vector: P="passwd", S="salt", c=1, dkLen=64 (first 32 bytes).
        val expected = hex("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc")
        val vector = SecretVerifier("salt".toByteArray(), iterations = 1, hash = expected)
        val oneIteration = SecretHasher(SecureRandom(), minIterations = 1)

        assertArrayEquals(expected, vector.hash)
        assertTrue(oneIteration.verify("passwd".toCharArray(), vector))
        assertFalse(oneIteration.verify("Passwd".toCharArray(), vector))
    }

    private class FixedRandom : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) {
            for (i in bytes.indices) bytes[i] = i.toByte()
        }
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {
        const val TEST_ITERATIONS = 1_000
    }
}
