package com.lifelens.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lifelens.core.common.time.Clock
import com.lifelens.core.database.AuditLogEntity
import com.lifelens.core.database.LifeLensDatabase
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.database.RecoveryStateEntity
import com.lifelens.core.database.SuspensionLedgerEntity
import com.lifelens.core.security.session.ParentSessionGate
import com.lifelens.device.policy.RejectionReason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PolicyRepositoryTest {

    private lateinit var db: LifeLensDatabase
    private lateinit var controller: FakeDeviceOwnerController
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: PolicyRepository

    /** The parent session as the repository sees it. Active by default; tests turn it off. */
    private var sessionActive = true

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LifeLensDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        controller = FakeDeviceOwnerController(installed = mutableSetOf(GAME, LAUNCHER), protected = setOf(LAUNCHER))
        repository = PolicyRepository(
            controller = controller,
            policyDao = db.appPolicyDao(),
            auditDao = db.auditLogDao(),
            ledgerDao = db.suspensionLedgerDao(),
            recoveryDao = db.recoveryStateDao(),
            sessionGate = ParentSessionGate { sessionActive },
            clock = Clock { 1_000L },
            lock = PolicyLock(),
            io = dispatcher,
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `applied suspension is stored and audited`() = runTest(dispatcher) {
        val result = repository.setRestricted(GAME, restricted = true)

        assertEquals(RestrictionResult.Applied, result)
        assertTrue(GAME in controller.suspended)
        assertEquals(setOf(GAME), repository.observeRestrictedPackages().first())
        // Newest first.
        assertEquals(listOf("BLOCK_UNINSTALL" to "APPLIED", "SUSPEND" to "APPLIED"), audit().map { it.action to it.outcome })
    }

    @Test
    fun `not device owner - policy is not stored, attempt is audited`() = runTest(dispatcher) {
        controller.deviceOwner = false

        val result = repository.setRestricted(GAME, restricted = true)

        assertEquals(RestrictionResult.NotDeviceOwner, result)
        assertEquals(emptySet<String>(), repository.observeRestrictedPackages().first())
        assertEquals("NOT_DEVICE_OWNER", audit().single().outcome)
    }

    @Test
    fun `protected package is rejected and not stored`() = runTest(dispatcher) {
        val result = repository.setRestricted(LAUNCHER, restricted = true)

        assertEquals(RestrictionResult.Rejected(RejectionReason.PROTECTED_PACKAGE), result)
        assertFalse(LAUNCHER in controller.suspended)
        assertEquals(emptySet<String>(), repository.observeRestrictedPackages().first())
        assertEquals("PROTECTED_PACKAGE", audit().single().detail)
    }

    @Test
    fun `os failure is reported, not hidden`() = runTest(dispatcher) {
        controller.throwOnSuspend = SecurityException("boom")

        val result = repository.setRestricted(GAME, restricted = true)

        assertTrue(result is RestrictionResult.Failed)
        assertEquals(emptySet<String>(), repository.observeRestrictedPackages().first())
        assertEquals("FAILED", audit().single().outcome)
    }

    @Test
    fun `unrestrict clears the policy`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        val result = repository.setRestricted(GAME, restricted = false)

        assertEquals(RestrictionResult.Applied, result)
        assertFalse(GAME in controller.suspended)
        assertEquals(emptySet<String>(), repository.observeRestrictedPackages().first())
    }

    @Test
    fun `reconcile re-applies a suspension the OS lost`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        controller.suspended.clear() // suspension removed outside LifeLens

        val report = repository.reconcile()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 1, failed = 0), report)
        assertTrue(GAME in controller.suspended)
    }

    @Test
    fun `reconcile skips an uninstalled restricted app without auditing a failure`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        controller.installed -= GAME
        controller.suspended -= GAME

        val report = repository.reconcile()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 0, failed = 0, notInstalled = 1), report)
        assertEquals(listOf("BLOCK_UNINSTALL" to "APPLIED", "SUSPEND" to "APPLIED"), audit().map { it.action to it.outcome })
        // Policy kept so the restriction returns if the app is reinstalled.
        assertEquals(setOf(GAME), repository.observeRestrictedPackages().first())
    }

    @Test
    fun `reconcile does nothing when not device owner`() = runTest(dispatcher) {
        controller.deviceOwner = false
        assertEquals(ReconcileReport.NotDeviceOwner, repository.reconcile())
    }

    // --- Milestone 2: authentication at the policy boundary ----------------------------------

    @Test
    fun `no parent session - nothing reaches the OS, nothing is stored, the attempt is audited`() = runTest(dispatcher) {
        sessionActive = false

        assertEquals(RestrictionResult.AuthRequired, repository.setRestricted(GAME, restricted = true))

        assertEquals(emptyList<Any>(), controller.calls)
        assertFalse(GAME in controller.suspended)
        assertEquals(emptySet<String>(), repository.observeRestrictedPackages().first())
        assertEquals(emptyList<SuspensionLedgerEntity>(), db.suspensionLedgerDao().all())
        assertEquals(listOf("SUSPEND" to "AUTH_REQUIRED"), audit().map { it.action to it.outcome })
    }

    @Test
    fun `no parent session - lifting a restriction is refused too`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        sessionActive = false
        controller.calls.clear()

        assertEquals(RestrictionResult.AuthRequired, repository.setRestricted(GAME, restricted = false))

        assertEquals(emptyList<Any>(), controller.calls)
        assertTrue(GAME in controller.suspended)
        assertEquals(setOf(GAME), repository.observeRestrictedPackages().first())
    }

    @Test
    fun `a session that ends is honoured on the very next call`() = runTest(dispatcher) {
        assertEquals(RestrictionResult.Applied, repository.setRestricted(GAME, restricted = true))
        sessionActive = false
        assertEquals(RestrictionResult.AuthRequired, repository.setRestricted(GAME, restricted = false))
    }

    @Test
    fun `ledger is written before the OS call, so a crash inside the call still leaves a record`() = runTest(dispatcher) {
        controller.crashInsideCall = IllegalStateException("process killed")

        try {
            repository.setRestricted(GAME, restricted = true)
        } catch (e: IllegalStateException) {
            // expected: the "process" died inside the OS call
        }

        assertEquals(listOf(GAME), db.suspensionLedgerDao().all().map { it.packageName })
        assertEquals(listOf(listOf(GAME) to true), controller.calls)
    }

    @Test
    fun `failed and rejected suspensions are still in the ledger, lifting adds nothing`() = runTest(dispatcher) {
        repository.setRestricted(LAUNCHER, restricted = true) // protected → rejected
        controller.throwOnSuspend = SecurityException("boom")
        repository.setRestricted(GAME, restricted = true) // failed
        controller.throwOnSuspend = null
        repository.setRestricted("com.example.other", restricted = false) // unsuspend: no ledger entry

        assertEquals(listOf(GAME, LAUNCHER), db.suspensionLedgerDao().all().map { it.packageName })
    }

    @Test
    fun `startup reconcile needs no session (M1 behaviour kept)`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        sessionActive = false
        controller.suspended.clear()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 1, failed = 0), repository.reconcile())
        assertTrue(GAME in controller.suspended)
    }

    @Test
    fun `reconcile records what it re-suspends in the ledger`() = runTest(dispatcher) {
        db.appPolicyDao().upsert(com.lifelens.core.database.AppPolicyEntity(GAME, restricted = true, updatedAtMillis = 1))

        repository.reconcile()

        assertEquals(listOf(GAME), db.suspensionLedgerDao().all().map { it.packageName })
    }

    @Test
    fun `during recovery nothing is suspended or re-suspended`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 1, updatedAtMillis = 1))
        controller.suspended.clear()
        controller.calls.clear()

        assertEquals(ReconcileReport.RecoveryInProgress, repository.reconcile())
        assertEquals(RestrictionResult.RecoveryInProgress, repository.setRestricted("com.example.game", restricted = true))

        assertEquals(emptyList<Any>(), controller.calls)
        assertFalse(GAME in controller.suspended)
        assertEquals("RECOVERY_IN_PROGRESS", audit().first().outcome)
    }

    @Test
    fun `a completed recovery does not block reconcile`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.COMPLETED, startedAtMillis = 1, updatedAtMillis = 2))
        controller.suspended.clear()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 1, failed = 0), repository.reconcile())
    }

    // --- Uninstall blocking (M3 stage 2) ---

    @Test
    fun `restricting also blocks uninstalling, lifting the restriction lifts the block`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        assertTrue(GAME in controller.uninstallBlocked)
        assertEquals(listOf(GAME to true), controller.blockCalls)

        repository.setRestricted(GAME, restricted = false)

        assertFalse(GAME in controller.uninstallBlocked)
        assertEquals(listOf(GAME to true, GAME to false), controller.blockCalls)
        assertEquals("UNBLOCK_UNINSTALL" to "APPLIED", audit().first().let { it.action to it.outcome })
    }

    @Test
    fun `the block is applied only after the suspension, and never for a refused app`() = runTest(dispatcher) {
        repository.setRestricted(LAUNCHER, restricted = true) // protected: refused
        controller.throwOnSuspend = SecurityException("boom")
        repository.setRestricted(GAME, restricted = true) // OS failure

        assertEquals(emptyList<Pair<String, Boolean>>(), controller.blockCalls)
        assertEquals(emptySet<String>(), controller.uninstallBlocked)
    }

    @Test
    fun `a failed block leaves the suspension in place, is audited, and reconcile retries it`() = runTest(dispatcher) {
        controller.refuseBlockChange = setOf(GAME)

        assertEquals(RestrictionResult.Applied, repository.setRestricted(GAME, restricted = true))
        assertTrue(GAME in controller.suspended)
        assertFalse(GAME in controller.uninstallBlocked)
        val failure = audit().first()
        assertEquals("BLOCK_UNINSTALL" to "FAILED", failure.action to failure.outcome)
        assertEquals("FAILED: refused by fake", failure.detail)

        controller.refuseBlockChange = emptySet()
        val report = repository.reconcile()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 0, failed = 0, uninstallBlocksApplied = 1), report)
        assertTrue(GAME in controller.uninstallBlocked)
        assertEquals("uninstall block", audit().first().detail)
    }

    @Test
    fun `reconcile adds the block to a restriction made before blocking existed`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        controller.uninstallBlocked.clear() // as after an upgrade from M2

        val report = repository.reconcile()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 0, failed = 0, uninstallBlocksApplied = 1), report)
        assertTrue(GAME in controller.uninstallBlocked)
    }

    @Test
    fun `a reinstalled restricted app is suspended and blocked again by reconcile`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        // Uninstalled (only possible without the block) and reinstalled: Android forgets both.
        controller.installed -= GAME
        controller.suspended -= GAME
        controller.uninstallBlocked -= GAME
        controller.installed += GAME

        val report = repository.reconcile()

        assertEquals(ReconcileReport.Done(checked = 1, reapplied = 1, failed = 0, uninstallBlocksApplied = 1), report)
        assertTrue(GAME in controller.suspended)
        assertTrue(GAME in controller.uninstallBlocked)
    }

    @Test
    fun `reconcile leaves blocks alone while recovery is in progress`() = runTest(dispatcher) {
        repository.setRestricted(GAME, restricted = true)
        controller.uninstallBlocked.clear()
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 1, updatedAtMillis = 1, detail = null))
        val callsBefore = controller.blockCalls.size

        assertEquals(ReconcileReport.RecoveryInProgress, repository.reconcile())
        assertEquals(callsBefore, controller.blockCalls.size)
    }

    private suspend fun audit(): List<AuditLogEntity> = db.auditLogDao().observeRecent(100).first()

    private companion object {
        const val GAME = "com.example.game"
        const val LAUNCHER = "com.example.launcher"
    }
}
