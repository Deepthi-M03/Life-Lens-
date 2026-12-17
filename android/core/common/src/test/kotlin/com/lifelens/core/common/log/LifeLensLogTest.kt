package com.lifelens.core.common.log

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class LifeLensLogTest {

    private val captured = mutableListOf<Triple<LifeLensLog.Level, String, String>>()
    private lateinit var originalSink: LifeLensLog.Sink
    private lateinit var originalLevel: LifeLensLog.Level

    @Before
    fun setUp() {
        originalSink = LifeLensLog.sink
        originalLevel = LifeLensLog.minLevel
        LifeLensLog.sink = LifeLensLog.Sink { level, tag, message, _ -> captured += Triple(level, tag, message) }
    }

    @After
    fun tearDown() {
        LifeLensLog.sink = originalSink
        LifeLensLog.minLevel = originalLevel
    }

    @Test
    fun `messages below the minimum level are dropped`() {
        LifeLensLog.minLevel = LifeLensLog.Level.INFO

        LifeLensLog.d("Test", "debug")
        LifeLensLog.i("Test", "info")
        LifeLensLog.e("Test", "error")

        assertEquals(listOf("info", "error"), captured.map { it.third })
    }

    @Test
    fun `tags are prefixed so logcat can be filtered by LifeLens`() {
        LifeLensLog.minLevel = LifeLensLog.Level.VERBOSE

        LifeLensLog.w("Policy", "x")

        assertEquals("LifeLens/Policy", captured.single().second)
    }
}
