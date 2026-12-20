package com.lifelens.core.database

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Migration tests without room-testing: a real v1 database file is built from the COMMITTED
 * v1 schema JSON, then opened with the current Room database. On open, Room runs the migration
 * and validates every table and index against the current schema (throwing on any mismatch),
 * which is the same check MigrationTestHelper performs.
 */
@RunWith(RobolectricTestRunner::class)
class DatabaseMigrationTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbFile: File get() = context.getDatabasePath(TEST_DB)
    private var opened: LifeLensDatabase? = null

    @Before
    fun clean() {
        context.deleteDatabase(TEST_DB)
    }

    @After
    fun close() {
        opened?.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun `1 to 2 keeps every v1 row and passes Room's schema validation`() = runTest {
        createV1Database { db ->
            db.insertOrThrow("app_policy", null, policy("com.example.game", restricted = true, age = "TEEN", at = 10))
            db.insertOrThrow("app_policy", null, policy("com.example.maps", restricted = false, age = null, at = 11))
            db.insertOrThrow("audit_log", null, audit(ts = 100, action = "SUSPEND", pkg = "com.example.game", outcome = "APPLIED"))
            db.insertOrThrow("audit_log", null, audit(ts = 200, action = "RECONCILE", pkg = null, outcome = "FAILED", detail = "x"))
        }

        val db = openCurrent()

        assertEquals(
            listOf(
                AppPolicyEntity("com.example.game", restricted = true, minimumAgeGroup = "TEEN", updatedAtMillis = 10),
                AppPolicyEntity("com.example.maps", restricted = false, minimumAgeGroup = null, updatedAtMillis = 11),
            ),
            db.appPolicyDao().observeAll().first(),
        )
        assertEquals(listOf("com.example.game"), db.appPolicyDao().restricted().map { it.packageName })
        val audit = db.auditLogDao().observeRecent(10).first()
        assertEquals(listOf(200L to "RECONCILE", 100L to "SUSPEND"), audit.map { it.timestampMillis to it.action })
        assertEquals("x", audit.first().detail)
        assertEquals(emptyList<SuspensionLedgerEntity>(), db.suspensionLedgerDao().all())
        assertNull(db.recoveryStateDao().get())

        // The migrated database is fully usable, including the new tables and AUTOINCREMENT ids.
        db.suspensionLedgerDao().recordAttempt("com.example.game", 300)
        db.recoveryStateDao().upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 400, updatedAtMillis = 400))
        val newId = db.auditLogDao().insert(AuditLogEntity(timestampMillis = 500, action = "SUSPEND", packageName = "a", outcome = "APPLIED", detail = null))
        assertEquals(3L, newId)
        assertEquals(RecoveryPhase.IN_PROGRESS, db.recoveryStateDao().get()!!.phase)
        assertEquals(4, readUserVersion())
    }

    @Test
    fun `1 to 2 on an empty v1 database`() = runTest {
        createV1Database { }
        val db = openCurrent()
        assertEquals(emptyList<AppPolicyEntity>(), db.appPolicyDao().observeAll().first())
        assertEquals(4, readUserVersion())
    }

    @Test
    fun `2 to 3 keeps every v2 row, including the ledger and a recovery in progress`() = runTest {
        createDatabase(2) { db ->
            db.insertOrThrow("app_policy", null, policy("com.example.game", restricted = true, age = null, at = 10))
            db.insertOrThrow("audit_log", null, audit(ts = 100, action = "BLOCK_UNINSTALL", pkg = "com.example.game", outcome = "APPLIED"))
            db.insertOrThrow("suspension_ledger", null, ContentValues().apply {
                put("packageName", "com.example.game"); put("firstAttemptAtMillis", 5L); put("lastAttemptAtMillis", 6L)
            })
            db.insertOrThrow("recovery_state", null, ContentValues().apply {
                put("id", RecoveryStateEntity.SINGLE_ROW_ID); put("phase", "IN_PROGRESS"); put("startedAtMillis", 7L)
                put("updatedAtMillis", 8L); put("detail", "x")
            })
        }

        val db = openCurrent()

        assertEquals(listOf("com.example.game"), db.appPolicyDao().restricted().map { it.packageName })
        assertEquals(listOf(SuspensionLedgerEntity("com.example.game", 5, 6)), db.suspensionLedgerDao().all())
        assertEquals(RecoveryPhase.IN_PROGRESS, db.recoveryStateDao().get()!!.phase)
        assertEquals(listOf("BLOCK_UNINSTALL"), db.auditLogDao().observeRecent(10).first().map { it.action })
        assertEquals(emptyList<HardeningLedgerEntity>(), db.hardeningLedgerDao().all())

        // The new table works: first-attempt time is kept, rows survive "unwant".
        db.hardeningLedgerDao().record("no_safe_boot", wanted = true, nowMillis = 20)
        db.hardeningLedgerDao().record("no_safe_boot", wanted = false, nowMillis = 30)
        db.hardeningLedgerDao().record("no_add_user", wanted = true, nowMillis = 40)
        db.hardeningLedgerDao().unwantAll(nowMillis = 50)
        assertEquals(
            listOf(HardeningLedgerEntity("no_add_user", false, 40, 50), HardeningLedgerEntity("no_safe_boot", false, 20, 50)),
            db.hardeningLedgerDao().all(),
        )
        assertEquals(4, readUserVersion())
    }

    @Test
    fun `without the migration Room refuses to open and the v1 data is left intact`() = runTest {
        createV1Database { db -> db.insertOrThrow("app_policy", null, policy("com.example.game", true, null, 1)) }

        val noMigrations = Room.databaseBuilder(context, LifeLensDatabase::class.java, TEST_DB).allowMainThreadQueries().build()
        try {
            noMigrations.appPolicyDao().restricted()
            fail("expected Room to refuse a v1 database without a migration")
        } catch (e: IllegalStateException) {
            assertTrue(e.message, e.message!!.contains("migration", ignoreCase = true))
        } finally {
            noMigrations.close()
        }

        // No destructive fallback: the file is still v1 and still holds the restriction.
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(1, db.version)
            db.rawQuery("SELECT packageName FROM app_policy WHERE restricted = 1", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("com.example.game", c.getString(0))
            }
        }
    }

    @Test
    fun `2 to 3 SQL is exactly the exported v3 schema for the new table`() {
        val v3 = schema(3)
        val recorder = RecordingSql()
        Migrations.MIGRATION_2_3.migrate(recorder.proxy)

        assertEquals(listOf(v3.entity("hardening_ledger").getString("createSql").replace("\${TABLE_NAME}", "hardening_ledger")), recorder.statements)
        assertEquals(0, v3.entity("hardening_ledger").optJSONArray("indices")?.length() ?: 0)
    }

    @Test
    fun `migration SQL is exactly the exported v2 schema for the new tables`() {
        val v2 = schema(2)
        val recorder = RecordingSql()
        Migrations.MIGRATION_1_2.migrate(recorder.proxy)

        val expected = listOf("suspension_ledger", "recovery_state").map { name ->
            v2.entity(name).getString("createSql").replace("\${TABLE_NAME}", name)
        }
        assertEquals(expected, recorder.statements)
        assertEquals(0, v2.entity("suspension_ledger").optJSONArray("indices")?.length() ?: 0)
        assertEquals(0, v2.entity("recovery_state").optJSONArray("indices")?.length() ?: 0)
    }

    @Test
    fun `3 to 4 keeps every v3 row in every table, ids included, and trims nothing on open`() = runTest {
        createDatabase(3) { db ->
            db.insertOrThrow("app_policy", null, policy("com.example.game", restricted = true, age = "TEEN", at = 10))
            db.insertOrThrow("app_policy", null, policy("com.example.maps", restricted = false, age = null, at = 11))
            db.insertOrThrow("suspension_ledger", null, ContentValues().apply {
                put("packageName", "com.example.game"); put("firstAttemptAtMillis", 5L); put("lastAttemptAtMillis", 6L)
            })
            db.insertOrThrow("hardening_ledger", null, ContentValues().apply {
                put("restriction", "no_safe_boot"); put("wanted", 1); put("firstAttemptAtMillis", 7L); put("updatedAtMillis", 8L)
            })
            db.insertOrThrow("recovery_state", null, ContentValues().apply {
                put("id", RecoveryStateEntity.SINGLE_ROW_ID); put("phase", "IN_PROGRESS"); put("startedAtMillis", 9L)
                put("updatedAtMillis", 10L); put("detail", "still restricted: com.example.game")
            })
            db.insertOrThrow("audit_log", null, audit(ts = 100, action = "SUSPEND", pkg = "com.example.old", outcome = "APPLIED"))
            db.insertOrThrow("audit_log", null, audit(ts = 101, action = "RECOVERY", pkg = null, outcome = "NOT_AUTHORIZED", detail = "PIN: WRONG"))
            db.insertOrThrow("audit_log", null, audit(ts = 102, action = "HARDEN", pkg = null, outcome = "APPLIED", detail = "no_safe_boot"))
            // More routine entries than the limit, as a long-used v3 install could have.
            repeat(AuditRetention.ROUTINE_LIMIT + 200) { db.insertOrThrow("audit_log", null, audit(ts = 200L + it, action = "UNSUSPEND", pkg = "p$it", outcome = "APPLIED")) }
        }
        val v3Audit = readV3Audit()

        val db = openCurrent()

        assertEquals(4, readUserVersion())
        assertEquals(
            listOf(
                AppPolicyEntity("com.example.game", restricted = true, minimumAgeGroup = "TEEN", updatedAtMillis = 10),
                AppPolicyEntity("com.example.maps", restricted = false, minimumAgeGroup = null, updatedAtMillis = 11),
            ),
            db.appPolicyDao().observeAll().first(),
        )
        assertEquals(listOf(SuspensionLedgerEntity("com.example.game", 5, 6)), db.suspensionLedgerDao().all())
        assertEquals(listOf(HardeningLedgerEntity("no_safe_boot", true, 7, 8)), db.hardeningLedgerDao().all())
        assertEquals(
            RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = 9, updatedAtMillis = 10, detail = "still restricted: com.example.game"),
            db.recoveryStateDao().get(),
        )
        // Every audit row unchanged (id, time, action, package, outcome, detail), each counted once
        // with its own time as the latest; opening the database deletes nothing.
        val migrated = db.auditLogDao().observeRecent(Int.MAX_VALUE).first().sortedBy { it.id }
        assertEquals(v3Audit, migrated.map { AuditLogEntity(it.id, it.timestampMillis, it.action, it.packageName, it.outcome, it.detail) })
        assertTrue(migrated.all { it.repeatCount == 1 && it.lastTimestampMillis == it.timestampMillis })
        assertEquals(AuditRetention.ROUTINE_LIMIT + 203, migrated.size)
        assertEquals(
            "PRAGMA integrity_check",
            "ok",
            db.openHelper.readableDatabase.query("PRAGMA integrity_check").use { it.moveToFirst(); it.getString(0) },
        )
    }

    @Test
    // Short name on purpose: Robolectric puts each test's files in a folder named after the test,
    // and a long name pushes the database's "-wal" file past the Windows path limit.
    fun `3 to 4 then first entry trims safely`() = runTest {
        createDatabase(3) { db ->
            db.insertOrThrow("audit_log", null, audit(ts = 1, action = "SUSPEND", pkg = "com.example.m1only", outcome = "APPLIED"))
            db.insertOrThrow("audit_log", null, audit(ts = 2, action = "RECOVERY", pkg = null, outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))
            db.beginTransaction()
            try {
                repeat(AuditRetention.ROUTINE_LIMIT + 200) { db.insertOrThrow("audit_log", null, audit(ts = 3, action = "UNSUSPEND", pkg = "noise", outcome = "APPLIED")) }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        val db = openCurrent()

        // A repeat of the v3 refusal is counted on the migrated row; then a routine entry trims.
        db.auditLogDao().insert(AuditLogEntity(timestampMillis = 50, action = "RECOVERY", packageName = null, outcome = "NOT_AUTHORIZED", detail = "PIN: LOCKED_OUT"))
        db.auditLogDao().insert(AuditLogEntity(timestampMillis = 60, action = "UNSUSPEND", packageName = "noise", outcome = "APPLIED", detail = null))

        val audit = db.auditLogDao().observeRecent(Int.MAX_VALUE).first()
        assertEquals(AuditRetention.ROUTINE_LIMIT + 1, audit.size)
        val refusal = audit.single { it.action == "RECOVERY" }
        assertEquals(2 to 50L, refusal.repeatCount to refusal.lastTimestampMillis)
        assertTrue(audit.none { it.packageName == "com.example.m1only" })
        assertEquals(listOf("com.example.m1only"), db.suspensionLedgerDao().all().map { it.packageName })
    }

    @Test
    fun `without the 3 to 4 migration Room refuses to open and the v3 data is left intact`() = runTest {
        createDatabase(3) { db ->
            db.insertOrThrow("app_policy", null, policy("com.example.game", true, null, 1))
            db.insertOrThrow("audit_log", null, audit(ts = 1, action = "RECOVERY", pkg = null, outcome = "STARTED"))
        }

        val upTo3 = Room.databaseBuilder(context, LifeLensDatabase::class.java, TEST_DB)
            .addMigrations(Migrations.MIGRATION_1_2, Migrations.MIGRATION_2_3)
            .allowMainThreadQueries().build()
        try {
            upTo3.appPolicyDao().restricted()
            fail("expected Room to refuse a v3 database without the 3 to 4 migration")
        } catch (e: IllegalStateException) {
            assertTrue(e.message, e.message!!.contains("migration", ignoreCase = true))
        } finally {
            upTo3.close()
        }

        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(3, db.version)
            db.rawQuery("SELECT COUNT(*) FROM audit_log", null).use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
            db.rawQuery("SELECT packageName FROM app_policy WHERE restricted = 1", null).use { c ->
                assertTrue(c.moveToFirst()); assertEquals("com.example.game", c.getString(0))
            }
        }
    }

    @Test
    fun `3 to 4 SQL adds exactly the columns of the exported v4 schema and nothing else changes`() {
        val v3 = schema(3)
        val v4 = schema(4)
        val recorder = RecordingSql()
        Migrations.MIGRATION_3_4.migrate(recorder.proxy)

        val v4AuditSql = v4.entity("audit_log").getString("createSql")
        val added = recorder.statements.filter { it.startsWith("ALTER TABLE `audit_log` ADD COLUMN ") }
            .map { it.removePrefix("ALTER TABLE `audit_log` ADD COLUMN ") }
        assertEquals(listOf("`repeatCount` INTEGER NOT NULL DEFAULT 1", "`lastTimestampMillis` INTEGER NOT NULL DEFAULT 0"), added)
        added.forEach { assertTrue("$it not in 4.json", v4AuditSql.contains(it)) }
        assertEquals("UPDATE `audit_log` SET `lastTimestampMillis` = `timestampMillis`", recorder.statements.last())
        assertEquals(3, recorder.statements.size)
        // v3 + the two columns = v4 for audit_log; every other table and every index is identical.
        assertEquals(
            v3.entity("audit_log").getString("createSql").removeSuffix(")") + ", " + added.joinToString(", ") + ")",
            v4AuditSql,
        )
        for (name in listOf("app_policy", "suspension_ledger", "recovery_state", "hardening_ledger")) {
            assertEquals(name, v3.entity(name).toString(), v4.entity(name).toString())
        }
        assertEquals(v3.entity("audit_log").optJSONArray("indices").toString(), v4.entity("audit_log").optJSONArray("indices").toString())
    }

    @Test
    fun `every migration covers one version step and they chain to the current version`() {
        val steps = LifeLensDatabase.ALL_MIGRATIONS.map { it.startVersion to it.endVersion }
        assertEquals(listOf(1 to 2, 2 to 3, 3 to 4), steps)
        assertEquals(schema(4).getInt("version"), steps.last().second)
    }

    // --- helpers -------------------------------------------------------------------------------

    /** Builds a v1 database file exactly as Room 2.8.4 created it, from the committed 1.json. */
    private fun createV1Database(populate: (SQLiteDatabase) -> Unit) = createDatabase(1, populate)

    /** Builds a database file of [version] exactly as Room created it, from the committed schema JSON. */
    private fun createDatabase(version: Int, populate: (SQLiteDatabase) -> Unit) {
        val v1 = schema(version)
        dbFile.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            val entities = v1.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    db.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = v1.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
            populate(db)
        }
    }

    private fun openCurrent(): LifeLensDatabase =
        Room.databaseBuilder(context, LifeLensDatabase::class.java, TEST_DB)
            .addMigrations(*LifeLensDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
            .also { opened = it }

    /** The v3 audit rows, read straight from the file before Room opens it. */
    private fun readV3Audit(): List<AuditLogEntity> =
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT id, timestampMillis, action, packageName, outcome, detail FROM audit_log ORDER BY id", null).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(AuditLogEntity(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)))
                    }
                }
            }
        }

    private fun readUserVersion(): Int =
        opened!!.openHelper.readableDatabase.query("PRAGMA user_version").use { c -> c.moveToFirst(); c.getInt(0) }

    private fun schema(version: Int): JSONObject =
        JSONObject(File("schemas/com.lifelens.core.database.LifeLensDatabase/$version.json").readText()).getJSONObject("database")

    private fun JSONObject.entity(name: String): JSONObject {
        val entities = getJSONArray("entities")
        return (0 until entities.length()).map(entities::getJSONObject).single { it.getString("tableName") == name }
    }

    private fun policy(pkg: String, restricted: Boolean, age: String?, at: Long) = ContentValues().apply {
        put("packageName", pkg)
        put("restricted", if (restricted) 1 else 0)
        put("minimumAgeGroup", age)
        put("updatedAtMillis", at)
    }

    private fun audit(ts: Long, action: String, pkg: String?, outcome: String, detail: String? = null) = ContentValues().apply {
        put("timestampMillis", ts)
        put("action", action)
        put("packageName", pkg)
        put("outcome", outcome)
        put("detail", detail)
    }

    /** Captures execSQL calls of a migration without a database. */
    private class RecordingSql {
        val statements = mutableListOf<String>()
        val proxy: androidx.sqlite.db.SupportSQLiteDatabase = java.lang.reflect.Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            check(method.name == "execSQL" && args?.size == 1) { "migration called unexpected ${method.name}" }
            statements.add(args!![0] as String)
            null
        } as androidx.sqlite.db.SupportSQLiteDatabase
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
