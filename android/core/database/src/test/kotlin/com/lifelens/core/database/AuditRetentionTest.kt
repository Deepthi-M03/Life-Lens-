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

    // --- routine trimming --------------------------------------------------------------------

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
        val all = all()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), all.filter { it.timestampMillis < 100 }.map { it.timestampMillis }.sorted())
        // The 51 oldest routine entries went (50 over the limit, plus room for the new one).
        val routine = all.filter { it.action == "UNSUSPEND" }.map { it.packageName }
        assertEquals(AuditRetention.ROUTINE_LIMIT, routine.size)
        assertTrue("last" in routine)
        assertTrue("p51" in routine)
        assertTrue("p50" !in routine)
    }

    @Test
    fun `security and recovery entries are never deleted, however many there are`() = runTest {
        repeat(20_000) { dao.insertOnly(entry(ts = it.toLong(), action = "RECOVERY", outcome = "STARTED", detail = "PIN")) }
        repeat(AuditRetention.ROUTINE_LIMIT + 10) { dao.insertOnly(entry(ts = 1, action = "UNSUSPEND", outcome = "APPLIED", pkg = "a")) }

        dao.insert(entry(ts = 99_999, action = "HARDEN", outcome = "APPLIED", detail = "no_safe_boot"))

        assertEquals(20_000 + 1 + AuditRetention.ROUTINE_LIMIT, dao.count())
        assertEquals(20_000, all().count { it.outcome == "STARTED" })
    }

    @Test
    fun `the order entries were written decides what is kept, not the phone's clock`() = runTest {
        // Written first, but with a clock far in the future: still the oldest, so it goes first.
        dao.insertOnly(entry(ts = Long.MAX_VALUE / 2, action = "UNSUSPEND", outcome = "APPLIED", pkg = "future"))
        repeat(AuditRetention.ROUTINE_LIMIT - 1) { dao.insertOnly(entry(ts = 10, action = "UNSUSPEND", outcome = "APPLIED", pkg = "p$it")) }

        dao.insert(entry(ts = 11, action = "UNSUSPEND", outcome = "APPLIED", pkg = "new"))

        val packages = all().map { it.packageName }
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
        dao.insert(entry(ts = 200, action = "UNSUSPEND", outcome = "APPLIED", pkg = "noise"))

        val packages = all().mapNotNull { it.packageName }.toSet()
        assertTrue(packages.none { it in setOf("m1.suspended", "m1.reconciled", "m1.blocked") })
        assertTrue("a refused attempt is a security entry and stays", "m1.refused" in packages)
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
    fun `a log under the limit is left alone`() = runTest {
        dao.insert(entry(ts = 1, action = "SUSPEND", outcome = "APPLIED", pkg = "a"))
        dao.insert(entry(ts = 2, action = "RECOVERY", outcome = "STARTED"))
        assertEquals(2, dao.count())
        assertEquals(emptyList<SuspensionLedgerEntity>(), db.suspensionLedgerDao().all())
    }

    // --- repeated refusals ---------------------------------------------------------------------

    @Test
    fun `identical refusals in a row are counted on one entry with first and last time`() = runTest {
        val first = dao.insert(entry(ts = 10, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))
        val second = dao.insert(entry(ts = 20, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))
        val third = dao.insert(entry(ts = 30, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))

        assertEquals(first, second)
        assertEquals(first, third)
        val row = all().single()
        assertEquals(3, row.repeatCount)
        assertEquals(10L, row.timestampMillis)
        assertEquals(30L, row.lastTimestampMillis)
    }

    @Test
    fun `a flood of refused attempts stays a handful of rows and nothing is deleted`() = runTest {
        // Hours of tapping during a lockout, alternating PIN and recovery code, with the hourly
        // wrong guess the lockout still allows, plus locked switches tapped for two apps.
        var ts = 0L
        repeat(10_000) { i ->
            val detail = when {
                i % 500 == 0 -> "PIN: WRONG"
                i % 2 == 0 -> "PIN: LOCKED_OUT"
                else -> "RECOVERY_CODE: LOCKED_OUT"
            }
            dao.insert(entry(ts = ts++, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = detail))
            if (i % 100 == 0) dao.insert(entry(ts = ts++, action = "SUSPEND", outcome = "AUTH_REQUIRED", pkg = "app${i % 200 / 100}"))
        }

        val rows = all()
        assertEquals(5, rows.size)
        assertEquals(10_000 + 100, rows.sumOf { it.repeatCount })
        assertEquals(20, rows.single { it.detail == "PIN: WRONG" }.repeatCount)
    }

    @Test
    fun `a security entry that is not a refusal ends the run, so the order of events is kept`() = runTest {
        dao.insert(entry(ts = 1, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: WRONG"))
        dao.insert(entry(ts = 2, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: WRONG"))
        dao.insert(entry(ts = 3, action = "RECOVERY", outcome = "STARTED", detail = "PIN"))
        dao.insert(entry(ts = 4, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: WRONG"))

        assertEquals(
            listOf(Triple("NOT_AUTHORIZED", 1, 4L), Triple("STARTED", 1, 3L), Triple("NOT_AUTHORIZED", 2, 2L)),
            all().map { Triple(it.outcome, it.repeatCount, it.lastTimestampMillis) },
        )
    }

    @Test
    fun `routine entries in between do not end a run of refusals`() = runTest {
        dao.insert(entry(ts = 1, action = "UNSUSPEND", outcome = "AUTH_REQUIRED", pkg = "a"))
        dao.insert(entry(ts = 2, action = "RECONCILE", outcome = "APPLIED", pkg = "b"))
        dao.insert(entry(ts = 3, action = "UNSUSPEND", outcome = "AUTH_REQUIRED", pkg = "a"))

        assertEquals(2, dao.count())
        assertEquals(2, all().single { it.outcome == "AUTH_REQUIRED" }.repeatCount)
    }

    @Test
    fun `only identical refusals share a row`() = runTest {
        dao.insert(entry(ts = 1, action = "SUSPEND", outcome = "AUTH_REQUIRED", pkg = "a"))
        dao.insert(entry(ts = 2, action = "SUSPEND", outcome = "AUTH_REQUIRED", pkg = "b"))
        dao.insert(entry(ts = 3, action = "UNSUSPEND", outcome = "AUTH_REQUIRED", pkg = "a"))
        dao.insert(entry(ts = 4, action = "SUSPEND", outcome = "RECOVERY_IN_PROGRESS", pkg = "a"))
        dao.insert(entry(ts = 5, action = "HARDEN", outcome = "AUTH_REQUIRED"))
        dao.insert(entry(ts = 6, action = "HARDEN", outcome = "AUTH_REQUIRED", detail = "x"))
        assertEquals(6, dao.count())
        assertTrue(all().all { it.repeatCount == 1 })
    }

    @Test
    fun `entries that are not refusals are never counted together`() = runTest {
        repeat(3) { dao.insert(entry(ts = it.toLong(), action = "HARDEN", outcome = "APPLIED", detail = "no_safe_boot")) }
        repeat(3) { dao.insert(entry(ts = it.toLong(), action = "RECOVERY", outcome = "RESUMED", detail = "still restricted: 0")) }
        repeat(3) { dao.insert(entry(ts = it.toLong(), action = "SUSPEND", outcome = "FAILED", pkg = "a", detail = "x")) }
        assertEquals(9, dao.count())
    }

    @Test
    fun `the newest activity comes first, a repeated refusal by its latest attempt`() = runTest {
        dao.insert(entry(ts = 10, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))
        dao.insert(entry(ts = 20, action = "SUSPEND", outcome = "APPLIED", pkg = "a"))
        dao.insert(entry(ts = 30, action = "RECOVERY", outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))

        assertEquals(listOf("RECOVERY", "SUSPEND"), dao.observeRecent(10).first().map { it.action })
    }

    private suspend fun all(): List<AuditLogEntity> = dao.observeRecent(Int.MAX_VALUE).first()

    private suspend fun liftCandidates(): Set<String> =
        (db.suspensionLedgerDao().all().map { it.packageName } + dao.packagesWithActions(AuditRetention.LIFT_ACTIONS)).toSet()

    private fun entry(ts: Long, action: String, outcome: String, pkg: String? = null, detail: String? = null) =
        AuditLogEntity(timestampMillis = ts, action = action, packageName = pkg, outcome = outcome, detail = detail)
}
