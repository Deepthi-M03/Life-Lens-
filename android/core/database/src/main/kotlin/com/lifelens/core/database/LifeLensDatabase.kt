package com.lifelens.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        AppPolicyEntity::class,
        AuditLogEntity::class,
        SuspensionLedgerEntity::class,
        RecoveryStateEntity::class,
        HardeningLedgerEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class LifeLensDatabase : RoomDatabase() {
    abstract fun appPolicyDao(): AppPolicyDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun suspensionLedgerDao(): SuspensionLedgerDao
    abstract fun recoveryStateDao(): RecoveryStateDao
    abstract fun hardeningLedgerDao(): HardeningLedgerDao

    companion object {
        const val NAME = "lifelens.db"

        /** Every migration, in order. Each one has a test in DatabaseMigrationTest. */
        val ALL_MIGRATIONS = arrayOf(Migrations.MIGRATION_1_2, Migrations.MIGRATION_2_3, Migrations.MIGRATION_3_4)

        /**
         * No destructive-migration fallback: losing the policy table would silently drop
         * restrictions. Every schema change needs an explicit, tested Migration.
         */
        fun create(context: Context): LifeLensDatabase =
            Room.databaseBuilder(context.applicationContext, LifeLensDatabase::class.java, NAME)
                .addMigrations(*ALL_MIGRATIONS)
                .build()
    }
}
