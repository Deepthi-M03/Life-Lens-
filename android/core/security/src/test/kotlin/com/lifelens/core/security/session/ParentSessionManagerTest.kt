package com.lifelens.core.security.session

import com.lifelens.core.common.time.ElapsedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentSessionManagerTest {

    private var elapsed = 50_000L
    private val sessions = ParentSessionManager(ElapsedClock { elapsed }, timeoutMillis = 300_000)

    @Test
    fun `no session until one is started`() {
        assertFalse(sessions.isActive())
        assertEquals(0, sessions.remainingMillis())
    }

    @Test
    fun `session lasts exactly the timeout`() {
        sessions.start()
        elapsed += 299_999
        assertTrue(sessions.isActive())
        assertEquals(1, sessions.remainingMillis())

        elapsed += 1
        assertFalse(sessions.isActive())
    }

    @Test
    fun `an expired session stays expired`() {
        sessions.start()
        elapsed += 300_000
        assertFalse(sessions.isActive())

        elapsed -= 1 // even if the clock reading were to step back
        assertFalse(sessions.isActive())
    }

    @Test
    fun `lock ends the session immediately`() {
        sessions.start()
        sessions.lock()
        assertFalse(sessions.isActive())
    }

    @Test
    fun `restarting re-arms the full timeout`() {
        sessions.start()
        elapsed += 200_000
        sessions.start()
        elapsed += 200_000
        assertTrue(sessions.isActive())
    }

    @Test
    fun `elapsed clock going backwards ends the session`() {
        sessions.start()
        elapsed -= 1
        assertFalse(sessions.isActive())
    }

    @Test
    fun `a new process has no session`() {
        sessions.start()
        val afterRestart = ParentSessionManager(ElapsedClock { elapsed })
        assertFalse(afterRestart.isActive())
    }
}
