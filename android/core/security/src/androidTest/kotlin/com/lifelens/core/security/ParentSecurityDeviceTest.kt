package com.lifelens.core.security

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.common.time.SystemBootCounter
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.auth.ConfirmCodeResult
import com.lifelens.core.security.auth.ParentSecurity
import com.lifelens.core.security.auth.SetPinResult
import com.lifelens.core.security.seal.AndroidKeystoreSealer
import com.lifelens.core.security.store.StoredVerifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The production object graph (real Keystore, real files, real elapsedRealtime and boot count)
 * in a scratch directory of the TEST app. Never touches the LifeLens app's data.
 */
@RunWith(AndroidJUnit4::class)
class ParentSecurityDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File
    private val sealer = AndroidKeystoreSealer(ALIAS)

    private fun graph() = ParentSecurity.create(dir, sealer, ElapsedClock.SYSTEM, SystemBootCounter(context))

    @Before
    fun freshDir() {
        dir = File(context.noBackupFilesDir, "parent_auth_test").apply { deleteRecursively(); mkdirs() }
        sealer.deleteKey()
    }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
        sealer.deleteKey()
    }

    @Test
    fun platformClocksAreAvailable() {
        assertNotNull("Settings.Global.BOOT_COUNT not readable", SystemBootCounter(context).bootCount())
        val a = ElapsedClock.SYSTEM.elapsedMillis()
        SystemClock.sleep(5)
        assertTrue(ElapsedClock.SYSTEM.elapsedMillis() > a)
    }

    @Test
    fun setupUnlockAndRestart_withCalibratedCost() {
        val security = graph()
        val start = SystemClock.elapsedRealtime()
        val code = setUpConfirmed(security)
        val setupMillis = SystemClock.elapsedRealtime() - start
        assertTrue(code.isNotEmpty())

        val t0 = SystemClock.elapsedRealtime()
        assertTrue(security.authenticator.unlock(PIN.toCharArray()) is AuthResult.Success)
        val verifyMillis = SystemClock.elapsedRealtime() - t0
        Log.i("LifeLens/SecurityTest", "setup=${setupMillis}ms verify=${verifyMillis}ms keyProtection=${sealer.keyProtection()}")
        assertTrue(security.sessions.isActive())
        // Calibrated to ~350 ms with a 210,000-iteration floor: must not be trivially fast.
        assertTrue("verification took only ${verifyMillis}ms", verifyMillis >= 50)

        val restarted = graph()
        assertFalse("sessions must not survive a restart", restarted.sessions.isActive())
        assertTrue(restarted.authenticator.isSetUp())
        assertTrue(restarted.authenticator.verifyPin(PIN.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun lockoutPersistsOnDisk() {
        val security = graph()
        setUpConfirmed(security)
        repeat(5) { security.authenticator.unlock("000001".toCharArray()) }
        assertEquals(30_000L, (security.authenticator.unlock("000001".toCharArray()) as AuthResult.Wrong).lockoutMillis)

        val locked = graph().authenticator.unlock(PIN.toCharArray())
        assertTrue("expected lockout after restart, got $locked", locked is AuthResult.LockedOut)
    }

    @Test
    fun lostKeystoreKey_pinUnavailable_recoveryCodeStillWorksAndSetsNewPin() {
        val security = graph()
        val code = setUpConfirmed(security)

        sealer.deleteKey() // e.g. keystore reset by the OS

        val again = graph()
        assertEquals(AuthResult.Unavailable(StoredVerifier.Reason.KEY_UNAVAILABLE), again.authenticator.unlock(PIN.toCharArray()))
        val auth = (again.authenticator.verifyRecoveryCode(code.toCharArray()) as AuthResult.Success).authorization
        val changed = again.authenticator.changePin(auth, "553201".toCharArray()) as SetPinResult.Done

        assertNotNull(changed.recoveryCode)
        assertTrue(graph().authenticator.unlock("553201".toCharArray()) is AuthResult.Success)
    }

    @Test
    fun filesOnDiskNeverContainSecrets() {
        val security = graph()
        val code = setUpConfirmed(security)
        security.authenticator.unlock("000001".toCharArray())

        val secrets = listOf(PIN, code, code.replace("-", ""), "000001")
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val text = String(f.readBytes(), Charsets.ISO_8859_1)
            secrets.forEach { assertFalse("${f.name} contains a secret", text.contains(it)) }
        }
        assertEquals(setOf("pin.sealed", "recovery.verifier", "pin.attempts"), dir.list()!!.toSet())
    }

    /** First setup as the app does it: choose the PIN, then confirm the recovery code. Returns the code. */
    private fun setUpConfirmed(security: ParentSecurity): String {
        val issued = (security.authenticator.setUp(PIN.toCharArray()) as SetPinResult.Done).recoveryCode!!
        assertEquals(ConfirmCodeResult.Active, security.authenticator.confirmRecoveryCode(issued))
        return issued.text()
    }

    private companion object {
        const val ALIAS = "lifelens_test_parent_pin"
        const val PIN = "418093"
    }
}
