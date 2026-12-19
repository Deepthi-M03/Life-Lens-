package com.lifelens.core.database

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The audit trimming SQL on the phone's own SQLite (Android 10 ships 3.22, older than the
 * SQLite the JVM tests use). Needs no Device Owner; the test APK is com.lifelens.core.database.test.
 */
@RunWith(AndroidJUnit4::class)
class AuditRetentionDeviceTest {

    private lateinit var db: LifeLensDatabase
    private val dao get() = db.auditLogDao()

    @Before
    fun open() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext as Context
        db = Room.inMemoryDatabaseBuilder(context, LifeLensDatabase::class.java).build()
        val version = db.openHelper.readableDatabase.query("SELECT sqlite_version()").use { it.moveToFirst(); it.getString(0) }
        Log.i("AuditRetentionDeviceTest", "SQLite $version")
    }

    @After
    fun close() = db.close()

    @Test
    fun trimsRoutineOnlyAndKeepsLiftCandidates() = runBlocking {
        dao.insertOnly(entry("SUSPEND", "APPLIED", "old.app"))
        dao.insertOnly(entry("SUSPEND", "AUTH_REQUIRED", "refused.app"))
        repeat(AuditRetention.ROUTINE_LIMIT + 20) { dao.insertOnly(entry("UNSUSPEND", "APPLIED", "p$it")) }
        repeat(6000) { dao.insertOnly(entry("RECOVERY", "STARTED", null)) }

        dao.insert(entry("UNSUSPEND", "APPLIED", "last"))

        assertEquals(AuditRetention.ROUTINE_LIMIT + 6001, dao.count())
        val all = dao.observeRecent(Int.MAX_VALUE).first()
        assertEquals(AuditRetention.ROUTINE_LIMIT, all.count { it.action == "UNSUSPEND" })
        assertTrue(all.any { it.packageName == "refused.app" })
        assertTrue(all.none { it.packageName == "old.app" })
        assertEquals(listOf("old.app"), db.suspensionLedgerDao().all().map { it.packageName })
    }

    @Test
    fun repeatedRefusalsShareARow() = runBlocking {
        repeat(300) { i ->
            dao.insert(entry("RECOVERY", "NOT_AUTHORIZED", null, detail = if (i % 2 == 0) "PIN: LOCKED_OUT" else "RECOVERY_CODE: LOCKED_OUT"))
        }
        dao.insert(entry("RECOVERY", "STARTED", null, detail = "PIN"))
        dao.insert(entry("RECOVERY", "NOT_AUTHORIZED", null, detail = "PIN: LOCKED_OUT"))

        val rows = dao.observeRecent(Int.MAX_VALUE).first().sortedBy { it.id }
        assertEquals(listOf(150, 150, 1, 1), rows.map { it.repeatCount })
    }

    @Test
    fun noLedgerChangesAfterCompletedRecovery() = runBlocking {
        dao.insertOnly(entry("SUSPEND", "APPLIED", "old.app"))
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.COMPLETED, startedAtMillis = 1, updatedAtMillis = 2))
        repeat(AuditRetention.ROUTINE_LIMIT) { dao.insertOnly(entry("UNSUSPEND", "APPLIED", "p$it")) }

        dao.insert(entry("UNSUSPEND", "APPLIED", "last"))

        assertEquals(AuditRetention.ROUTINE_LIMIT, dao.count())
        assertEquals(emptyList<SuspensionLedgerEntity>(), db.suspensionLedgerDao().all())
    }

    private fun entry(action: String, outcome: String, pkg: String?, detail: String? = null) =
        AuditLogEntity(timestampMillis = 1, action = action, packageName = pkg, outcome = outcome, detail = detail)
}
