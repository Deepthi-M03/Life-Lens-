package com.lifelens.app.data

import com.lifelens.app.di.IoDispatcher
import com.lifelens.core.common.log.LifeLensLog
import com.lifelens.core.common.time.Clock
import com.lifelens.core.database.AppPolicyDao
import com.lifelens.core.database.AppPolicyEntity
import com.lifelens.core.database.AuditLogDao
import com.lifelens.core.database.AuditLogEntity
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.database.RecoveryStateDao
import com.lifelens.core.database.SuspensionLedgerDao
import com.lifelens.core.security.session.ParentSessionGate
import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.RejectionReason
import com.lifelens.device.policy.SuspensionOutcome
import com.lifelens.device.policy.SuspensionState
import com.lifelens.device.policy.UninstallBlockOutcome
import com.lifelens.device.policy.UninstallBlockState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface RestrictionResult {
    data object Applied : RestrictionResult
    data class Rejected(val reason: RejectionReason) : RestrictionResult
    data object NotDeviceOwner : RestrictionResult
    data class Failed(val message: String) : RestrictionResult

    /** No active parent session: nothing was attempted. */
    data object AuthRequired : RestrictionResult

    /** Recovery has started: restrictions can no longer be changed. Nothing was attempted. */
    data object RecoveryInProgress : RestrictionResult
}

sealed interface ReconcileReport {
    data object NotDeviceOwner : ReconcileReport

    /** Recovery has started, so stored restrictions are not re-applied. */
    data object RecoveryInProgress : ReconcileReport
    /**
     * [notInstalled]: restricted apps that are currently uninstalled; skipped, not failures.
     * [uninstallBlocksApplied]: restricted apps whose missing uninstall block was added.
     */
    data class Done(
        val checked: Int,
        val reapplied: Int,
        val failed: Int,
        val notInstalled: Int = 0,
        val uninstallBlocksApplied: Int = 0,
    ) : ReconcileReport
}

/**
 * Coordinates the OS (via [DeviceOwnerController]), the stored policy and the audit log.
 *
 * Invariants:
 * - Every change ([setRestricted]) requires an active parent session, checked HERE (not in the
 *   UI) inside the lock, before anything reaches the OS. Without one: [RestrictionResult.AuthRequired].
 * - [reconcile] needs no session: it only re-applies restrictions already stored, so it can
 *   only make the device stricter, and it must work at startup with nobody present.
 * - Every package is written to the suspension ledger BEFORE the OS is asked to suspend it, so
 *   recovery can always find it, even if the process dies right after the OS call.
 * - Once recovery has started, nothing is suspended or re-suspended.
 * - A policy is stored as "restricted" only after the OS confirmed the suspension.
 * - A restricted app is also blocked from being uninstalled (so it can't be reinstalled
 *   unrestricted). The ledger entry written before suspending covers the block too. If the
 *   block fails, the suspension still stands; the failure is audited and [reconcile] retries.
 * - Every attempt, including refusals and failures, is written to the audit log.
 */
