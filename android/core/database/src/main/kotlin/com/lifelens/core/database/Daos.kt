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
    /** Adds [entry] and trims the log to the [AuditRetention] limits, in one transaction. Returns the new id. */
    @Transaction
    suspend fun insert(entry: AuditLogEntity): Long {
        val id = insertOnly(entry)
        trim()
        return id
    }

    /** Adds [entry] without trimming. Use [insert]. */
    @Insert
    suspend fun insertOnly(entry: AuditLogEntity): Long

    /**
     * Applies [AuditRetention]. Before an entry that recovery would read as "this app may be
     * restricted" is deleted, its app is added to the suspension ledger (unless recovery has
     * completed), so the set of apps recovery lifts never shrinks because of trimming.
     */
    @Transaction
    suspend fun trim() {
        val kept = AuditRetention.KEPT_ACTIONS
        val keptOutcomes = AuditRetention.KEPT_OUTCOMES
        val lift = AuditRetention.LIFT_ACTIONS
        keepLiftCandidatesOfTrimmedRoutine(kept, keptOutcomes, lift, AuditRetention.ROUTINE_LIMIT)
        keepLiftCandidatesOfTrimmedKept(kept, keptOutcomes, lift, AuditRetention.KEPT_LIMIT)
        deleteOldRoutine(kept, keptOutcomes, AuditRetention.ROUTINE_LIMIT)
        deleteOldKept(kept, keptOutcomes, AuditRetention.KEPT_LIMIT)
    }

    // Retention orders by id (insertion order), not by timestamp: changing the phone's clock
    // must not decide which entries survive. Plain subqueries, no window functions: API 29 ships
    // SQLite 3.22.

    @Query(
        "INSERT OR IGNORE INTO suspension_ledger (packageName, firstAttemptAtMillis, lastAttemptAtMillis) " +
            "SELECT packageName, MIN(timestampMillis), MAX(timestampMillis) FROM audit_log " +
            "WHERE packageName IS NOT NULL AND action IN (:liftActions) " +
            "AND NOT (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "AND id NOT IN (SELECT id FROM audit_log WHERE NOT (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "ORDER BY id DESC LIMIT :routineLimit) " +
            "AND NOT EXISTS (SELECT 1 FROM recovery_state WHERE phase = 'COMPLETED') " +
            "GROUP BY packageName",
    )
    suspend fun keepLiftCandidatesOfTrimmedRoutine(keptActions: List<String>, keptOutcomes: List<String>, liftActions: List<String>, routineLimit: Int)

    @Query(
        "INSERT OR IGNORE INTO suspension_ledger (packageName, firstAttemptAtMillis, lastAttemptAtMillis) " +
            "SELECT packageName, MIN(timestampMillis), MAX(timestampMillis) FROM audit_log " +
            "WHERE packageName IS NOT NULL AND action IN (:liftActions) " +
            "AND (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "AND id NOT IN (SELECT id FROM audit_log WHERE (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "ORDER BY id DESC LIMIT :keptLimit) " +
            "AND NOT EXISTS (SELECT 1 FROM recovery_state WHERE phase = 'COMPLETED') " +
            "GROUP BY packageName",
    )
    suspend fun keepLiftCandidatesOfTrimmedKept(keptActions: List<String>, keptOutcomes: List<String>, liftActions: List<String>, keptLimit: Int)

    @Query(
        "DELETE FROM audit_log WHERE NOT (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "AND id NOT IN (SELECT id FROM audit_log WHERE NOT (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "ORDER BY id DESC LIMIT :limit)",
    )
    suspend fun deleteOldRoutine(keptActions: List<String>, keptOutcomes: List<String>, limit: Int)

    @Query(
        "DELETE FROM audit_log WHERE (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "AND id NOT IN (SELECT id FROM audit_log WHERE (action IN (:keptActions) OR outcome IN (:keptOutcomes)) " +
            "ORDER BY id DESC LIMIT :limit)",
    )
    suspend fun deleteOldKept(keptActions: List<String>, keptOutcomes: List<String>, limit: Int)

    @Query("SELECT COUNT(*) FROM audit_log")
    suspend fun count(): Int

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
