package com.lifelens.core.common.time

/** Wall-clock abstraction so time-dependent logic is testable. */
fun interface Clock {
    fun nowMillis(): Long

    companion object {
        val SYSTEM: Clock = Clock { System.currentTimeMillis() }
    }
}
