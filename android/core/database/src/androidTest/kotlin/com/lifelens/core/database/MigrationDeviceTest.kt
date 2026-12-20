package com.lifelens.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
 * v3 → v4 on the phone's own SQLite, with a real database file in WAL mode as the app uses it.
 * The v3 file is built with the exact v3 SQL (from the committed 3.json), and the first access
 * after the upgrade is an audit insert inside a transaction, as can happen when LifeLens starts.
 */
@RunWith(AndroidJUnit4::class)
class MigrationDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext as Context
    private var opened: LifeLensDatabase? = null

    @Before
    fun clean() {
        context.deleteDatabase(NAME)
    }

    @After
    fun close() {
        opened?.close()
        context.deleteDatabase(NAME)
    }

    @Test
    fun v3UpgradeWhoseFirstAccessIsAnAuditInsert() = runBlocking {
        context.getDatabasePath(NAME).parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME), null).use { db ->
            V3_SQL.forEach(db::execSQL)
            db.execSQL("INSERT INTO app_policy VALUES ('com.example.game', 1, NULL, 10)")
            db.execSQL("INSERT INTO suspension_ledger VALUES ('com.example.game', 5, 6)")
            db.execSQL("INSERT INTO hardening_ledger VALUES ('no_safe_boot', 1, 7, 8)")
            db.execSQL("INSERT INTO audit_log (timestampMillis, action, packageName, outcome, detail) VALUES (1, 'SUSPEND', 'com.example.m1only', 'APPLIED', NULL)")
            db.execSQL("INSERT INTO audit_log (timestampMillis, action, packageName, outcome, detail) VALUES (2, 'RECOVERY', NULL, 'NOT_AUTHORIZED', 'PIN: LOCKED_OUT')")
            db.beginTransaction()
            try {
                repeat(AuditRetention.ROUTINE_LIMIT + 100) {
                    db.execSQL("INSERT INTO audit_log (timestampMillis, action, packageName, outcome, detail) VALUES (3, 'UNSUSPEND', 'noise', 'APPLIED', NULL)")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.version = 3
        }

        val db = Room.databaseBuilder(context, LifeLensDatabase::class.java, NAME)
            .addMigrations(*LifeLensDatabase.ALL_MIGRATIONS)
            .build()
            .also { opened = it }

        // First access: a transaction (repeat of the v3 refusal), then a routine entry that trims.
        db.auditLogDao().insert(AuditLogEntity(timestampMillis = 50, action = "RECOVERY", packageName = null, outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))
        db.auditLogDao().insert(AuditLogEntity(timestampMillis = 60, action = "UNSUSPEND", packageName = "noise", outcome = "APPLIED", detail = null))

        val version = db.openHelper.readableDatabase.query("PRAGMA user_version").use { it.moveToFirst(); it.getInt(0) }
        assertEquals(4, version)
        val integrity = db.openHelper.readableDatabase.query("PRAGMA integrity_check").use { it.moveToFirst(); it.getString(0) }
        assertEquals("ok", integrity)
        assertEquals(listOf("com.example.game"), db.appPolicyDao().restricted().map { it.packageName })
        assertEquals(listOf(HardeningLedgerEntity("no_safe_boot", true, 7, 8)), db.hardeningLedgerDao().all())
        val audit = db.auditLogDao().observeRecent(Int.MAX_VALUE).first()
        assertEquals(AuditRetention.ROUTINE_LIMIT + 1, audit.size)
        val refusal = audit.single { it.action == "RECOVERY" }
        assertEquals(2, refusal.repeatCount)
        assertEquals(50L, refusal.lastTimestampMillis)
        assertTrue(audit.none { it.packageName == "com.example.m1only" })
        assertEquals(listOf("com.example.game", "com.example.m1only"), db.suspensionLedgerDao().all().map { it.packageName })
    }

    private companion object {
        const val NAME = "migration-device-test.db"

        /** Copied from core/database/schemas/.../3.json (createSql, indices, setupQueries). */
        val V3_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `app_policy` (`packageName` TEXT NOT NULL, `restricted` INTEGER NOT NULL, `minimumAgeGroup` TEXT, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`packageName`))",
            "CREATE TABLE IF NOT EXISTS `audit_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestampMillis` INTEGER NOT NULL, `action` TEXT NOT NULL, `packageName` TEXT, `outcome` TEXT NOT NULL, `detail` TEXT)",
            "CREATE INDEX IF NOT EXISTS `index_audit_log_timestampMillis` ON `audit_log` (`timestampMillis`)",
            "CREATE TABLE IF NOT EXISTS `suspension_ledger` (`packageName` TEXT NOT NULL, `firstAttemptAtMillis` INTEGER NOT NULL, `lastAttemptAtMillis` INTEGER NOT NULL, PRIMARY KEY(`packageName`))",
            "CREATE TABLE IF NOT EXISTS `recovery_state` (`id` INTEGER NOT NULL, `phase` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `detail` TEXT, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `hardening_ledger` (`restriction` TEXT NOT NULL, `wanted` INTEGER NOT NULL, `firstAttemptAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`restriction`))",
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '920aa0ed13e7ae895695c4b8ca2808bd')",
        )
    }
}
