package com.lifelens.app.ui.parent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinBufferTest {

    @Test
    fun `collects digits, deletes the last one and hands them over once`() {
        val b = PinBuffer()
        "4829167".forEach(b::add)
        b.backspace()
        assertEquals(6, b.length)
        assertTrue(b.canSubmit)

        val pin = b.take()
        assertArrayEquals("482916".toCharArray(), pin)
        assertEquals("taking clears the pad", 0, b.length)
        assertArrayEquals(CharArray(0), b.take())
    }

    @Test
    fun `can't submit fewer than 6 digits and stops at 12`() {
        val b = PinBuffer()
        "48291".forEach(b::add)
        assertFalse(b.canSubmit)
        "1234567890".forEach(b::add)
        assertEquals(12, b.length)
        assertTrue(b.isFull)
        assertArrayEquals("482911234567".toCharArray(), b.take())
    }

    @Test
    fun `refuses anything but digits, and never shows the digits`() {
        val b = PinBuffer()
        b.add('7')
        assertEquals("PinBuffer(length=1)", b.toString())
        runCatching { b.add('a') }.also { assertTrue(it.isFailure) }
        b.backspace(); b.backspace()
        assertEquals(0, b.length)
    }

    @Test
    fun `clearing zeroes what was typed`() {
        val b = PinBuffer()
        "482916".forEach(b::add)
        b.clear()
        assertEquals(0, b.length)
        // The internal array is private; taking after clear must return nothing typed earlier.
        b.add('1')
        assertArrayEquals("1".toCharArray(), b.take())
    }
}
