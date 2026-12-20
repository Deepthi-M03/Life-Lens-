package com.lifelens.app.ui.parent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lifelens.app.data.FakeDeviceOwnerController
import com.lifelens.app.data.PolicyLock
import com.lifelens.app.data.RecoveryCoordinator
import com.lifelens.app.data.RecoveryResult
import com.lifelens.app.testing.JvmSealer
import com.lifelens.core.common.time.Clock
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.database.LifeLensDatabase
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.database.RecoveryStateEntity
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.auth.ParentSecurity
import com.lifelens.core.security.pin.PinProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Parent and Recovery screens' logic, against the real authenticator and a real database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ParentScreensViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private lateinit var db: LifeLensDatabase
    private lateinit var controller: FakeDeviceOwnerController
    private lateinit var security: ParentSecurity
    private lateinit var coordinator: RecoveryCoordinator
    private lateinit var parent: ParentViewModel
    private lateinit var recovery: RecoveryViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LifeLensDatabase::class.java)
            .allowMainThreadQueries()
            // Run Room on the test dispatcher so advanceUntilIdle() also waits for database calls.
            .setQueryCoroutineContext(dispatcher)
            .build()
        controller = FakeDeviceOwnerController(installed = mutableSetOf(GAME))
        security = ParentSecurity.create(tmp.newFolder("auth"), JvmSealer(), ElapsedClock { 10_000L }) { 1 }
        coordinator = RecoveryCoordinator(
            controller, security.authenticator, security.sessions, db.appPolicyDao(), db.auditLogDao(),
            db.suspensionLedgerDao(), db.recoveryStateDao(), db.hardeningLedgerDao(), Clock { 1_000L }, ElapsedClock { 10_000L }, PolicyLock(), dispatcher,
        )
        parent = ParentViewModel(security.authenticator, security.sessions, coordinator, dispatcher)
        recovery = RecoveryViewModel(coordinator, controller, dispatcher)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun kotlinx.coroutines.test.TestScope.setUpPin(): String {
        parent.setUp(PIN.toCharArray(), PIN.toCharArray())
        advanceUntilIdle()
        val code = parent.state.value.recoveryCode!!.text()
        parent.acknowledgeRecoveryCode()
        advanceUntilIdle()
        return code
    }

    @Test
    fun `fresh install shows setup`() = runTest(dispatcher) {
        parent.refresh(); advanceUntilIdle()
        assertFalse(parent.state.value.loading)
        assertFalse(parent.state.value.isSetUp)
    }

    @Test
    fun `setup - mismatched or weak PINs are refused and every secret is zeroed`() = runTest(dispatcher) {
        val pin = PIN.toCharArray()
        val other = "482917".toCharArray()
        parent.setUp(pin, other); advanceUntilIdle()
        assertEquals(ParentMessage.PinsDoNotMatch, parent.state.value.message)
        assertTrue(pin.all { it == '\u0000' } && other.all { it == '\u0000' })

        parent.setUp("123456".toCharArray(), "123456".toCharArray()); advanceUntilIdle()
        assertEquals(ParentMessage.PinRejected(PinProblem.SEQUENCE), parent.state.value.message)
        assertFalse(parent.state.value.isSetUp)
    }

    @Test
    fun `setup - shows the recovery code, and saves PIN and code only when it is confirmed`() = runTest(dispatcher) {
        parent.setUp(PIN.toCharArray(), PIN.toCharArray()); advanceUntilIdle()

        val state = parent.state.value
        assertFalse("nothing saved yet", state.isSetUp)
        assertFalse(security.authenticator.isSetUp())
        assertNull(state.message)
        val display = state.recoveryCode!!
        val code = display.text()
        assertTrue(Regex("[0-9A-Z]{5}(-[0-9A-Z]{5}){3}").matches(code))
        assertEquals("NewRecoveryCode(hidden)", display.toString())

        parent.acknowledgeRecoveryCode(); advanceUntilIdle()
        assertNull(parent.state.value.recoveryCode)
        assertTrue(parent.state.value.isSetUp)
        assertTrue(parent.state.value.hasRecoveryCode)
        assertEquals(ParentMessage.PinSetUp, parent.state.value.message)
        assertTrue(display.text().all { it == '\u0000' })
        assertTrue(security.authenticator.verifyRecoveryCode(code.toCharArray()) is AuthResult.Success)
        assertTrue(security.authenticator.verifyPin(PIN.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `setup - a code replaced by a newer setup can't be confirmed, and nothing is saved`() = runTest(dispatcher) {
        parent.setUp(PIN.toCharArray(), PIN.toCharArray()); advanceUntilIdle()
        // Another screen (or the first-run gate) starts setup again.
        val other = ParentViewModel(security.authenticator, security.sessions, coordinator, dispatcher)
        other.setUp(NEW_PIN.toCharArray(), NEW_PIN.toCharArray()); advanceUntilIdle()

        parent.acknowledgeRecoveryCode(); advanceUntilIdle()

        assertEquals(ParentMessage.CodeExpired(duringSetup = true), parent.state.value.message)
        assertNull(parent.state.value.recoveryCode)
        assertFalse(parent.state.value.isSetUp)
        assertFalse(security.authenticator.isSetUp())
    }

    @Test
    fun `new recovery code - needs the PIN, and replaces the old code only when confirmed`() = runTest(dispatcher) {
        val oldCode = setUpPin()

        parent.newRecoveryCode("000111".toCharArray()); advanceUntilIdle()
        assertTrue((parent.state.value.message as ParentMessage.Auth).result is AuthResult.Wrong)
        assertNull(parent.state.value.recoveryCode)

        val pin = PIN.toCharArray()
        parent.newRecoveryCode(pin); advanceUntilIdle()
        assertTrue("PIN zeroed", pin.all { it == '\u0000' })
        val newCode = parent.state.value.recoveryCode!!.text()
        assertTrue(security.authenticator.verifyRecoveryCode(oldCode.toCharArray()) is AuthResult.Success)

        parent.acknowledgeRecoveryCode(); advanceUntilIdle()
        assertEquals(ParentMessage.NewCodeActive, parent.state.value.message)
        assertTrue(security.authenticator.verifyRecoveryCode(oldCode.toCharArray()) is AuthResult.Wrong)
        assertTrue(security.authenticator.verifyRecoveryCode(newCode.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `unlock, countdown and lock`() = runTest(dispatcher) {
        setUpPin()

        parent.unlock("000111".toCharArray()); advanceUntilIdle()
        assertTrue((parent.state.value.message as ParentMessage.Auth).result is AuthResult.Wrong)
        assertFalse(parent.state.value.unlocked)

        parent.unlock(PIN.toCharArray()); advanceUntilIdle()
        assertEquals(ParentMessage.Unlocked, parent.state.value.message)
        assertTrue(parent.state.value.unlocked)
        assertTrue(security.sessions.isActive())

        parent.lock()
        assertFalse(parent.state.value.unlocked)
        assertFalse(security.sessions.isActive())
    }

    @Test
    fun `a second request while one is running is ignored and its secret zeroed`() = runTest(dispatcher) {
        setUpPin()
        val second = PIN.toCharArray()

        parent.unlock("000111".toCharArray())
        parent.unlock(second)
        assertTrue(second.all { it == '\u0000' })
        advanceUntilIdle()

        assertFalse(parent.state.value.unlocked)
    }

    @Test
    fun `forgotten PIN - reset with the recovery code, which is then replaced`() = runTest(dispatcher) {
        val oldCode = setUpPin()

        parent.changePin(AuthMethod.RECOVERY_CODE, oldCode.toCharArray(), NEW_PIN.toCharArray(), NEW_PIN.toCharArray())
        advanceUntilIdle()

        assertEquals(ParentMessage.PinChanged, parent.state.value.message)
        val newCode = parent.state.value.recoveryCode!!.text()
        assertTrue(newCode != oldCode)
        assertTrue(security.authenticator.verifyPin(NEW_PIN.toCharArray()) is AuthResult.Success)
        assertTrue("old code works until the new one is confirmed", security.authenticator.verifyRecoveryCode(oldCode.toCharArray()) is AuthResult.Success)

        parent.acknowledgeRecoveryCode(); advanceUntilIdle()
        assertTrue(security.authenticator.verifyRecoveryCode(oldCode.toCharArray()) is AuthResult.Wrong)
        assertTrue(security.authenticator.verifyRecoveryCode(newCode.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `change PIN with the current PIN keeps the recovery code`() = runTest(dispatcher) {
        val code = setUpPin()

        parent.changePin(AuthMethod.PIN, PIN.toCharArray(), NEW_PIN.toCharArray(), NEW_PIN.toCharArray())
        advanceUntilIdle()

        assertEquals(ParentMessage.PinChanged, parent.state.value.message)
        assertNull(parent.state.value.recoveryCode)
        assertTrue(security.authenticator.verifyRecoveryCode(code.toCharArray()) is AuthResult.Success)
    }

    @Test
    fun `parent screen shows a recovery in progress`() = runTest(dispatcher) {
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 1, updatedAtMillis = 1))
        parent.refresh(); advanceUntilIdle()
        assertEquals(RecoveryPhase.IN_PROGRESS, parent.state.value.recoveryPhase)
    }

    @Test
    fun `recovery screen - wrong PIN changes nothing`() = runTest(dispatcher) {
        setUpPin()
        controller.suspended += GAME

        recovery.recover("000111".toCharArray()); advanceUntilIdle()

        assertTrue(recovery.state.value.result is RecoveryResult.NotAuthorized)
        assertTrue(recovery.state.value.isDeviceOwner)
        assertNull(recovery.state.value.phase)
        assertTrue(GAME in controller.suspended)
    }

    @Test
    fun `recovery screen - recovery code removes LifeLens without unlocking`() = runTest(dispatcher) {
        val code = setUpPin()
        controller.suspended += GAME
        db.auditLogDao().insert(com.lifelens.core.database.AuditLogEntity(timestampMillis = 1, action = "SUSPEND", packageName = GAME, outcome = "APPLIED", detail = null))
        assertFalse(security.sessions.isActive())

        recovery.setMethod(AuthMethod.RECOVERY_CODE)
        recovery.recover(code.toCharArray()); advanceUntilIdle()

        val state = recovery.state.value
        assertEquals(RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false), state.result)
        assertEquals(RecoveryPhase.COMPLETED, state.phase)
        assertFalse(state.isDeviceOwner)
        assertFalse(GAME in controller.suspended)
    }

    private companion object {
        const val PIN = "482916"
        const val NEW_PIN = "719305"
        const val GAME = "com.example.game"
    }
}