@Singleton
class PolicyRepository @Inject constructor(
    private val controller: DeviceOwnerController,
    private val policyDao: AppPolicyDao,
    private val auditDao: AuditLogDao,
    private val ledgerDao: SuspensionLedgerDao,
    private val recoveryDao: RecoveryStateDao,
    private val sessionGate: ParentSessionGate,
    private val clock: Clock,
    private val lock: PolicyLock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {
    private val mutex get() = lock.mutex

    fun observeRestrictedPackages(): Flow<Set<String>> =
        policyDao.observeAll().map { list -> list.filter { it.restricted }.map { it.packageName }.toSet() }

    fun observeAudit(limit: Int = 200): Flow<List<AuditLogEntity>> = auditDao.observeRecent(limit)

    suspend fun setRestricted(packageName: String, restricted: Boolean): RestrictionResult =
        withContext(io) {
            mutex.withLock {
                val action = if (restricted) ACTION_SUSPEND else ACTION_UNSUSPEND
                if (!sessionGate.isActive()) {
                    audit(action, packageName, OUTCOME_AUTH_REQUIRED, null)
                    return@withLock RestrictionResult.AuthRequired
                }
                if (recoveryInProgress()) {
                    audit(action, packageName, OUTCOME_RECOVERY_IN_PROGRESS, null)
                    return@withLock RestrictionResult.RecoveryInProgress
                }
                if (restricted) ledgerDao.recordAttempt(packageName, clock.nowMillis())
                when (val outcome = controller.setSuspended(listOf(packageName), restricted)) {
                    SuspensionOutcome.NotDeviceOwner -> {
                        audit(action, packageName, OUTCOME_NOT_DEVICE_OWNER, null)
                        RestrictionResult.NotDeviceOwner
                    }
                    is SuspensionOutcome.Failed -> {
                        val message = "${outcome.error.javaClass.simpleName}: ${outcome.error.message}"
                        audit(action, packageName, OUTCOME_FAILED, message)
                        RestrictionResult.Failed(message)
                    }
                    is SuspensionOutcome.Completed -> {
                        val reason = outcome.rejected[packageName]
                        when {
                            packageName in outcome.applied -> {
                                storePolicy(packageName, restricted)
                                audit(action, packageName, OUTCOME_APPLIED, null)
                                applyUninstallBlock(packageName, blocked = restricted)
                                RestrictionResult.Applied
                            }
                            reason != null -> {
                                // An app that was uninstalled can no longer be restricted: clear its policy.
                                if (!restricted && reason == RejectionReason.NOT_INSTALLED) {
                                    storePolicy(packageName, false)
                                    applyUninstallBlock(packageName, blocked = false)
                                }
                                audit(action, packageName, OUTCOME_REJECTED, reason.name)
                                RestrictionResult.Rejected(reason)
                            }
                            else -> {
                                audit(action, packageName, OUTCOME_FAILED, "No result reported for package")
                                RestrictionResult.Failed("No result reported for $packageName")
                            }
                        }
                    }
                }
            }
        }

    /**
     * Re-applies suspension for every stored restriction the OS no longer reports as suspended,
     * and the uninstall block where it is missing (including restrictions made before uninstall
     * blocking existed). A restricted app that is currently uninstalled is skipped (the policy is
     * kept so the restriction returns if the app is reinstalled) and is not audited as a failure.
     * Runs at startup, on boot, after package changes and periodically (see `guard`).
     */
    suspend fun reconcile(): ReconcileReport = withContext(io) {
        mutex.withLock {
            if (recoveryInProgress()) {
                LifeLensLog.w(TAG, "Reconcile skipped: recovery in progress")
                return@withLock ReconcileReport.RecoveryInProgress
            }
            if (!controller.isDeviceOwner()) {
                LifeLensLog.w(TAG, "Reconcile skipped: not Device Owner")
                return@withLock ReconcileReport.NotDeviceOwner
            }
            val restricted = policyDao.restricted()
            var reapplied = 0
            var failed = 0
            var notInstalled = 0
            var blocksApplied = 0
            for (policy in restricted) {
                val pkg = policy.packageName
                val state = controller.suspensionState(pkg)
                if (state == SuspensionState.NotInstalled) { notInstalled++; continue }
                if (state != SuspensionState.Suspended) {
                    ledgerDao.recordAttempt(pkg, clock.nowMillis())
                    val outcome = controller.setSuspended(listOf(pkg), suspended = true)
                    if (outcome is SuspensionOutcome.Completed && pkg in outcome.applied) {
                        reapplied++
                        audit(ACTION_RECONCILE, pkg, OUTCOME_APPLIED, null)
                    } else {
                        failed++
                        audit(ACTION_RECONCILE, pkg, OUTCOME_FAILED, outcome.toString())
                    }
                }
                if (controller.uninstallBlockState(pkg) != UninstallBlockState.Blocked) {
                    ledgerDao.recordAttempt(pkg, clock.nowMillis())
                    val outcome = controller.setUninstallBlocked(pkg, blocked = true)
                    if (outcome == UninstallBlockOutcome.Applied) {
                        blocksApplied++
                        audit(ACTION_RECONCILE, pkg, OUTCOME_APPLIED, DETAIL_UNINSTALL_BLOCK)
                    } else {
                        failed++
                        audit(ACTION_RECONCILE, pkg, OUTCOME_FAILED, "$DETAIL_UNINSTALL_BLOCK: ${blockLabel(outcome)}")
                    }
                }
            }
            LifeLensLog.i(
                TAG,
                "Reconcile: checked=${restricted.size} reapplied=$reapplied failed=$failed " +
                    "notInstalled=$notInstalled uninstallBlocksApplied=$blocksApplied",
            )
            ReconcileReport.Done(
                checked = restricted.size,
                reapplied = reapplied,
                failed = failed,
                notInstalled = notInstalled,
                uninstallBlocksApplied = blocksApplied,
            )
        }
    }

    /** Blocks or allows uninstalling [pkg] and audits the real outcome. Never throws. */
    private suspend fun applyUninstallBlock(pkg: String, blocked: Boolean) {
        val outcome = controller.setUninstallBlocked(pkg, blocked)
        val action = if (blocked) ACTION_BLOCK_UNINSTALL else ACTION_UNBLOCK_UNINSTALL
        if (outcome == UninstallBlockOutcome.Applied) {
            audit(action, pkg, OUTCOME_APPLIED, null)
        } else {
            audit(action, pkg, OUTCOME_FAILED, blockLabel(outcome))
            LifeLensLog.w(TAG, "$action $pkg: ${blockLabel(outcome)}")
        }
    }

    private suspend fun recoveryInProgress(): Boolean = recoveryDao.get()?.phase == RecoveryPhase.IN_PROGRESS

    private suspend fun storePolicy(packageName: String, restricted: Boolean) {
        val existing = policyDao.get(packageName)
        policyDao.upsert(
            AppPolicyEntity(
                packageName = packageName,
                restricted = restricted,
                minimumAgeGroup = existing?.minimumAgeGroup,
                updatedAtMillis = clock.nowMillis(),
            ),
        )
    }

    private suspend fun audit(action: String, packageName: String?, outcome: String, detail: String?) {
        auditDao.insert(
            AuditLogEntity(
                timestampMillis = clock.nowMillis(),
                action = action,
                packageName = packageName,
                outcome = outcome,
                detail = detail,
            ),
        )
    }

    companion object {
        private const val TAG = "PolicyRepository"
        const val ACTION_SUSPEND = "SUSPEND"
        const val ACTION_UNSUSPEND = "UNSUSPEND"
        const val ACTION_RECONCILE = "RECONCILE"
        const val ACTION_BLOCK_UNINSTALL = "BLOCK_UNINSTALL"
        const val ACTION_UNBLOCK_UNINSTALL = "UNBLOCK_UNINSTALL"
        const val DETAIL_UNINSTALL_BLOCK = "uninstall block"
        const val OUTCOME_APPLIED = "APPLIED"
        const val OUTCOME_REJECTED = "REJECTED"
        const val OUTCOME_NOT_DEVICE_OWNER = "NOT_DEVICE_OWNER"
        const val OUTCOME_FAILED = "FAILED"
        const val OUTCOME_AUTH_REQUIRED = "AUTH_REQUIRED"
        const val OUTCOME_RECOVERY_IN_PROGRESS = "RECOVERY_IN_PROGRESS"
    }
}

/** Fixed audit labels (class names are renamed by R8 in release builds). */
internal fun blockLabel(outcome: UninstallBlockOutcome): String = when (outcome) {
    UninstallBlockOutcome.Applied -> "APPLIED"
    UninstallBlockOutcome.NotDeviceOwner -> "NOT_DEVICE_OWNER"
    UninstallBlockOutcome.NotInstalled -> "NOT_INSTALLED"
    is UninstallBlockOutcome.Failed -> "FAILED: ${outcome.message}"
}
