package com.lifelens.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Hand-written migrations. The SQL must match the exported schema JSON for the target version
 * exactly (Room validates it when the database is opened); DatabaseMigrationTest checks this.
 */
object Migrations {

    /**
     * v1 → v2 (Milestone 2): adds `suspension_ledger` and `recovery_state`.
     * Purely additive: existing `app_policy` and `audit_log` rows are not touched.
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `suspension_ledger` (`packageName` TEXT NOT NULL, " +
                    "`firstAttemptAtMillis` INTEGER NOT NULL, `lastAttemptAtMillis` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`packageName`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `recovery_state` (`id` INTEGER NOT NULL, `phase` TEXT NOT NULL, " +
                    "`startedAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `detail` TEXT, " +
                    "PRIMARY KEY(`id`))",
            )
        }
    }
}
