package com.lifelens.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The parent's intent for one app. The OS suspension state is reconciled against this. */
@Entity(tableName = "app_policy")
data class AppPolicyEntity(
    @PrimaryKey val packageName: String,
    val restricted: Boolean,
    /** Placeholder for Milestone 5 (age-group rules). Null = no age rule. */
    val minimumAgeGroup: String? = null,
    val updatedAtMillis: Long,
)

/**
 * Every package LifeLens has ever tried to suspend (schema v2). Written BEFORE the OS call, so
 * a suspension the OS applied is always listed even if the process died before recording the
 * outcome. Recovery unsuspends everything listed here, then clears it.
 */
@Entity(tableName = "suspension_ledger")
data class SuspensionLedgerEntity(
    @PrimaryKey val packageName: String,
    val firstAttemptAtMillis: Long,
    val lastAttemptAtMillis: Long,
)

/**
 * Device hardening LifeLens has ever tried to apply (schema v3, Milestone 3 stage 4). A row is
 * written BEFORE the OS call, so hardening the OS applied is always listed even if the process
 * died before recording the outcome. [restriction] is a `Hardening.auditKey`. [wanted] is true
 * while the parent wants it on; rows are never deleted, so recovery always knows what to lift.
 */
@Entity(tableName = "hardening_ledger")
data class HardeningLedgerEntity(
    @PrimaryKey val restriction: String,
    val wanted: Boolean,
    val firstAttemptAtMillis: Long,
    val updatedAtMillis: Long,
)

enum class RecoveryPhase {
    /** Recovery authenticated and stored restrictions cleared; reconcile must not re-suspend. */
    IN_PROGRESS,

    /** Suspensions lifted and Device Owner removed. */
    COMPLETED,
}

/** Single-row marker for the recovery flow (schema v2). No row = recovery never started. */
@Entity(tableName = "recovery_state")
data class RecoveryStateEntity(
    @PrimaryKey val id: Int = SINGLE_ROW_ID,
    val phase: RecoveryPhase,
    val startedAtMillis: Long,
    val updatedAtMillis: Long,
    val detail: String? = null,
) {
    companion object {
        const val SINGLE_ROW_ID = 0
    }
}

/**
 * Append-only record of every policy action and its real outcome.
 * Must never contain biometric data (images, embeddings, per-person age estimates).
 *
 * Schema v4 (Milestone 3, stage 6): a refused attempt that repeats one already logged in the
 * current run of refusals is counted on that row instead of adding a new one (see
 * [AuditLogDao.insert]). [timestampMillis] is then the first attempt, [lastTimestampMillis] the
 * latest and [repeatCount] how many there were. For any other entry, [repeatCount] is 1 and
 * [lastTimestampMillis] equals [timestampMillis].
 */
@Entity(tableName = "audit_log", indices = [Index("timestampMillis")])
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val action: String,
    val packageName: String?,
    val outcome: String,
    val detail: String?,
    @ColumnInfo(defaultValue = "1") val repeatCount: Int = 1,
    @ColumnInfo(defaultValue = "0") val lastTimestampMillis: Long = timestampMillis,
)
