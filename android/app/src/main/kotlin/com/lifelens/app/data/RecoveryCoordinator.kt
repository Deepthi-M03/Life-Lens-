package com.lifelens.app.data

import com.lifelens.app.di.IoDispatcher
import com.lifelens.core.common.log.LifeLensLog
import com.lifelens.core.common.time.Clock
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.database.AppPolicyDao
import com.lifelens.core.database.AuditLogDao
import com.lifelens.core.database.AuditLogEntity
import com.lifelens.core.database.HardeningLedgerDao
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.database.RecoveryStateDao
import com.lifelens.core.database.RecoveryStateEntity
import com.lifelens.core.database.SuspensionLedgerDao
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.auth.ParentAuthenticator
import com.lifelens.core.security.session.ParentSessionManager
import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.Hardening
import com.lifelens.device.policy.HardeningOutcome
import com.lifelens.device.policy.HardeningState
import com.lifelens.device.policy.OwnerRemoval
import com.lifelens.device.policy.SuspensionState
import com.lifelens.device.policy.UninstallBlockOutcome
import com.lifelens.device.policy.UninstallBlockState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface RecoveryResult {
    /** The PIN or recovery code was not accepted (wrong, locked out, not set up, unavailable). Nothing changed. */
    data class NotAuthorized(val auth: AuthResult) : RecoveryResult

    /**
     * Recovery has started but these packages are still suspended or still blocked from being
     * uninstalled, or these device protections (listed as "protection: <key>") are still on, so
     * Device Owner was KEPT (removing it now could leave them stuck: none of them can be lifted
     * once LifeLens is no longer Device Owner). Recovery stays in progress; try again.
     */
    data class AppsStillRestricted(val packages: Set<String>) : RecoveryResult

    /** Every restriction is lifted, but Android did not remove Device Owner. Recovery stays in progress; try again. */
    data class DeviceOwnerKept(val message: String) : RecoveryResult

    /** Every restriction is lifted and LifeLens is no longer Device Owner. It can now be uninstalled. */
    data class Completed(val deviceOwnerWasAlreadyGone: Boolean) : RecoveryResult
}

sealed interface RecoveryResume {
    data object NothingToResume : RecoveryResume

    /** An interrupted recovery was continued: restrictions lifted again. [stillRestricted] is empty on success. */
    data class AppsLifted(val stillRestricted: Set<String>) : RecoveryResume

    /** Device Owner had already been removed before the restart; recovery is now recorded as complete. */
    data object MarkedCompleted : RecoveryResume
}

/**
 * Safe removal of LifeLens: lift every restriction, verify, and only then give up Device Owner.
 *
 * - Needs the PIN or the recovery code, verified right here. It never needs (or accepts) a
 *   parent session, so a lost session, a locked-out PIN or a lost Keystore key cannot block it:
 *   the recovery code works on its own.
 * - The IN_PROGRESS marker is written first, under the same lock as every policy change, so
 *   nothing can suspend an app again once recovery has started (see PolicyRepository).
 * - Apps to lift = suspension ledger ∪ stored restrictions ∪ every package ever suspended or
 *   re-suspended according to the audit log (this covers M1 suspensions made before the
 *   ledger existed). Lifting an app that is not suspended is harmless.
 * - Every one of those apps is also unblocked for uninstalling (an uninstall block outlives
 *   Device Owner and would leave the app impossible to uninstall).
 * - Every device-hardening item is turned off too (all of them, whatever the ledger says, so a
 *   lost ledger can't leave one behind), and the ledger records that none is wanted any more.
 * - Device Owner is removed only when every one of those apps is verified not suspended and
 *   not uninstall-blocked, and every hardening item is verified off.
 *   Otherwise Device Owner is kept so the remaining apps can still be lifted, and recovery can
 *   be retried.
 * - After a crash or reboot, [resumeAfterRestart] keeps lifting restrictions without any
 *   secret (it can only relax the device), but never removes Device Owner on its own.
 */
