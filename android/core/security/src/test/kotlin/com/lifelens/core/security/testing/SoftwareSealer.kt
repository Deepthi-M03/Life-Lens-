package com.lifelens.core.security.testing

import com.lifelens.core.security.seal.SealException
import com.lifelens.core.security.seal.SecretSealer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** JVM stand-in for the Keystore sealer: real AES-256-GCM, key held in memory. Tests only. */
class SoftwareSealer : SecretSealer {
    private var key: SecretKey? = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** Simulates the Keystore key being deleted or invalidated. */
    fun loseKey() {
        key = null
    }

    override fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray {
        val k = key ?: throw SealException(SealException.Reason.KEY_UNAVAILABLE)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, iv)); updateAAD(aad) }
        return iv + cipher.doFinal(plaintext)
    }

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        val k = key ?: throw SealException(SealException.Reason.KEY_UNAVAILABLE)
        if (sealed.size < 28) throw SealException(SealException.Reason.TAMPERED)
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, sealed, 0, 12))
                updateAAD(aad)
                doFinal(sealed, 12, sealed.size - 12)
            }
        } catch (e: GeneralSecurityException) {
            throw SealException(SealException.Reason.TAMPERED, e)
        }
    }
}
