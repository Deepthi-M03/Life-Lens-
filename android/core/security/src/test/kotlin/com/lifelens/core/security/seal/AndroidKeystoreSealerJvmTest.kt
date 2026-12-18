package com.lifelens.core.security.seal

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * The plain JVM has no AndroidKeyStore, which stands in for a device whose Keystore cannot be
 * loaded. Creating the sealer must not fail (it happens at app startup), and opening a record
 * must report KEY_UNAVAILABLE so the recovery-code path is used.
 */
class AndroidKeystoreSealerJvmTest {

    @Test
    fun `construction never touches the keystore`() {
        AndroidKeystoreSealer("any_alias") // must not throw
    }

    @Test
    fun `an unloadable keystore makes records unavailable, not a crash`() {
        val sealer = AndroidKeystoreSealer("any_alias")
        val record = byteArrayOf(1, 12) + ByteArray(12) + ByteArray(32)
        try {
            sealer.open(record, "aad".toByteArray())
            fail("expected SealException")
        } catch (e: SealException) {
            assertEquals(SealException.Reason.KEY_UNAVAILABLE, e.reason)
        }
    }
}
