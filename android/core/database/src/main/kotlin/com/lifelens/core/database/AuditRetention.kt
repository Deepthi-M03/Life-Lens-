package com.lifelens.core.database

/**
 * How much of the audit log is kept (Milestone 3, stage 6). Two groups:
 *
 * - **Security and recovery** entries are **never deleted**: every `RECOVERY` entry (including
 *   wrong PIN or recovery code), every phone-protection change (`HARDEN`, `UNHARDEN`), and every
 *   attempt refused because no parent was signed in or recovery had started.
 * - **Routine** entries (restricting and unrestricting apps, re-checks): the newest
 *   [ROUTINE_LIMIT] are kept, by write order.
 *
 * What keeps the security group small: a refused attempt ([REFUSAL_OUTCOMES]) that repeats one
 * already logged in the current run of refusals is counted on that row rather than added (see
 * [AuditLogDao.insert]). Refusals are the only security entries anyone can cause without the
 * parent's secret, for example by tapping "Lift restrictions" during a PIN lockout. So the group
 * grows by one row per distinct kind of refusal per run, plus entries that need the secret
 * (recovery started or finished, protections changed) or follow from them (recovery resumed
 * after a restart).
 *
 * Trimming never loses an app recovery must lift: see [AuditLogDao.trim].
 *
 * The names mirror the constants in the app module (`PolicyRepository`, `RecoveryCoordinator`);
 * a test there fails if they drift apart.
 */
object AuditRetention {
    const val ROUTINE_LIMIT = 1000

    val KEPT_ACTIONS = listOf("RECOVERY", "HARDEN", "UNHARDEN")
    val KEPT_OUTCOMES = listOf("AUTH_REQUIRED", "RECOVERY_IN_PROGRESS")

    /** Refused attempts. All of them are in the kept group (see [isRefusal]). */
    val REFUSAL_OUTCOMES = listOf("NOT_AUTHORIZED", "AUTH_REQUIRED", "RECOVERY_IN_PROGRESS")

    /** Routine actions whose package recovery treats as possibly restricted. */
    val LIFT_ACTIONS = listOf("SUSPEND", "RECONCILE", "BLOCK_UNINSTALL")

    fun isKept(action: String, outcome: String): Boolean = action in KEPT_ACTIONS || outcome in KEPT_OUTCOMES

    /** A refused attempt that may be counted on an earlier identical row. Only ever a kept entry. */
    fun isRefusal(action: String, outcome: String): Boolean = outcome in REFUSAL_OUTCOMES && isKept(action, outcome)
}
