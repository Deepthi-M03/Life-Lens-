package com.lifelens.core.security.attempts

import com.lifelens.core.common.time.BootCounter
import com.lifelens.core.common.time.ElapsedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AttemptLimiterTest {

    private var elapsed = 1_000_000L
    private var boot: Int? = 7
    private val store = MemoryStore()
    private val elapsedClock = ElapsedClock { elapsed }
    private val bootCounter = BootCounter { boot }

    /** A fresh limiter over the same store, as after an app restart. */
    private fun limiter() = AttemptLimiter(store, elapsedClock, bootCounter)

    private fun AttemptLimiter.fail() = attempt { false }

    @Test
    fun `five free failures, then escalating lockouts`() {
        val l = limiter()
        repeat(5) { assertEquals(AttemptResult.Rejected(it + 1, 0), l.fail()) }

        assertEquals(AttemptResult.Rejected(6, 30_000), l.fail())
        assertEquals(AttemptResult.LockedOut(30_000), l.fail())

        elapsed += 30_000
        assertEquals(AttemptResult.Rejected(7, 60_000), l.fail())
        elapsed += 60_000
        assertEquals(AttemptResult.Rejected(8, 5 * 60_000), l.fail())
        elapsed += 5 * 60_000
        assertEquals(AttemptResult.Rejected(9, 15 * 60_000), l.fail())
        elapsed += 15 * 60_000
        assertEquals(AttemptResult.Rejected(10, 60 * 60_000), l.fail())
        elapsed += 60 * 60_000
        assertEquals(AttemptResult.Rejected(11, 60 * 60_000), l.fail()) // capped, never permanent
    }

    @Test
    fun `lockout does not run the check at all`() {
        val l = limiter()
        repeat(6) { l.fail() }
        var checked = false

        val result = l.attempt { checked = true; true }

        assertTrue(result is AttemptResult.LockedOut)
        assertEquals(false, checked)
    }

    @Test
    fun `success resets the count`() {
        val l = limiter()
        repeat(4) { l.fail() }

        assertEquals(AttemptResult.Success, l.attempt { true })
        assertEquals(0, l.failures())
        assertEquals(AttemptResult.Rejected(1, 0), l.fail())
    }

    @Test
    fun `failure is saved before the secret is checked`() {
        val l = limiter()
        var countDuringCheck = -1

        l.attempt { countDuringCheck = store.state!!.failures; false }

        assertEquals(1, countDuringCheck)
    }

    @Test
    fun `killing the app during the check still costs the attempt`() {
        repeat(5) { limiter().fail() }

        // The process dies inside the check (simulated by an exception escaping it).
        assertThrows(IllegalStateException::class.java) { limiter().attempt { error("process killed") } }

        val restarted = limiter()
        assertEquals(6, restarted.failures())
        assertEquals(30_000, restarted.remainingLockoutMillis())
    }

    @Test
    fun `count and lockout survive an app restart`() {
        repeat(6) { limiter().fail() }
        elapsed += 10_000

        assertEquals(20_000, limiter().remainingLockoutMillis())
    }

    @Test
    fun `reboot restarts a running lockout instead of clearing it`() {
        repeat(6) { limiter().fail() }
        elapsed += 25_000 // 5 s left

        // Reboot: elapsed restarts near zero, boot count goes up.
        elapsed = 12_000
        boot = 8

        assertEquals(30_000, limiter().remainingLockoutMillis())
        elapsed += 10_000
        assertEquals(20_000, limiter().remainingLockoutMillis()) // counts down within the new boot
    }

    @Test
    fun `reboot is detected from the elapsed clock when boot count is unavailable`() {
        boot = null
        repeat(6) { limiter().fail() }

        elapsed = 5_000 // went backwards: must be a new boot
        assertEquals(30_000, limiter().remainingLockoutMillis())
    }

    @Test
    fun `reboot is detected from the boot count even if uptime is now larger`() {
        repeat(6) { limiter().fail() }

        elapsed += 10 * 60 * 60_000 // long uptime in the new boot
        boot = 8
        assertEquals(30_000, limiter().remainingLockoutMillis())
    }

    @Test
    fun `an expired lockout allows the next attempt`() {
        val l = limiter()
        repeat(6) { l.fail() }
        elapsed += 30_000

        assertEquals(0, l.remainingLockoutMillis())
        assertEquals(AttemptResult.Success, l.attempt { true })
    }

    @Test
    fun `unreadable state fails closed`() {
        store.broken = true
        assertThrows(IllegalStateException::class.java) { limiter().attempt { true } }
    }

    private class MemoryStore : AttemptStateStore {
        var state: AttemptState? = null
        var broken = false
        override fun read(): AttemptState? = if (broken) error("corrupt") else state
        override fun write(state: AttemptState) {
            this.state = state
        }
    }
}
