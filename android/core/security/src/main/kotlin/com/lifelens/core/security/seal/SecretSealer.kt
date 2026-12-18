package com.lifelens.core.security.seal

/**
 * Authenticated encryption for small secret records (the PIN verifier). [aad] is bound into
 * the ciphertext, so a record sealed for one purpose cannot be opened as another.
 */
interface SecretSealer {
    fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray

    /** @throws SealException if the key is gone or the record was altered. */
    fun open(sealed: ByteArray, aad: ByteArray): ByteArray
}

class SealException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        /** The key no longer exists or was invalidated by the OS. The record can never be opened. */
        KEY_UNAVAILABLE,

        /** Wrong format, wrong purpose or modified bytes. */
        TAMPERED,
    }
}
