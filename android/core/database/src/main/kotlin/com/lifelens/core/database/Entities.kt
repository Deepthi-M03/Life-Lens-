package com.lifelens.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The parent's intent for one app. The OS suspension state is reconciled against this. */
@Entity(tableName = "app_policy")
data class AppPolicyEntity(
    @PrimaryKey val packageName: String,
    val restricted: Boolean,
    /** Placeholder for Milestone 4 (age-group rules). Null = no age rule. */
    val minimumAgeGroup: String? = null,
    val updatedAtMillis: Long,
)

/**
 * Append-only record of every policy action and its real outcome.
 * Must never contain biometric data (images, embeddings, per-person age estimates).
 */
@Entity(tableName = "audit_log", indices = [Index("timestampMillis")])
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val action: String,
    val packageName: String?,
    val outcome: String,
    val detail: String?,
)
