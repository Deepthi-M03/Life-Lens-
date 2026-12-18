package com.lifelens.core.security.session

import com.lifelens.core.common.time.ElapsedClock

/**
 * Short-lived proof that the parent entered the PIN. Held in memory only, so it ends with the
 * process or a reboot, and timed with [ElapsedClock], so changing the clock cannot extend it.
 *
 * A session can only be started from inside :core:security ([start] is internal), i.e. after a
 * successful PIN check. Policy code calls [isActive] itself rather than trusting the caller.
 * Recovery never uses a session; it always re-verifies a secret.
 */
class ParentSessionManager(
    private val elapsedClock: ElapsedClock,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) : ParentSessionGate {
    init {
        require(timeoutMillis > 0)
    }

    private var startedAt: Long? = null

    @Synchronized
    internal fun start() {
        startedAt = elapsedClock.elapsedMillis()
    }

    @Synchronized
    override fun isActive(): Boolean = remainingMillis() > 0

    @Synchronized
    fun remainingMillis(): Long {
        val start = startedAt ?: return 0
        val now = elapsedClock.elapsedMillis()
        val remaining = if (now < start) 0 else timeoutMillis - (now - start)
        if (remaining <= 0) startedAt = null
        return remaining.coerceAtLeast(0)
    }

    /** Ends the session now: "Lock" button, app sent to background, screen off. */
    @Synchronized
    fun lock() {
        startedAt = null
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5 * 60_000L
    }
}
