package com.lifelens.core.database

/**
 * How much of the audit log is kept (Milestone 3, stage 6). Two groups, each trimmed on its own,
 * so routine entries can never push security and recovery entries out:
 *
 * - **Kept** (security and recovery): every `RECOVERY` entry (including wrong PIN or recovery
 *   code), every phone-protection change (`HARDEN`, `UNHARDEN`), and every attempt refused because
 *   no parent was signed in or recovery had started. The newest [KEPT_LIMIT] are kept. Note
 *   that removal attempts refused during a PIN lockout are logged too, so hours of repeated
 *   attempts could push older entries of this group out (see docs/ThreatModel.md).
 * - **Routine**: everything else (restricting and unrestricting apps, re-checks). The newest
 *   [ROUTINE_LIMIT] are kept.
 *
 * Trimming never loses an app recovery must lift: see [AuditLogDao.trim].
 *
 * The names mirror the constants in the app module (`PolicyRepository`, `RecoveryCoordinator`);
 * a test there fails if they drift apart.
 */
object AuditRetention {
    const val ROUTINE_LIMIT = 1000
    const val KEPT_LIMIT = 5000

    val KEPT_ACTIONS = listOf("RECOVERY", "HARDEN", "UNHARDEN")
    val KEPT_OUTCOMES = listOf("AUTH_REQUIRED", "RECOVERY_IN_PROGRESS")

    /** Routine actions whose package recovery treats as possibly restricted. */
    val LIFT_ACTIONS = listOf("SUSPEND", "RECONCILE", "BLOCK_UNINSTALL")
}
