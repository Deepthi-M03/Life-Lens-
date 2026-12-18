package com.lifelens.core.security.seal

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import com.lifelens.core.common.log.LifeLensLog
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM with a non-exportable key in AndroidKeyStore (StrongBox when the device has it,
 * otherwise the device's default backing: normally the TEE; on emulators it is software, see
 * [keyProtection]). With hardware backing the key never leaves secure hardware, so a copied
 * record is useless off the device.
 *
 * The key deliberately does NOT require user authentication: the child may know the device
 * screen lock, so it would add nothing, and it would make the record unusable after the
 * screen lock changes.
 *
 * Record format: version (1 byte) | IV length (1 byte) | IV | ciphertext+tag.
 */
class AndroidKeystoreSealer(
    private val alias: String,
    private val preferStrongBox: Boolean = true,
) : SecretSealer {

    /**
     * Loaded on first use, never at construction: this object is created during app startup
     * (dependency injection), and a Keystore problem must never stop LifeLens from starting or
     * from re-applying restrictions.
     */
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    @Synchronized
    override fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: generateKey())
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw SealException(SealException.Reason.KEY_UNAVAILABLE, e)
        }
        cipher.updateAAD(aad)
        val iv = cipher.iv
        val body = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(2 + iv.size + body.size)
            .put(FORMAT_VERSION).put(iv.size.toByte()).put(iv).put(body).array()
    }

    @Synchronized
    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        if (sealed.size < 2 || sealed[0] != FORMAT_VERSION) throw SealException(SealException.Reason.TAMPERED)
        val ivLength = sealed[1].toInt()
        if (ivLength != GCM_IV_BYTES || sealed.size < 2 + ivLength + GCM_TAG_BITS / 8) {
            throw SealException(SealException.Reason.TAMPERED)
        }
        val key = try {
            existingKey()
        } catch (e: GeneralSecurityException) {
            // Keystore could not be loaded or read: treat like a lost key (the recovery code still works).
            throw SealException(SealException.Reason.KEY_UNAVAILABLE, e)
        } catch (e: java.io.IOException) {
            throw SealException(SealException.Reason.KEY_UNAVAILABLE, e)
        } ?: throw SealException(SealException.Reason.KEY_UNAVAILABLE)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, sealed, 2, ivLength))
            cipher.updateAAD(aad)
            return cipher.doFinal(sealed, 2 + ivLength, sealed.size - 2 - ivLength)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw SealException(SealException.Reason.KEY_UNAVAILABLE, e)
        } catch (e: AEADBadTagException) {
            throw SealException(SealException.Reason.TAMPERED, e)
        } catch (e: GeneralSecurityException) {
            throw SealException(SealException.Reason.TAMPERED, e)
        }
    }

    /** Where the key lives, for diagnostics: "STRONGBOX", "TEE", "SOFTWARE" or "NONE". */
    @Synchronized
    fun keyProtection(): String {
        val key = existingKey() ?: return "NONE"
        val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java) as KeyInfo
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
                else -> "UNKNOWN"
            }
        } else {
            @Suppress("DEPRECATION") // Replaced by securityLevel on API 31; this branch is API 29-30 only.
            if (info.isInsideSecureHardware) "TEE" else "SOFTWARE"
        }
    }

    /** Destroys the key. Every record sealed with it becomes permanently unreadable. */
    @Synchronized
    fun deleteKey() {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun existingKey(): SecretKey? = keyStore.getKey(alias, null) as SecretKey?

    private fun generateKey(): SecretKey {
        if (preferStrongBox) {
            try {
                return generate(strongBox = true)
            } catch (e: StrongBoxUnavailableException) {
                LifeLensLog.i(TAG, "StrongBox not available; using the default keystore backing")
            }
        }
        return generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .apply { if (strongBox) setIsStrongBoxBacked(true) }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val TAG = "KeystoreSealer"
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 1
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
