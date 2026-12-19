package com.lifelens.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lifelens.app.testing.JvmSealer
import com.lifelens.core.common.time.Clock
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.database.AppPolicyEntity
import com.lifelens.core.database.AuditLogEntity
import com.lifelens.core.database.LifeLensDatabase
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.database.RecoveryStateEntity
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.core.security.auth.ConfirmCodeResult
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.auth.ParentSecurity
import com.lifelens.core.security.auth.SetPinResult
import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.UninstallBlockState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Recovery against the REAL authenticator (PBKDF2, attempt limits, sessions) from :core:security
 * and a real Room database, with only the OS faked. Real Device Owner removal is not covered
 * here; it needs an emulator run.
 */
@RunWith(RobolectricTestRunner::class)
class RecoveryCoordinatorTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private lateinit var db: LifeLensDatabase
    private lateinit var controller: FakeDeviceOwnerController
    private lateinit var sealer: JvmSealer
    private lateinit var security: ParentSecurity
    private lateinit var repository: PolicyRepository
    private lateinit var recovery: RecoveryCoordinator
    private lateinit var recoveryCode: CharArray
    private var elapsed = 10_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LifeLensDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        controller = FakeDeviceOwnerController(installed = mutableSetOf(GAME, VIDEO, OLD_M1))
        sealer = JvmSealer()
        security = ParentSecurity.create(tmp.newFolder("auth"), sealer, ElapsedClock { elapsed }) { 1 }
        val setUp = security.authenticator.setUp(PIN.toCharArray()) as SetPinResult.Done
        recoveryCode = setUp.recoveryCode!!.text().toCharArray()
        assertEquals(ConfirmCodeResult.Active, security.authenticator.confirmRecoveryCode(setUp.recoveryCode!!))

        val lock = PolicyLock()
        repository = PolicyRepository(
            controller, db.appPolicyDao(), db.auditLogDao(), db.suspensionLedgerDao(), db.recoveryStateDao(),
            security.sessions, Clock { 1_000L }, lock, dispatcher,
        )
        recovery = RecoveryCoordinator(
            controller, security.authenticator, security.sessions, db.appPolicyDao(), db.auditLogDao(),
            db.suspensionLedgerDao(), db.recoveryStateDao(), Clock { 2_000L }, ElapsedClock { elapsed }, lock, dispatcher,
        )
    }

    @After
    fun tearDown() = db.close()

    /** Restricts apps the normal way: unlock with the PIN, then set restrictions, then lock. */
    private suspend fun restrict(vararg packages: String) {
        assertTrue(security.authenticator.unlock(PIN.toCharArray()) is AuthResult.Success)
        packages.forEach { assertEquals(RestrictionResult.Applied, repository.setRestricted(it, restricted = true)) }
        security.sessions.lock()
    }

    @Test
    fun `wrong PIN - nothing changes and Device Owner is kept`() = runTest(dispatcher) {
        restrict(GAME)

        val result = recovery.recover(AuthMethod.PIN, "000111".toCharArray())

        assertTrue(result is RecoveryResult.NotAuthorized && result.auth is AuthResult.Wrong)
        assertTrue(GAME in controller.suspended)
        assertTrue(controller.deviceOwner)
        assertEquals(0, controller.ownerRemovalCalls)
        assertEquals(null, db.recoveryStateDao().get())
        assertEquals(RecoveryCoordinator.OUTCOME_NOT_AUTHORIZED, audit().first().outcome)
        // A fixed label, not a class name (R8 renames classes in release builds).
        assertEquals("PIN: WRONG", audit().first().detail)
    }

    @Test
    fun `PIN - lifts every restriction, then removes Device Owner`() = runTest(dispatcher) {
        restrict(GAME, VIDEO)
        assertFalse("recovery must not need a parent session", security.sessions.isActive())

        val result = recovery.recover(AuthMethod.PIN, PIN.toCharArray())

        assertEquals(RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false), result)
        assertEquals(emptySet<String>(), controller.suspended)
        assertFalse(controller.deviceOwner)
        assertEquals(RecoveryPhase.COMPLETED, db.recoveryStateDao().get()?.phase)
        assertEquals(emptyList<Any>(), db.suspensionLedgerDao().all())
        assertEquals(emptyList<Any>(), db.appPolicyDao().restricted())
        // Lifting happened before removal: the last setSuspended call was the unsuspend.
        assertEquals(false, controller.calls.last().second)
        assertEquals(
            listOf(RecoveryCoordinator.OUTCOME_STARTED, RecoveryCoordinator.OUTCOME_COMPLETED),
            audit().filter { it.action == RecoveryCoordinator.ACTION_RECOVERY }.map { it.outcome }.reversed(),
        )
    }

    @Test
    fun `recovery code works when the PIN's Keystore key is lost`() = runTest(dispatcher) {
        restrict(GAME)
        sealer.loseKey()
        assertTrue(security.authenticator.verifyPin(PIN.toCharArray()) is AuthResult.Unavailable)

        val result = recovery.recover(AuthMethod.RECOVERY_CODE, recoveryCode)

        assertEquals(RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false), result)
        assertFalse(GAME in controller.suspended)
        assertFalse(controller.deviceOwner)
    }

    @Test
    fun `recovery code works while the PIN is locked out`() = runTest(dispatcher) {
        restrict(GAME)
        repeat(6) { security.authenticator.verifyPin("000111".toCharArray()) }
        assertTrue(security.authenticator.verifyPin(PIN.toCharArray()) is AuthResult.LockedOut)

        assertEquals(RecoveryResult.Completed(false), recovery.recover(AuthMethod.RECOVERY_CODE, recoveryCode))
    }

    @Test
    fun `the secret is zeroed after use`() = runTest(dispatcher) {
        val secret = PIN.toCharArray()
        recovery.recover(AuthMethod.PIN, secret)
        assertTrue(secret.all { it == '\u0000' })
    }

    @Test
    fun `M1 suspensions made before the ledger existed are lifted too`() = runTest(dispatcher) {
        // M1 left: the OS suspension, a stored policy row and an audit entry, but no ledger row.
        controller.suspended += OLD_M1
        db.appPolicyDao().upsert(AppPolicyEntity(OLD_M1, restricted = true, updatedAtMillis = 1))
        db.auditLogDao().insert(AuditLogEntity(timestampMillis = 1, action = "SUSPEND", packageName = OLD_M1, outcome = "APPLIED", detail = null))
        // ...and one known only from the audit log (policy row already cleared).
        controller.suspended += VIDEO
        db.auditLogDao().insert(AuditLogEntity(timestampMillis = 1, action = "RECONCILE", packageName = VIDEO, outcome = "APPLIED", detail = null))

        assertEquals(RecoveryResult.Completed(false), recovery.recover(AuthMethod.PIN, PIN.toCharArray()))
        assertEquals(emptySet<String>(), controller.suspended)
    }

    @Test
    fun `an app that stays suspended keeps Device Owner, blocks new restrictions, and a retry finishes`() = runTest(dispatcher) {
        restrict(GAME, VIDEO)
        controller.systemRefuses = setOf(VIDEO)

        val first = recovery.recover(AuthMethod.PIN, PIN.toCharArray())

        assertEquals(RecoveryResult.AppsStillRestricted(setOf(VIDEO)), first)
        assertTrue(controller.deviceOwner)
        assertEquals(0, controller.ownerRemovalCalls)
        assertFalse(GAME in controller.suspended)
        assertEquals(RecoveryPhase.IN_PROGRESS, db.recoveryStateDao().get()?.phase)
        // While recovery is in progress, a parent session cannot restrict anything and reconcile is idle.
        assertTrue(security.authenticator.unlock(PIN.toCharArray()) is AuthResult.Success)
        assertEquals(RestrictionResult.RecoveryInProgress, repository.setRestricted(GAME, restricted = true))
        assertEquals(ReconcileReport.RecoveryInProgress, repository.reconcile())
        assertFalse(GAME in controller.suspended)

        controller.systemRefuses = emptySet()
        assertEquals(RecoveryResult.Completed(false), recovery.recover(AuthMethod.PIN, PIN.toCharArray()))
        assertEquals(emptySet<String>(), controller.suspended)
        assertFalse(controller.deviceOwner)
    }

    @Test
    fun `if Android refuses to remove Device Owner, recovery stays in progress and can be retried`() = runTest(dispatcher) {
        restrict(GAME)
        controller.refuseOwnerRemoval = "simulated refusal"

        assertEquals(RecoveryResult.DeviceOwnerKept("simulated refusal"), recovery.recover(AuthMethod.PIN, PIN.toCharArray()))
        assertFalse(GAME in controller.suspended)
        assertTrue(controller.deviceOwner)
        assertEquals(RecoveryPhase.IN_PROGRESS, db.recoveryStateDao().get()?.phase)

        controller.refuseOwnerRemoval = null
        assertEquals(RecoveryResult.Completed(false), recovery.recover(AuthMethod.PIN, PIN.toCharArray()))
    }

    @Test
    fun `not set up - refused`() = runTest(dispatcher) {
        val fresh = ParentSecurity.create(tmp.newFolder("fresh"), JvmSealer(), ElapsedClock { elapsed }) { 1 }
        val coordinator = RecoveryCoordinator(
            controller, fresh.authenticator, fresh.sessions, db.appPolicyDao(), db.auditLogDao(),
            db.suspensionLedgerDao(), db.recoveryStateDao(), Clock { 2_000L }, ElapsedClock { elapsed }, PolicyLock(), dispatcher,
        )

        val result = coordinator.recover(AuthMethod.PIN, PIN.toCharArray())

        assertEquals(RecoveryResult.NotAuthorized(AuthResult.NotSetUp), result)
        assertTrue(controller.deviceOwner)
    }

    @Test
    fun `restart during recovery - restrictions are lifted again, Device Owner is never removed without a secret`() = runTest(dispatcher) {
        restrict(GAME)
        // Simulates a crash right after recovery started: marker written, app still suspended.
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 1, updatedAtMillis = 1))

        assertEquals(RecoveryResume.AppsLifted(emptySet()), recovery.resumeAfterRestart())

        assertFalse(GAME in controller.suspended)
        assertFalse(GAME in controller.uninstallBlocked)
        assertTrue(controller.deviceOwner)
        assertEquals(0, controller.ownerRemovalCalls)
        assertEquals(RecoveryPhase.IN_PROGRESS, db.recoveryStateDao().get()?.phase)
    }

    @Test
    fun `restart after Device Owner was already removed - recorded as completed`() = runTest(dispatcher) {
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 1, updatedAtMillis = 1))
        controller.deviceOwner = false

        assertEquals(RecoveryResume.MarkedCompleted, recovery.resumeAfterRestart())
        assertEquals(RecoveryPhase.COMPLETED, db.recoveryStateDao().get()?.phase)
    }

    @Test
    fun `normal restart - resume does nothing`() = runTest(dispatcher) {
        restrict(GAME)
        controller.calls.clear()

        assertEquals(RecoveryResume.NothingToResume, recovery.resumeAfterRestart())
        assertEquals(emptyList<Any>(), controller.calls)
        assertTrue(GAME in controller.suspended)
    }

    // --- Uninstall blocks (M3 stage 2) ---

    @Test
    fun `uninstall blocks are lifted before Device Owner is removed`() = runTest(dispatcher) {
        restrict(GAME, VIDEO)
        assertEquals(setOf(GAME, VIDEO), controller.uninstallBlocked)

        val result = recovery.recover(AuthMethod.PIN, PIN.toCharArray())

        assertEquals(RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false), result)
        assertEquals(emptySet<String>(), controller.uninstallBlocked)
        // Every unblock happened while LifeLens was still Device Owner (the fake refuses otherwise).
        assertTrue(controller.blockCalls.containsAll(listOf(GAME to false, VIDEO to false)))
    }

    @Test
    fun `a block that can't be lifted keeps Device Owner, and a retry finishes`() = runTest(dispatcher) {
        restrict(GAME)
        controller.refuseBlockChange = setOf(GAME)

        val first = recovery.recover(AuthMethod.PIN, PIN.toCharArray())

        assertEquals(RecoveryResult.AppsStillRestricted(setOf(GAME)), first)
        assertFalse(GAME in controller.suspended) // the suspension was still lifted
        assertTrue(GAME in controller.uninstallBlocked)
        assertTrue(controller.deviceOwner)
        assertEquals(0, controller.ownerRemovalCalls)
        assertEquals(RecoveryPhase.IN_PROGRESS, db.recoveryStateDao().get()?.phase)

        controller.refuseBlockChange = emptySet()
        assertEquals(RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false), recovery.recover(AuthMethod.PIN, PIN.toCharArray()))
        assertEquals(emptySet<String>(), controller.uninstallBlocked)
    }

    @Test
    fun `a restricted app that was uninstalled does not hold up recovery`() = runTest(dispatcher) {
        restrict(GAME, VIDEO)
        controller.installed -= GAME
        controller.suspended -= GAME

        val result = recovery.recover(AuthMethod.RECOVERY_CODE, recoveryCode.copyOf())

        assertEquals(RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false), result)
        assertFalse(VIDEO in controller.uninstallBlocked)
    }

    @Test
    fun `an unreadable block state is treated as still blocked`() = runTest(dispatcher) {
        restrict(GAME)
        val unreadable = object : DeviceOwnerController by controller {
            override fun uninstallBlockState(packageName: String) = UninstallBlockState.Unknown("test")
        }
        val strict = RecoveryCoordinator(
            unreadable, security.authenticator, security.sessions, db.appPolicyDao(), db.auditLogDao(),
            db.suspensionLedgerDao(), db.recoveryStateDao(), Clock { 2_000L }, ElapsedClock { elapsed }, PolicyLock(), dispatcher,
        )

        assertEquals(RecoveryResult.AppsStillRestricted(setOf(GAME)), strict.recover(AuthMethod.PIN, PIN.toCharArray()))
        assertTrue(controller.deviceOwner)
        assertEquals(0, controller.ownerRemovalCalls)
    }

    private suspend fun audit(): List<AuditLogEntity> = db.auditLogDao().observeRecent(100).first()

    private companion object {
        const val PIN = "482916"
        const val GAME = "com.example.game"
        const val VIDEO = "com.example.video"
        const val OLD_M1 = "com.example.oldm1"
    }
}
