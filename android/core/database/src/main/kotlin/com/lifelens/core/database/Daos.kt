package com.lifelens.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AppPolicyDao {
    @Query("SELECT * FROM app_policy ORDER BY packageName")
    fun observeAll(): Flow<List<AppPolicyEntity>>

    @Query("SELECT * FROM app_policy WHERE restricted = 1")
    suspend fun restricted(): List<AppPolicyEntity>

    @Query("SELECT * FROM app_policy WHERE packageName = :packageName")
    suspend fun get(packageName: String): AppPolicyEntity?

    @Upsert
    suspend fun upsert(policy: AppPolicyEntity)
}

@Dao
interface AuditLogDao {
    @Insert
    suspend fun insert(entry: AuditLogEntity): Long

    @Query("SELECT * FROM audit_log ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AuditLogEntity>>
}
