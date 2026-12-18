package com.lifelens.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {

    private lateinit var db: LifeLensDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            LifeLensDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `upsert replaces the policy for the same package`() = runTest {
        val dao = db.appPolicyDao()
        assertNull(dao.get("com.example.a"))

        dao.upsert(AppPolicyEntity("com.example.a", restricted = true, updatedAtMillis = 1))
        dao.upsert(AppPolicyEntity("com.example.a", restricted = false, updatedAtMillis = 2))

        assertEquals(AppPolicyEntity("com.example.a", restricted = false, updatedAtMillis = 2), dao.get("com.example.a"))
        assertEquals(emptyList<AppPolicyEntity>(), dao.restricted())
    }

    @Test
    fun `restricted returns only restricted packages`() = runTest {
        val dao = db.appPolicyDao()
        dao.upsert(AppPolicyEntity("com.example.a", restricted = true, updatedAtMillis = 1))
        dao.upsert(AppPolicyEntity("com.example.b", restricted = false, updatedAtMillis = 1))

        assertEquals(listOf("com.example.a"), dao.restricted().map { it.packageName })
    }

    @Test
    fun `ledger keeps the first attempt time and updates the last`() = runTest {
        val dao = db.suspensionLedgerDao()
        dao.recordAttempt("com.example.a", nowMillis = 10)
        dao.recordAttempt("com.example.a", nowMillis = 25)
        dao.recordAttempt("com.example.b", nowMillis = 30)

        assertEquals(
            listOf(SuspensionLedgerEntity("com.example.a", 10, 25), SuspensionLedgerEntity("com.example.b", 30, 30)),
            dao.all(),
        )
        dao.clear()
        assertEquals(emptyList<SuspensionLedgerEntity>(), dao.all())
    }

    @Test
    fun `recovery state is a single row that can be observed`() = runTest {
        val dao = db.recoveryStateDao()
        dao.observe().test {
            assertNull(awaitItem())

            dao.upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 5, updatedAtMillis = 5))
            assertEquals(RecoveryPhase.IN_PROGRESS, awaitItem()?.phase)

            dao.upsert(RecoveryStateEntity(phase = RecoveryPhase.COMPLETED, startedAtMillis = 5, updatedAtMillis = 9, detail = "done"))
            assertEquals(RecoveryStateEntity(0, RecoveryPhase.COMPLETED, 5, 9, "done"), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        val count = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM recovery_state").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count)
    }

    @Test
    fun `recovery phase is stored by name and an unknown name fails loudly`() = runTest {
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.COMPLETED, startedAtMillis = 1, updatedAtMillis = 1))
        val stored = db.openHelper.readableDatabase.query("SELECT phase FROM recovery_state").use { it.moveToFirst(); it.getString(0) }
        assertEquals("COMPLETED", stored)

        db.openHelper.writableDatabase.execSQL("UPDATE recovery_state SET phase = 'SOMETHING_ELSE'")
        try {
            db.recoveryStateDao().get()
            org.junit.Assert.fail("expected an unknown phase to be rejected")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `clearAllRestrictions lifts every restriction and keeps age rules`() = runTest {
        val dao = db.appPolicyDao()
        dao.upsert(AppPolicyEntity("com.example.a", restricted = true, minimumAgeGroup = "TEEN", updatedAtMillis = 1))
        dao.upsert(AppPolicyEntity("com.example.b", restricted = true, updatedAtMillis = 1))
        dao.upsert(AppPolicyEntity("com.example.c", restricted = false, updatedAtMillis = 1))

        assertEquals(2, dao.clearAllRestrictions(nowMillis = 50))

        assertEquals(emptyList<AppPolicyEntity>(), dao.restricted())
        assertEquals(AppPolicyEntity("com.example.a", restricted = false, minimumAgeGroup = "TEEN", updatedAtMillis = 50), dao.get("com.example.a"))
        assertEquals(1L, dao.get("com.example.c")!!.updatedAtMillis)
    }

    @Test
    fun `audit log is newest first and limited`() = runTest {
        val dao = db.auditLogDao()
        dao.insert(AuditLogEntity(timestampMillis = 10, action = "SUSPEND", packageName = "a", outcome = "APPLIED", detail = null))
        dao.insert(AuditLogEntity(timestampMillis = 30, action = "SUSPEND", packageName = "b", outcome = "APPLIED", detail = null))
        dao.insert(AuditLogEntity(timestampMillis = 20, action = "UNSUSPEND", packageName = "c", outcome = "APPLIED", detail = null))

        dao.observeRecent(limit = 2).test {
            assertEquals(listOf("b", "c"), awaitItem().map { it.packageName })
            cancelAndIgnoreRemainingEvents()
        }
    }
}
