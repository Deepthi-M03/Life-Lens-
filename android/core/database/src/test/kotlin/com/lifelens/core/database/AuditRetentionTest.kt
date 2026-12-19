package com.lifelens.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AuditRetentionTest {

    private lateinit var db: LifeLensDatabase
    private val dao get() = db.auditLogDao()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LifeLensDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `routine entries are trimmed to the newest, security and recovery entries are untouched`() = runTest {
        // The oldest entries are security and recovery ones; routine noise comes after them.
        dao.insertOnly(entry(ts = 1, action = "RECOVERY", outcome = "NOT_AUTHORIZED"))
        dao.insertOnly(entry(ts = 2, action = "HARDEN", outcome = "APPLIED"))
        dao.insertOnly(entry(ts = 3, action = "UNHARDEN", outcome = "APPLIED"))
        dao.insertOnly(entry(ts = 4, action = "SUSPEND", outcome = "AUTH_REQUIRED", pkg = "x"))
        dao.insertOnly(entry(ts = 5, action = "SUSPEND", outcome = "RECOVERY_IN_PROGRESS", pkg = "x"))
        repeat(AuditRetention.ROUTINE_LIMIT + 50) { dao.insertOnly(entry(ts = 100L + it, action = "UNSUSPEND", outcome = "APPLIED", pkg = "p$it")) }

        dao.insert(entry(ts = 5000, action = "UNSUSPEND", outcome = "APPLIED", pkg = "last"))

        assertEquals(AuditRetention.ROUTINE_LIMIT + 5, dao.count())
        val all = dao.observeRecent(Int.MAX_VALUE).first()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), all.filter { it.timestampMillis < 100 }.map { it.timestampMillis }.sorted())
        // The 51 oldest routine entries went (50 over the limit, plus room for the new one).
        val routine = all.filter { it.action == "UNSUSPEND" }.map { it.packageName }
        assertEquals(AuditRetention.ROUTINE_LIMIT, routine.size)
        assertTrue("last" in routine)
        assertTrue("p51" in routine)
        assertTrue("p50" !in routine)
    }

    @Test
    fun `security and recovery entries have their own, larger limit`() = runTest {
        repeat(AuditRetention.KEPT_LIMIT + 10) { dao.insertOnly(entry(ts = it.toLong(), action = "RECOVERY", outcome = "NOT_AUTHORIZED")) }
        dao.insertOnly(entry(ts = 1, action = "UNSUSPEND", outcome = "APPLIED", pkg = "a"))

        dao.insert(entry(ts = 99_999, action = "RECOVERY", outcome = "COMPLETED"))

        assertEquals(AuditRetention.KEPT_LIMIT + 1, dao.count())
        val all = dao.observeRecent(Int.MAX_VALUE).first()
        assertTrue(all.any { it.outcome == "COMPLETED" })
        assertTrue("an older routine entry is not pushed out by security entries", all.any { it.packageName == "a" })
        assertEquals(10L + 1, all.filter { it.outcome == "NOT_AUTHORIZED" }.minOf { it.timestampMillis })
    }

    @Test
    fun `the order entries were written decides what is kept, not the phone's clock`() = runTest {
        // Written first, but with a clock far in the future: still the oldest, so it goes first.
        dao.insertOnly(entry(ts = Long.MAX_VALUE / 2, action = "UNSUSPEND", outcome = "APPLIED", pkg = "future"))
        repeat(AuditRetention.ROUTINE_LIMIT - 1) { dao.insertOnly(entry(ts = 10, action = "UNSUSPEND", outcome = "APPLIED", pkg = "p$it")) }

        dao.insert(entry(ts = 11, action = "UNSUSPEND", outcome = "APPLIED", pkg = "new"))

        val packages = dao.observeRecent(Int.MAX_VALUE).first().map { it.packageName }
        assertTrue("future" !in packages)
        assertTrue("new" in packages)
    }

    @Test
    fun `trimming never shrinks the set of apps recovery lifts`() = runTest {
        // Apps only the old audit entries know about (as after Milestone 1, before the ledger).
        dao.insertOnly(entry(ts = 1, action = "SUSPEND", outcome = "APPLIED", pkg = "m1.suspended"))
        dao.insertOnly(entry(ts = 2, action = "RECONCILE", outcome = "FAILED", pkg = "m1.reconciled"))
        dao.insertOnly(entry(ts = 3, action = "BLOCK_UNINSTALL", outcome = "APPLIED", pkg = "m1.blocked"))
        dao.insertOnly(entry(ts = 4, action = "SUSPEND", outcome = "AUTH_REQUIRED", pkg = "m1.refused"))
        dao.insertOnly(entry(ts = 5, action = "UNSUSPEND", outcome = "APPLIED", pkg = "m1.unsuspended"))
        db.suspensionLedgerDao().recordAttempt("ledger.app", nowMillis = 7)
        val before = liftCandidates()
        assertEquals(setOf("m1.suspended", "m1.reconciled", "m1.blocked", "m1.refused", "ledger.app"), before)

        repeat(AuditRetention.ROUTINE_LIMIT) { dao.insertOnly(entry(ts = 100, action = "UNSUSPEND", outcome = "APPLIED", pkg = "noise")) }
        repeat(AuditRetention.KEPT_LIMIT) { dao.insertOnly(entry(ts = 100, action = "RECOVERY", outcome = "NOT_AUTHORIZED")) }
        dao.insert(entry(ts = 200, action = "RECOVERY", outcome = "NOT_AUTHORIZED"))

        assertTrue(dao.observeRecent(Int.MAX_VALUE).first().none { it.packageName?.startsWith("m1.") == true })
        assertEquals(before, liftCandidates())
        // The first-attempt time comes from the trimmed entry; existing ledger rows are untouched.
        val ledger = db.suspensionLedgerDao().all().associateBy { it.packageName }
        assertEquals(SuspensionLedgerEntity("m1.suspended", 1, 1), ledger["m1.suspended"])
        assertEquals(SuspensionLedgerEntity("ledger.app", 7, 7), ledger["ledger.app"])
    }

    @Test
    fun `after recovery has completed, trimmed apps are not added back to the ledger`() = runTest {
        dao.insertOnly(entry(ts = 1, action = "SUSPEND", outcome = "APPLIED", pkg = "old"))
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.COMPLETED, startedAtMillis = 2, updatedAtMillis = 3))
        repeat(AuditRetention.ROUTINE_LIMIT) { dao.insertOnly(entry(ts = 100, action = "UNSUSPEND", outcome = "APPLIED", pkg = "noise")) }

        dao.insert(entry(ts = 200, action = "UNSUSPEND", outcome = "APPLIED", pkg = "noise"))

        assertEquals(emptyList<SuspensionLedgerEntity>(), db.suspensionLedgerDao().all())
    }

    @Test
    fun `a log under the limits is left alone`() = runTest {
        dao.insert(entry(ts = 1, action = "SUSPEND", outcome = "APPLIED", pkg = "a"))
        dao.insert(entry(ts = 2, action = "RECOVERY", outcome = "STARTED"))
        assertEquals(2, dao.count())
        assertEquals(emptyList<SuspensionLedgerEntity>(), db.suspensionLedgerDao().all())
    }

    private suspend fun liftCandidates(): Set<String> =
        (db.suspensionLedgerDao().all().map { it.packageName } + dao.packagesWithActions(AuditRetention.LIFT_ACTIONS)).toSet()

    private fun entry(ts: Long, action: String, outcome: String, pkg: String? = null) =
        AuditLogEntity(timestampMillis = ts, action = action, packageName = pkg, outcome = outcome, detail = null)
}
