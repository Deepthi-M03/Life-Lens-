package com.lifelens.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [AppPolicyEntity::class, AuditLogEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class LifeLensDatabase : RoomDatabase() {
    abstract fun appPolicyDao(): AppPolicyDao
    abstract fun auditLogDao(): AuditLogDao

    companion object {
        const val NAME = "lifelens.db"

        /**
         * No destructive-migration fallback: losing the policy table would silently drop
         * restrictions. Every schema change needs an explicit, tested Migration.
         */
        fun create(context: Context): LifeLensDatabase =
            Room.databaseBuilder(context.applicationContext, LifeLensDatabase::class.java, NAME).build()
    }
}
