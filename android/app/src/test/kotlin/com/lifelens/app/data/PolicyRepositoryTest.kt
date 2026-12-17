package com.lifelens.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.lifelens.core.common.time.Clock
import com.lifelens.core.database.AuditLogEntity
import com.lifelens.core.database.LifeLensDatabase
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

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LifeLensDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        controller = FakeDeviceOwnerController(installed = mutableSetOf(GAME, LAUNCHER), protected = setOf(LAUNCHER))
        repository = PolicyRepository(controller, db.appPolicyDao(), db.auditLogDao(), Clock { 1_000L }, dispatcher)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `applied suspension is stored and audited`() = runTest(dispatcher) {
        val result = repository.setRestricted(GAME, restricted = true)

        assertEquals(RestrictionResult.Applied, result)
        assertTrue(GAME in controller.suspended)
        assertEquals(setOf(GAME), repository.observeRestrictedPackages().first())
        assertEquals(listOf("SUSPEND" to "APPLIED"), audit().map { it.action to it.outcome })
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
        assertEquals(listOf("SUSPEND" to "APPLIED"), audit().map { it.action to it.outcome })
        // Policy kept so the restriction returns if the app is reinstalled.
        assertEquals(setOf(GAME), repository.observeRestrictedPackages().first())
    }

    @Test
    fun `reconcile does nothing when not device owner`() = runTest(dispatcher) {
        controller.deviceOwner = false
        assertEquals(ReconcileReport.NotDeviceOwner, repository.reconcile())
    }

    private suspend fun audit(): List<AuditLogEntity> = db.auditLogDao().observeRecent(100).first()

    private companion object {
        const val GAME = "com.example.game"
        const val LAUNCHER = "com.example.launcher"
    }
}
