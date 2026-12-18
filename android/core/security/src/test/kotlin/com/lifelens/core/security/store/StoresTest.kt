package com.lifelens.core.security.store

import com.lifelens.core.common.time.BootCounter
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.security.attempts.AttemptLimiter
import com.lifelens.core.security.attempts.AttemptResult
import com.lifelens.core.security.attempts.AttemptState
import com.lifelens.core.security.pin.SecretHasher
import com.lifelens.core.security.testing.CapturedLog
import com.lifelens.core.security.testing.SoftwareSealer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom

class AtomicFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `write replaces existing content and leaves no temp file`() {
        val file = File(tmp.root, "sub/record.bin")
        AtomicFiles.write(file, byteArrayOf(1, 2, 3))
        AtomicFiles.write(file, byteArrayOf(9))

        assertArrayEquals(byteArrayOf(9), AtomicFiles.readOrNull(file))
        assertFalse(File(file.parentFile, "record.bin.tmp").exists())
        assertNull(AtomicFiles.readOrNull(File(tmp.root, "missing")))
    }

    @Test
    fun `a leftover temp file from a crash does not affect reads or the next write`() {
        val file = File(tmp.root, "record.bin")
        AtomicFiles.write(file, byteArrayOf(1))
        File(tmp.root, "record.bin.tmp").writeBytes(byteArrayOf(7, 7)) // crash mid-write

        assertArrayEquals(byteArrayOf(1), AtomicFiles.readOrNull(file))
        AtomicFiles.write(file, byteArrayOf(2))
        assertArrayEquals(byteArrayOf(2), AtomicFiles.readOrNull(file))
    }
}

class FileAttemptStateStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val log = CapturedLog()

    private var elapsed = 500_000L
    private fun limiter(store: FileAttemptStateStore) = AttemptLimiter(store, ElapsedClock { elapsed }, BootCounter { 3 })

    @Test
    fun `round trip, including a missing boot count`() {
        val store = FileAttemptStateStore(File(tmp.root, "pin.attempts"))
        assertNull(store.read())

        store.write(AttemptState(7, 60_000, 123, 4))
        assertEquals(AttemptState(7, 60_000, 123, 4), store.read())
        store.write(AttemptState(1, 0, -5, null))
        assertEquals(AttemptState(1, 0, -5, null), FileAttemptStateStore(File(tmp.root, "pin.attempts")).read())
    }

    @Test
    fun `counts survive a new store and limiter (app restart)`() {
        val file = File(tmp.root, "pin.attempts")
        repeat(6) { limiter(FileAttemptStateStore(file)).attempt { false } }

        assertEquals(30_000, limiter(FileAttemptStateStore(file)).remainingLockoutMillis())
    }

    @Test
    fun `corrupt file fails closed with a one hour lockout that is then saved`() {
        val file = File(tmp.root, "pin.attempts").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val store = FileAttemptStateStore(file)

        assertEquals(FileAttemptStateStore.PENALTY, store.read())
        val l = limiter(store)
        assertEquals(60 * 60_000L, l.remainingLockoutMillis())
        assertTrue(l.attempt { true } is AttemptResult.LockedOut)

        // The penalty was re-anchored and written over the corrupt bytes, so it counts down.
        elapsed += 60 * 60_000L
        assertEquals(0, limiter(FileAttemptStateStore(file)).remainingLockoutMillis())
        assertEquals(AttemptResult.Success, limiter(FileAttemptStateStore(file)).attempt { true })
    }

    @Test
    fun `wrong magic or trailing bytes are treated as corrupt`() {
        val file = File(tmp.root, "pin.attempts")
        val good = Codecs.encodeAttempts(AttemptState(2, 0, 10, 1))
        file.writeBytes(good + 0)
        assertEquals(FileAttemptStateStore.PENALTY, FileAttemptStateStore(file).read())

        file.writeBytes(good.copyOf().also { it[0] = 0 })
        assertEquals(FileAttemptStateStore.PENALTY, FileAttemptStateStore(file).read())
    }
}

class CredentialStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sealer = SoftwareSealer()
    private val hasher = SecretHasher(SecureRandom(), minIterations = 1_000)
    private val verifier = hasher.hash("418093".toCharArray(), 1_000)

    @Test
    fun `pin verifier round trip, sealed on disk`() {
        val store = CredentialStore(tmp.root, sealer)
        assertFalse(store.hasPin())
        assertEquals(StoredVerifier.Absent, store.loadPin())

        store.savePin(verifier)

        assertTrue(store.hasPin())
        assertEquals(StoredVerifier.Present(verifier), CredentialStore(tmp.root, sealer).loadPin())
        val onDisk = File(tmp.root, "pin.sealed").readBytes()
        assertFalse("verifier hash visible on disk", contains(onDisk, verifier.hash))
        assertFalse("verifier salt visible on disk", contains(onDisk, verifier.salt))
    }

    @Test
    fun `recovery verifier is stored unsealed and survives losing the key`() {
        val store = CredentialStore(tmp.root, sealer)
        store.savePin(verifier)
        store.saveRecovery(verifier)

        sealer.loseKey()

        assertEquals(StoredVerifier.Unusable(StoredVerifier.Reason.KEY_UNAVAILABLE), store.loadPin())
        assertEquals(StoredVerifier.Present(verifier), store.loadRecovery())
    }

    @Test
    fun `modified sealed pin record is unusable, not accepted`() {
        val store = CredentialStore(tmp.root, sealer)
        store.savePin(verifier)
        val file = File(tmp.root, "pin.sealed")
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })

        assertEquals(StoredVerifier.Unusable(StoredVerifier.Reason.CORRUPT), store.loadPin())
    }

    @Test
    fun `damaged recovery record is unusable`() {
        val store = CredentialStore(tmp.root, sealer)
        File(tmp.root, "recovery.verifier").writeBytes(byteArrayOf(0x4C, 0x4C))

        assertEquals(StoredVerifier.Unusable(StoredVerifier.Reason.CORRUPT), store.loadRecovery())
    }

    @Test
    fun `verifier codec rejects wrong salt or hash sizes`() {
        val bytes = Codecs.encodeVerifier(verifier)
        bytes[9] = 15 // salt length byte
        assertEquals(StoredVerifier.Unusable(StoredVerifier.Reason.CORRUPT), CredentialStore(tmp.root, sealer).let {
            File(tmp.root, "recovery.verifier").writeBytes(bytes)
            it.loadRecovery()
        })
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { i -> needle.indices.all { haystack[i + it] == needle[it] } }
}
