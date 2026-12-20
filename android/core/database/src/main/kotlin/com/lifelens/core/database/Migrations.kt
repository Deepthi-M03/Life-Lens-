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

    /**
     * v2 → v3 (Milestone 3, stage 4): adds `hardening_ledger`. Purely additive.
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `hardening_ledger` (`restriction` TEXT NOT NULL, `wanted` INTEGER NOT NULL, " +
                    "`firstAttemptAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`restriction`))",
            )
        }
    }

    /**
     * v3 → v4 (Milestone 3, stage 6): `audit_log` gains `repeatCount` and `lastTimestampMillis`
     * (repeated refusals counted on one row). Only adds columns: every existing row stays, with
     * `repeatCount` 1 and `lastTimestampMillis` equal to its own `timestampMillis`. No row is
     * trimmed here; trimming starts with the next audit entry.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `audit_log` ADD COLUMN `repeatCount` INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE `audit_log` ADD COLUMN `lastTimestampMillis` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE `audit_log` SET `lastTimestampMillis` = `timestampMillis`")
        }
    }
}
