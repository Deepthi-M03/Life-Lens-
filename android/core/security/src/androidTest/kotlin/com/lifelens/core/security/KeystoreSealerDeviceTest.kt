package com.lifelens.core.security

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lifelens.core.security.seal.AndroidKeystoreSealer
import com.lifelens.core.security.seal.SealException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Runs against the device's real AndroidKeyStore. Uses its own key alias and deletes it. */
@RunWith(AndroidJUnit4::class)
class KeystoreSealerDeviceTest {

    private val sealer = AndroidKeystoreSealer(ALIAS)
    private val aad = "test.purpose.v1".toByteArray()
    private val secret = "verifier bytes".toByteArray()

    @After
    fun deleteTestKey() = sealer.deleteKey()

    @Test
    fun roundTrip_andKeyIsInKeystore() {
        val sealed = sealer.seal(secret, aad)

        assertArrayEquals(secret, sealer.open(sealed, aad))
        assertArrayEquals(secret, AndroidKeystoreSealer(ALIAS).open(sealed, aad)) // new instance, same key
        val protection = sealer.keyProtection()
        Log.i("LifeLens/KeystoreTest", "key protection on this device: $protection")
        assertTrue(protection, protection in setOf("STRONGBOX", "TEE", "SOFTWARE"))
    }

    @Test
    fun everySealUsesAFreshIv() {
        assertNotEquals(sealer.seal(secret, aad).toList(), sealer.seal(secret, aad).toList())
    }

    @Test
    fun ciphertextDoesNotContainThePlaintext() {
        val sealed = sealer.seal(secret, aad)
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains(String(secret)))
    }

    @Test
    fun wrongPurposeIsRejected() {
        val sealed = sealer.seal(secret, aad)
        expect(SealException.Reason.TAMPERED) { sealer.open(sealed, "other.purpose.v1".toByteArray()) }
    }

    @Test
    fun modifiedOrTruncatedRecordIsRejected() {
        val sealed = sealer.seal(secret, aad)
        for (i in sealed.indices) {
            val copy = sealed.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            expect(SealException.Reason.TAMPERED) { sealer.open(copy, aad) }
        }
        expect(SealException.Reason.TAMPERED) { sealer.open(sealed.copyOf(sealed.size - 1), aad) }
        expect(SealException.Reason.TAMPERED) { sealer.open(ByteArray(0), aad) }
    }

    @Test
    fun deletedKeyMakesOldRecordsUnreadable_andANewKeyIsCreatedOnNextSeal() {
        val old = sealer.seal(secret, aad)
        sealer.deleteKey()
        assertEquals("NONE", sealer.keyProtection())

        expect(SealException.Reason.KEY_UNAVAILABLE) { sealer.open(old, aad) }

        val fresh = sealer.seal(secret, aad)
        assertArrayEquals(secret, sealer.open(fresh, aad))
        expect(SealException.Reason.TAMPERED) { sealer.open(old, aad) } // old record + new key
    }

    private fun expect(reason: SealException.Reason, block: () -> Unit) {
        try {
            block()
            fail("expected SealException($reason)")
        } catch (e: SealException) {
            assertEquals(reason, e.reason)
        }
    }

    private companion object {
        const val ALIAS = "lifelens_test_sealer"
    }
}
