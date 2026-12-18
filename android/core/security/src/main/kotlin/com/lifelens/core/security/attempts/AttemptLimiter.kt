package com.lifelens.core.security.attempts

import com.lifelens.core.common.time.BootCounter
import com.lifelens.core.common.time.ElapsedClock

/**
 * Persisted attempt state for one secret (the PIN and the recovery code each have their own).
 *
 * [lockoutMillis] is the full lockout length set by the last failure, counted from
 * [anchorElapsedMillis] ([ElapsedClock]) in boot number [anchorBoot].
 */
data class AttemptState(
    val failures: Int,
    val lockoutMillis: Long,
    val anchorElapsedMillis: Long,
    val anchorBoot: Int?,
) {
    companion object {
        val INITIAL = AttemptState(failures = 0, lockoutMillis = 0, anchorElapsedMillis = 0, anchorBoot = null)
    }
}

/**
 * Durable storage for [AttemptState]. [write] must not return before the state is on disk,
 * because the limiter relies on the count being saved before a secret is checked.
 * [read] returns null only when nothing was ever stored; unreadable data must throw.
 */
interface AttemptStateStore {
    fun read(): AttemptState?
    fun write(state: AttemptState)
}

/** Free attempts, then escalating lockouts. Never wipes anything and never locks forever. */
class LockoutSchedule(
    private val freeAttempts: Int = 5,
    private val steps: List<Long> = listOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L),
) {
    init {
        require(freeAttempts >= 1 && steps.isNotEmpty() && steps.all { it > 0 })
    }

    /** Lockout that starts after the [failures]-th consecutive failure. */
    fun lockoutAfter(failures: Int): Long =
        if (failures <= freeAttempts) 0 else steps[minOf(failures - freeAttempts - 1, steps.lastIndex)]
}

sealed interface AttemptResult {
    data object Success : AttemptResult

    /** Wrong secret. [lockoutMillis] > 0 means further attempts are blocked for that long. */
    data class Rejected(val failures: Int, val lockoutMillis: Long) : AttemptResult

    /** Not checked at all: a lockout is running. */
    data class LockedOut(val remainingMillis: Long) : AttemptResult
}

/**
 * Limits guesses at a parent secret.
 *
 * - The failure is counted and saved BEFORE the secret is checked and cleared only after a
 *   successful check, so killing the app mid-check still costs an attempt.
 * - Lockouts are measured with [ElapsedClock], so changing the date in Settings has no effect.
 * - After a reboot (different boot count, or the elapsed clock went backwards) a running
 *   lockout starts again at its full length rather than being cleared.
 */
class AttemptLimiter(
    private val store: AttemptStateStore,
    private val elapsedClock: ElapsedClock,
    private val bootCounter: BootCounter,
    private val schedule: LockoutSchedule = LockoutSchedule(),
) {

    @Synchronized
    fun remainingLockoutMillis(): Long = remaining(store.read() ?: AttemptState.INITIAL)

    @Synchronized
    fun failures(): Int = (store.read() ?: AttemptState.INITIAL).failures

    /** Runs [check] unless locked out. [check] returns true if the secret was correct. */
    @Synchronized
    fun attempt(check: () -> Boolean): AttemptResult {
        val state = store.read() ?: AttemptState.INITIAL
        val remaining = remaining(state)
        if (remaining > 0) return AttemptResult.LockedOut(remaining)

        val now = elapsedClock.elapsedMillis()
        val boot = bootCounter.bootCount()
        val failures = state.failures.coerceAtLeast(0) + 1
        val pending = AttemptState(failures, schedule.lockoutAfter(failures), now, boot)
        store.write(pending)

        // If check() throws, the attempt stays counted.
        if (check()) {
            store.write(AttemptState(failures = 0, lockoutMillis = 0, anchorElapsedMillis = now, anchorBoot = boot))
            return AttemptResult.Success
        }
        return AttemptResult.Rejected(failures, pending.lockoutMillis)
    }

    private fun remaining(state: AttemptState): Long {
        if (state.lockoutMillis <= 0) return 0
        val now = elapsedClock.elapsedMillis()
        val boot = bootCounter.bootCount()
        val sameBoot = now >= state.anchorElapsedMillis &&
            (state.anchorBoot == null || boot == null || state.anchorBoot == boot)
        if (!sameBoot) {
            // Rebooted during the lockout: restart it from now at its full length.
            store.write(state.copy(anchorElapsedMillis = now, anchorBoot = boot))
            return state.lockoutMillis
        }
        return (state.lockoutMillis - (now - state.anchorElapsedMillis)).coerceAtLeast(0)
    }
}
