package com.lifelens.core.common.time

import android.os.SystemClock

/**
 * Monotonic time since boot (`SystemClock.elapsedRealtime`), including deep sleep.
 *
 * Use this, not [Clock], for anything security-relevant that measures durations (sessions,
 * lockouts): it cannot be changed from Settings. It restarts from zero on every reboot, so
 * durations that must survive a reboot also need [BootCounter].
 */
fun interface ElapsedClock {
    fun elapsedMillis(): Long

    companion object {
        val SYSTEM: ElapsedClock = ElapsedClock { SystemClock.elapsedRealtime() }
    }
}