@Singleton
class RecoveryCoordinator @Inject constructor(
    private val controller: DeviceOwnerController,
    private val authenticator: ParentAuthenticator,
    private val sessions: ParentSessionManager,
    private val policyDao: AppPolicyDao,
    private val auditDao: AuditLogDao,
    private val ledgerDao: SuspensionLedgerDao,
    private val recoveryDao: RecoveryStateDao,
    private val hardeningDao: HardeningLedgerDao,
    private val clock: Clock,
    private val elapsedClock: ElapsedClock,
    private val lock: PolicyLock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {

    /** The recovery marker (null = recovery never started). For display only. */
    suspend fun currentState(): RecoveryStateEntity? = withContext(io) { recoveryDao.get() }

    /** Runs recovery. [secret] is zeroed before this returns. Slow (PBKDF2): call from a coroutine. */
    suspend fun recover(method: AuthMethod, secret: CharArray): RecoveryResult = withContext(io) {
        val auth = try {
            when (method) {
                AuthMethod.PIN -> authenticator.verifyPin(secret)
                AuthMethod.RECOVERY_CODE -> authenticator.verifyRecoveryCode(secret)
            }
        } finally {
            secret.fill('\u0000')
        }
        if (auth !is AuthResult.Success || !auth.authorization.consume(elapsedClock)) {
            audit(OUTCOME_NOT_AUTHORIZED, "${method.name}: ${auditLabel(auth)}")
            return@withContext RecoveryResult.NotAuthorized(auth)
        }
        lock.mutex.withLock { recoverLocked(method) }
    }

    /** Called at app start. Continues an interrupted recovery; never removes Device Owner by itself. */
    suspend fun resumeAfterRestart(): RecoveryResume = withContext(io) {
        lock.mutex.withLock {
            val state = recoveryDao.get()
            if (state?.phase != RecoveryPhase.IN_PROGRESS) return@withLock RecoveryResume.NothingToResume
            if (!controller.isDeviceOwner()) {
                complete(state.startedAtMillis, "Device Owner was already removed (confirmed after restart)")
                return@withLock RecoveryResume.MarkedCompleted
            }
            val still = liftEverything()
            setInProgress(state.startedAtMillis, if (still.isEmpty()) DETAIL_AWAITING_REMOVAL else stillRestrictedDetail(still))
            audit(OUTCOME_RESUMED, "still restricted: ${still.size}")
            LifeLensLog.w(TAG, "Interrupted recovery resumed: still restricted=${still.size}")
            RecoveryResume.AppsLifted(still)
        }
    }

    private suspend fun recoverLocked(method: AuthMethod): RecoveryResult {
        sessions.lock()
        val existing = recoveryDao.get()
        val startedAt = existing?.takeIf { it.phase == RecoveryPhase.IN_PROGRESS }?.startedAtMillis ?: clock.nowMillis()
        setInProgress(startedAt, "started with ${method.name}")
        audit(OUTCOME_STARTED, method.name)
        LifeLensLog.w(TAG, "Recovery started with $method")

        if (!controller.isDeviceOwner()) {
            policyDao.clearAllRestrictions(clock.nowMillis())
            hardeningDao.unwantAll(clock.nowMillis())
            complete(startedAt, "LifeLens was not Device Owner")
            return RecoveryResult.Completed(deviceOwnerWasAlreadyGone = true)
        }

        val still = liftEverything()
        if (still.isNotEmpty()) {
            setInProgress(startedAt, stillRestrictedDetail(still))
            audit(OUTCOME_APPS_STILL_RESTRICTED, still.joinToString(","))
            LifeLensLog.e(TAG, "Recovery stopped before removing Device Owner: ${still.size} app(s) still restricted")
            return RecoveryResult.AppsStillRestricted(still)
        }
        setInProgress(startedAt, DETAIL_AWAITING_REMOVAL)

        return when (val removal = controller.clearDeviceOwner()) {
            OwnerRemoval.Removed -> {
                complete(startedAt, "Device Owner removed")
                RecoveryResult.Completed(deviceOwnerWasAlreadyGone = false)
            }
            OwnerRemoval.NotDeviceOwner -> {
                complete(startedAt, "LifeLens was not Device Owner")
                RecoveryResult.Completed(deviceOwnerWasAlreadyGone = true)
            }
            is OwnerRemoval.Failed -> {
                setInProgress(startedAt, "Device Owner not removed: ${removal.message}")
                audit(OUTCOME_OWNER_NOT_REMOVED, removal.message)
                RecoveryResult.DeviceOwnerKept(removal.message)
            }
        }
    }

    /**
     * Lifts every restriction LifeLens may have made (suspension, uninstall block and device
     * hardening); returns what is still in force afterwards: package names, and
     * "protection: <key>" for hardening.
     */
    private suspend fun liftEverything(): Set<String> {
        val candidates = sortedSetOf<String>().apply {
            ledgerDao.all().mapTo(this) { it.packageName }
            policyDao.restricted().mapTo(this) { it.packageName }
            addAll(
                auditDao.packagesWithActions(
                    listOf(PolicyRepository.ACTION_SUSPEND, PolicyRepository.ACTION_RECONCILE, PolicyRepository.ACTION_BLOCK_UNINSTALL),
                ),
            )
        }
        // Stored policy first, so nothing can be re-suspended from it even if we stop halfway.
        policyDao.clearAllRestrictions(clock.nowMillis())
        if (candidates.isNotEmpty()) {
            val outcome = controller.setSuspended(candidates, suspended = false)
            LifeLensLog.i(TAG, "Recovery lift of ${candidates.size} app(s): $outcome")
            val unblockFailures = candidates.filter { controller.setUninstallBlocked(it, blocked = false) != UninstallBlockOutcome.Applied }
            LifeLensLog.i(TAG, "Recovery uninstall unblock of ${candidates.size} app(s): failed=$unblockFailures")
        }
        // Device hardening: every item, not only those in the ledger; turning off is harmless.
        hardeningDao.unwantAll(clock.nowMillis())
        val hardeningLeft = Hardening.entries.filter { h ->
            val outcome = controller.setHardening(h, on = false)
            // Unknown counts as still on: Device Owner must not go while we cannot tell.
            controller.hardeningState(h) != HardeningState.Off || outcome != HardeningOutcome.Applied
        }
        if (hardeningLeft.isNotEmpty()) LifeLensLog.e(TAG, "Recovery could not lift hardening: ${hardeningLeft.map { it.auditKey }}")
        val appsLeft = candidates.filterTo(sortedSetOf()) { pkg ->
            when (controller.suspensionState(pkg)) {
                // Uninstalled: nothing to lift, and nothing left that could be stuck.
                SuspensionState.NotInstalled -> false
                // Unknown is treated as still restricted: Device Owner must not go while we cannot tell.
                SuspensionState.Suspended, is SuspensionState.Unknown -> true
                SuspensionState.NotSuspended -> when (controller.uninstallBlockState(pkg)) {
                    UninstallBlockState.NotBlocked -> false
                    UninstallBlockState.Blocked, is UninstallBlockState.Unknown -> true
                }
            }
        }
        return appsLeft.apply { hardeningLeft.mapTo(this) { "$HARDENING_PREFIX${it.auditKey}" } }
    }

    private suspend fun complete(startedAt: Long, detail: String) {
        ledgerDao.clear()
        recoveryDao.upsert(RecoveryStateEntity(phase = RecoveryPhase.COMPLETED, startedAtMillis = startedAt, updatedAtMillis = clock.nowMillis(), detail = detail))
        audit(OUTCOME_COMPLETED, detail)
        LifeLensLog.w(TAG, "Recovery complete: $detail")
    }

    private suspend fun setInProgress(startedAt: Long, detail: String) {
        recoveryDao.upsert(RecoveryStateEntity(phase = RecoveryPhase.IN_PROGRESS, startedAtMillis = startedAt, updatedAtMillis = clock.nowMillis(), detail = detail))
    }

    private fun stillRestrictedDetail(still: Set<String>) = "still restricted: ${still.joinToString(", ")}"

    private suspend fun audit(outcome: String, detail: String?) {
        auditDao.insert(AuditLogEntity(timestampMillis = clock.nowMillis(), action = ACTION_RECOVERY, packageName = null, outcome = outcome, detail = detail))
    }

    /**
     * Fixed labels for the audit log. Not `javaClass.simpleName`: R8 shortens class names in
     * release builds, which turned "Wrong" into "g" (found on the release-build emulator run).
     */
    private fun auditLabel(auth: AuthResult): String = when (auth) {
        is AuthResult.Success -> "AUTHORIZATION_EXPIRED"
        is AuthResult.Wrong -> "WRONG"
        is AuthResult.LockedOut -> "LOCKED_OUT"
        AuthResult.NotSetUp -> "NOT_SET_UP"
        is AuthResult.Unavailable -> "UNAVAILABLE_${auth.reason.name}"
        AuthResult.Malformed -> "MALFORMED"
    }

    companion object {
        private const val TAG = "Recovery"
        const val ACTION_RECOVERY = "RECOVERY"

        /** Marks a hardening item in the "still restricted" set, e.g. "protection: no_safe_boot". */
        const val HARDENING_PREFIX = "protection: "
        const val OUTCOME_NOT_AUTHORIZED = "NOT_AUTHORIZED"
        const val OUTCOME_STARTED = "STARTED"
        const val OUTCOME_RESUMED = "RESUMED"
        const val OUTCOME_APPS_STILL_RESTRICTED = "APPS_STILL_RESTRICTED"
        const val OUTCOME_OWNER_NOT_REMOVED = "OWNER_NOT_REMOVED"
        const val OUTCOME_COMPLETED = "COMPLETED"
        private const val DETAIL_AWAITING_REMOVAL = "all apps lifted; Device Owner not yet removed"
    }
}
