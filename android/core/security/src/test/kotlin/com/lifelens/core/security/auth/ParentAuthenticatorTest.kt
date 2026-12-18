package com.lifelens.core.security.auth

import com.lifelens.core.common.time.BootCounter
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.security.attempts.AttemptLimiter
import com.lifelens.core.security.pin.PinProblem
import com.lifelens.core.security.pin.SecretHasher
import com.lifelens.core.security.session.ParentSessionManager
import com.lifelens.core.security.store.CredentialStore
import com.lifelens.core.security.store.FileAttemptStateStore
import com.lifelens.core.security.store.StoredVerifier
import com.lifelens.core.security.testing.CapturedLog
import com.lifelens.core.security.testing.SoftwareSealer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom

class ParentAuthenticatorTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val log = CapturedLog()

    private var elapsed = 1_000_000L
    private val clock = ElapsedClock { elapsed }
    private val sealer = SoftwareSealer()
    private lateinit var sessions: ParentSessionManager
    private lateinit var auth: ParentAuthenticator
    private lateinit var recoveryCode: String

    /** A fresh object graph over the same files, as after an app restart. */
    private fun build(): ParentAuthenticator {
        val store = CredentialStore(tmp.root, sealer)
        sessions = ParentSessionManager(clock)
        return ParentAuthenticator(
            credentials = store,
            hasher = SecretHasher(SecureRandom(), minIterations = 1_000),
            iterations = { 1_000 },
            pinLimiter = AttemptLimiter(FileAttemptStateStore(store.pinAttemptsFile), clock, BootCounter { 1 }),
            recoveryLimiter = AttemptLimiter(FileAttemptStateStore(store.recoveryAttemptsFile), clock, BootCounter { 1 }),
            sessions = sessions,
            elapsedClock = clock,
            random = SecureRandom(),
        )
    }

    @Before
    fun setUp() {
        auth = build()
        val result = auth.setUp(PIN.toCharArray()) as SetPinResult.Done
        recoveryCode = String(result.recoveryCode!!)
    }

    @Test
    fun `setup is trust on first use and cannot be repeated`() {
        assertTrue(auth.isSetUp())
        assertEquals(SetPinResult.AlreadySetUp, auth.setUp("553201".toCharArray()))
        assertEquals(SetPinResult.AlreadySetUp, build().setUp("553201".toCharArray()))
    }

    @Test
    fun `setup refuses a weak pin and stores nothing`() {
        val fresh = File(tmp.root, "other").also { it.mkdirs() }
        val store = CredentialStore(fresh, sealer)
        val a = ParentAuthenticator(
            store, SecretHasher(SecureRandom(), 1_000), { 1_000 },
            AttemptLimiter(FileAttemptStateStore(store.pinAttemptsFile), clock, BootCounter { 1 }),
            AttemptLimiter(FileAttemptStateStore(store.recoveryAttemptsFile), clock, BootCounter { 1 }),
            ParentSessionManager(clock), clock, SecureRandom(),
        )

        assertEquals(SetPinResult.Rejected(PinProblem.SEQUENCE), a.setUp("123456".toCharArray()))
        assertFalse(a.isSetUp())
        assertEquals(0, fresh.listFiles()!!.size)
    }

    @Test
    fun `no file contains the pin or recovery code`() {
        val secrets = listOf(PIN, recoveryCode, recoveryCode.replace("-", "")).map { it.toByteArray(Charsets.US_ASCII) }
        tmp.root.walkTopDown().filter { it.isFile }.forEach { f ->
            val bytes = f.readBytes()
            secrets.forEach { s -> assertFalse("${f.name} contains a secret", contains(bytes, s)) }
        }
    }

    @Test
    fun `logs never contain the pin, a guess or the recovery code`() {
        auth.unlock("000001".toCharArray())
        auth.unlock(PIN.toCharArray())
        auth.verifyRecoveryCode("ABCDE-FGHJK-MNPQR-STVWX".toCharArray())
        val authorization = (auth.verifyRecoveryCode(recoveryCode.toCharArray()) as AuthResult.Success).authorization
        val newCode = String((auth.changePin(authorization, "553201".toCharArray()) as SetPinResult.Done).recoveryCode!!)

        val text = log.text()
        assertTrue("expected some log output", text.isNotBlank())
        listOf(PIN, "000001", "553201", recoveryCode, newCode, "ABCDE", recoveryCode.substring(0, 5)).forEach {
            assertFalse("log contains $it", text.contains(it))
        }
    }

    @Test
    fun `unlock starts a session, verifyPin does not`() {
        assertTrue(auth.verifyPin(PIN.toCharArray()) is AuthResult.Success)
        assertFalse(sessions.isActive())

        assertTrue(auth.unlock(PIN.toCharArray()) is AuthResult.Success)
        assertTrue(sessions.isActive())
    }

    @Test
    fun `wrong pin does not start a session and is counted across restarts`() {
        repeat(5) { assertEquals(AuthResult.Wrong(it + 1, 0), auth.unlock("000001".toCharArray())) }
        assertFalse(sessions.isActive())

        val restarted = build()
        assertEquals(AuthResult.Wrong(6, 30_000), restarted.unlock("000001".toCharArray()))
        assertEquals(AuthResult.LockedOut(30_000), restarted.unlock(PIN.toCharArray()))
        assertFalse(sessions.isActive())
    }

    @Test
    fun `pin lockout does not block the recovery code`() {
        repeat(6) { auth.unlock("000001".toCharArray()) }
        assertTrue(auth.verifyPin(PIN.toCharArray()) is AuthResult.LockedOut)

        val result = auth.verifyRecoveryCode(recoveryCode.toCharArray())

        assertTrue(result is AuthResult.Success)
        assertEquals(AuthMethod.RECOVERY_CODE, (result as AuthResult.Success).authorization.method)
        assertFalse("recovery must never start a session", sessions.isActive())
    }

    @Test
    fun `recovery code is checked case and separator insensitively, malformed input is not counted`() {
        assertTrue(auth.verifyRecoveryCode(recoveryCode.lowercase().replace("-", " ").toCharArray()) is AuthResult.Success)
        repeat(20) { assertEquals(AuthResult.Malformed, auth.verifyRecoveryCode("not a code".toCharArray())) }
        assertTrue(auth.verifyRecoveryCode(recoveryCode.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `wrong recovery codes are rate limited separately`() {
        val wrong = "00000-00000-00000-00000".toCharArray()
        repeat(5) { auth.verifyRecoveryCode(wrong) }
        assertEquals(AuthResult.Wrong(6, 30_000), auth.verifyRecoveryCode(wrong))
        assertTrue(auth.verifyRecoveryCode(recoveryCode.toCharArray()) is AuthResult.LockedOut)
        assertTrue("PIN unaffected", auth.verifyPin(PIN.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `lost keystore key makes the pin unavailable but recovery still works and sets a new pin`() {
        sealer.loseKey()

        assertEquals(AuthResult.Unavailable(StoredVerifier.Reason.KEY_UNAVAILABLE), auth.unlock(PIN.toCharArray()))
        assertFalse(sessions.isActive())

        val authorization = (auth.verifyRecoveryCode(recoveryCode.toCharArray()) as AuthResult.Success).authorization
        val fixedSealer = SoftwareSealer() // the OS would create a new key on next seal
        val store = CredentialStore(tmp.root, fixedSealer)
        val rebuilt = ParentAuthenticator(
            store, SecretHasher(SecureRandom(), 1_000), { 1_000 },
            AttemptLimiter(FileAttemptStateStore(store.pinAttemptsFile), clock, BootCounter { 1 }),
            AttemptLimiter(FileAttemptStateStore(store.recoveryAttemptsFile), clock, BootCounter { 1 }),
            ParentSessionManager(clock), clock, SecureRandom(),
        )
        val changed = rebuilt.changePin(authorization, "553201".toCharArray()) as SetPinResult.Done

        assertNotNull("recovery code is single-use and must be replaced", changed.recoveryCode)
        assertTrue(rebuilt.unlock("553201".toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `changing the pin with the recovery code rotates the code`() {
        val authorization = (auth.verifyRecoveryCode(recoveryCode.toCharArray()) as AuthResult.Success).authorization
        val newCode = String((auth.changePin(authorization, "553201".toCharArray()) as SetPinResult.Done).recoveryCode!!)

        assertTrue(auth.verifyRecoveryCode(recoveryCode.toCharArray()) is AuthResult.Wrong)
        assertTrue(auth.verifyRecoveryCode(newCode.toCharArray()) is AuthResult.Success)
        assertTrue(auth.verifyPin("553201".toCharArray()) is AuthResult.Success)
        assertTrue(auth.verifyPin(PIN.toCharArray()) is AuthResult.Wrong)
    }

    @Test
    fun `changing the pin with the pin keeps the recovery code and ends the session`() {
        auth.unlock(PIN.toCharArray())
        val authorization = (auth.verifyPin(PIN.toCharArray()) as AuthResult.Success).authorization

        val result = auth.changePin(authorization, "553201".toCharArray()) as SetPinResult.Done

        assertNull(result.recoveryCode)
        assertFalse(sessions.isActive())
        assertTrue(auth.verifyRecoveryCode(recoveryCode.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `an authorization works once and only while fresh`() {
        val a = (auth.verifyPin(PIN.toCharArray()) as AuthResult.Success).authorization
        assertTrue(auth.changePin(a, "553201".toCharArray()) is SetPinResult.Done)
        assertEquals(SetPinResult.NotAuthorized, auth.changePin(a, "662914".toCharArray()))

        val stale = (auth.verifyPin("553201".toCharArray()) as AuthResult.Success).authorization
        elapsed += ParentAuthenticator.FRESH_AUTH_MILLIS + 1
        assertEquals(SetPinResult.NotAuthorized, auth.changePin(stale, "662914".toCharArray()))
        assertTrue(auth.verifyPin("553201".toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `a weak new pin is refused without using up the authorization`() {
        val a = (auth.verifyPin(PIN.toCharArray()) as AuthResult.Success).authorization
        assertEquals(SetPinResult.Rejected(PinProblem.REPEATED_DIGIT), auth.changePin(a, "111111".toCharArray()))
        assertTrue(auth.changePin(a, "553201".toCharArray()) is SetPinResult.Done)
    }

    @Test
    fun `tampered pin record is unavailable, never accepted`() {
        val f = File(tmp.root, "pin.sealed")
        f.writeBytes(f.readBytes().also { it[20] = (it[20].toInt() xor 0x40).toByte() })

        assertEquals(AuthResult.Unavailable(StoredVerifier.Reason.CORRUPT), build().unlock(PIN.toCharArray()))
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        needle.isNotEmpty() && (0..haystack.size - needle.size).any { i -> needle.indices.all { haystack[i + it] == needle[it] } }

    private companion object {
        const val PIN = "418093"
    }
}
