package com.lifelens.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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

    /** Recovery: drop every stored restriction (rows are kept, age rules untouched). Returns rows changed. */
    @Query("UPDATE app_policy SET restricted = 0, updatedAtMillis = :nowMillis WHERE restricted = 1")
    suspend fun clearAllRestrictions(nowMillis: Long): Int
}

@Dao
interface AuditLogDao {
    @Insert
    suspend fun insert(entry: AuditLogEntity): Long

    @Query("SELECT * FROM audit_log ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AuditLogEntity>>

    /** Every package ever named in an entry with one of [actions], whatever the outcome. */
    @Query("SELECT DISTINCT packageName FROM audit_log WHERE packageName IS NOT NULL AND action IN (:actions)")
    suspend fun packagesWithActions(actions: List<String>): List<String>
}

@Dao
interface SuspensionLedgerDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entry: SuspensionLedgerEntity)

    @Query("UPDATE suspension_ledger SET lastAttemptAtMillis = :nowMillis WHERE packageName = :packageName")
    suspend fun touch(packageName: String, nowMillis: Long)

    /** Records an attempt to suspend [packageName], keeping the first-attempt time. (No SQL UPSERT: API 29 ships SQLite 3.22.) */
    @Transaction
    suspend fun recordAttempt(packageName: String, nowMillis: Long) {
        insertIfAbsent(SuspensionLedgerEntity(packageName, firstAttemptAtMillis = nowMillis, lastAttemptAtMillis = nowMillis))
        touch(packageName, nowMillis)
    }

    @Query("SELECT * FROM suspension_ledger ORDER BY packageName")
    suspend fun all(): List<SuspensionLedgerEntity>

    @Query("DELETE FROM suspension_ledger")
    suspend fun clear()
}

@Dao
interface HardeningLedgerDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entry: HardeningLedgerEntity)

    @Query("UPDATE hardening_ledger SET wanted = :wanted, updatedAtMillis = :nowMillis WHERE restriction = :restriction")
    suspend fun setWanted(restriction: String, wanted: Boolean, nowMillis: Long)

    /** Records that [restriction] is about to be turned on or off, keeping the first-attempt time. */
    @Transaction
    suspend fun record(restriction: String, wanted: Boolean, nowMillis: Long) {
        insertIfAbsent(HardeningLedgerEntity(restriction, wanted, firstAttemptAtMillis = nowMillis, updatedAtMillis = nowMillis))
        setWanted(restriction, wanted, nowMillis)
    }

    @Query("SELECT * FROM hardening_ledger ORDER BY restriction")
    suspend fun all(): List<HardeningLedgerEntity>

    @Query("SELECT * FROM hardening_ledger ORDER BY restriction")
    fun observeAll(): Flow<List<HardeningLedgerEntity>>

    /** Recovery: the parent no longer wants any hardening. Rows stay, so they remain lift candidates. */
    @Query("UPDATE hardening_ledger SET wanted = 0, updatedAtMillis = :nowMillis")
    suspend fun unwantAll(nowMillis: Long)
}

@Dao
interface RecoveryStateDao {
    @Query("SELECT * FROM recovery_state WHERE id = ${RecoveryStateEntity.SINGLE_ROW_ID}")
    suspend fun get(): RecoveryStateEntity?

    @Query("SELECT * FROM recovery_state WHERE id = ${RecoveryStateEntity.SINGLE_ROW_ID}")
    fun observe(): Flow<RecoveryStateEntity?>

    @Upsert
    suspend fun upsert(state: RecoveryStateEntity)
}
