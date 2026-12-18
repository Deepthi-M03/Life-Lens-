package com.lifelens.app.testing

import com.lifelens.core.security.seal.SealException
import com.lifelens.core.security.seal.SecretSealer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM with a JVM key; [loseKey] imitates a Keystore key that was wiped. */
class JvmSealer : SecretSealer {
    private var key: SecretKey? = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    fun loseKey() { key = null }

    override fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key ?: throw SealException(SealException.Reason.KEY_UNAVAILABLE), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return iv + cipher.doFinal(plaintext)
    }

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        val k = key ?: throw SealException(SealException.Reason.KEY_UNAVAILABLE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(sealed, 12, sealed.size - 12)
        } catch (e: java.security.GeneralSecurityException) {
            throw SealException(SealException.Reason.TAMPERED, e)
        }
    }
}
