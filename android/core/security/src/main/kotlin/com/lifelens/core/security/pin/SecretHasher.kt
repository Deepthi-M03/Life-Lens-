package com.lifelens.core.security.pin

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * What is stored instead of a secret: PBKDF2-HMAC-SHA256 output with its salt and cost.
 * The secret itself is never stored.
 */
class SecretVerifier(salt: ByteArray, val iterations: Int, hash: ByteArray) {
    private val saltBytes = salt.copyOf()
    private val hashBytes = hash.copyOf()

    val salt: ByteArray get() = saltBytes.copyOf()
    val hash: ByteArray get() = hashBytes.copyOf()

    override fun equals(other: Any?): Boolean =
        other is SecretVerifier && iterations == other.iterations &&
            saltBytes.contentEquals(other.saltBytes) && hashBytes.contentEquals(other.hashBytes)

    override fun hashCode(): Int = 31 * (31 * saltBytes.contentHashCode() + iterations) + hashBytes.contentHashCode()

    /** Never prints the hash or salt. */
    override fun toString(): String = "SecretVerifier(iterations=$iterations)"
}

/**
 * Hashes and verifies parent secrets (PIN, recovery code) with PBKDF2-HMAC-SHA256 and a unique
 * random salt per secret.
 *
 * PBKDF2 alone does not make a 6-digit PIN safe against offline guessing (10^6 candidates);
 * the PIN verifier is additionally sealed with an Android Keystore key (stage 2) and every
 * on-device guess goes through the attempt limiter.
 *
 * Callers own the [CharArray] they pass in and should zero it after use.
 */
class SecretHasher internal constructor(
    private val random: SecureRandom,
    private val minIterations: Int,
) {
    constructor(random: SecureRandom = SecureRandom()) : this(random, MIN_ITERATIONS)

    fun hash(secret: CharArray, iterations: Int): SecretVerifier {
        require(iterations >= minIterations) { "iterations below the minimum of $minIterations" }
        require(secret.isNotEmpty()) { "empty secret" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        return SecretVerifier(salt, iterations, derive(secret, salt, iterations))
    }

    /**
     * Constant-time comparison. A verifier whose cost is below the minimum (corrupt or tampered
     * record) never verifies.
     */
    fun verify(secret: CharArray, verifier: SecretVerifier): Boolean {
        if (verifier.iterations < minIterations || secret.isEmpty()) return false
        val candidate = derive(secret, verifier.salt, verifier.iterations)
        return MessageDigest.isEqual(candidate, verifier.hash)
    }

    private fun derive(secret: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(secret, salt, iterations, HASH_BYTES * 8)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val ALGORITHM = "PBKDF2WithHmacSHA256"

        /**
         * Absolute floor. It is below the OWASP Password Storage Cheat Sheet figure for
         * PBKDF2-HMAC-SHA256 (600,000) because mobile CPUs are slow; [IterationCalibrator]
         * raises it to the device's time budget, and the Keystore seal is the main defence.
         */
        const val MIN_ITERATIONS = 210_000
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
    }
}
