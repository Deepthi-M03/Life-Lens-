package com.lifelens.core.security.pin

/** Why a proposed parent PIN was refused at setup. */
enum class PinProblem {
    TOO_SHORT,
    TOO_LONG,
    NOT_DIGITS,
    REPEATED_DIGIT,
    SEQUENCE,
}

/**
 * Rules for choosing a parent PIN. Checked only at setup or change, never at verification
 * (a stored PIN is verified even if the rules later become stricter).
 */
object PinPolicy {
    const val MIN_LENGTH = 6
    const val MAX_LENGTH = 12

    /** Returns null if [pin] is acceptable. Does not keep a reference to [pin]. */
    fun validate(pin: CharArray): PinProblem? {
        if (pin.size < MIN_LENGTH) return PinProblem.TOO_SHORT
        if (pin.size > MAX_LENGTH) return PinProblem.TOO_LONG
        if (pin.any { it !in '0'..'9' }) return PinProblem.NOT_DIGITS
        if (pin.all { it == pin[0] }) return PinProblem.REPEATED_DIGIT
        if (isSequence(pin, step = 1) || isSequence(pin, step = -1)) return PinProblem.SEQUENCE
        return null
    }

    /** 012345, 345678, 987654 ... with wrap-around (890123). */
    private fun isSequence(pin: CharArray, step: Int): Boolean =
        (1 until pin.size).all { i -> (pin[i] - '0') == Math.floorMod(pin[i - 1] - '0' + step, 10) }
}
