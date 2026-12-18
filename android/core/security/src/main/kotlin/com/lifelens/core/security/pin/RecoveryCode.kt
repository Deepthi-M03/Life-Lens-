package com.lifelens.core.security.pin

import java.security.SecureRandom

/**
 * One-time parent recovery code: 20 symbols from Crockford's base32 alphabet (100 bits),
 * shown once as `XXXXX-XXXXX-XXXXX-XXXXX`.
 *
 * Its verifier is stored WITHOUT the Keystore seal on purpose: with 100 bits of entropy,
 * offline guessing is infeasible, and recovery must keep working if the Keystore key is lost.
 */
object RecoveryCode {
    const val SYMBOLS = 20
    private const val GROUP = 5

    /** Crockford base32: no I, L, O, U, so the code is hard to misread. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** Returns the code for display. The caller should zero it once the parent has confirmed. */
    fun generate(random: SecureRandom = SecureRandom()): CharArray {
        val out = CharArray(SYMBOLS + SYMBOLS / GROUP - 1)
        var pos = 0
        for (i in 0 until SYMBOLS) {
            if (i > 0 && i % GROUP == 0) out[pos++] = '-'
            out[pos++] = ALPHABET[random.nextInt(ALPHABET.length)]
        }
        return out
    }

    /**
     * Canonical form for hashing and verification: upper case, separators and spaces removed,
     * and the common misreadings O→0 and I/L→1 mapped as Crockford specifies.
     * Returns null if the input cannot be a recovery code.
     */
    fun normalize(input: CharArray): CharArray? {
        val out = CharArray(SYMBOLS)
        var n = 0
        for (raw in input) {
            if (raw == '-' || raw == ' ') continue
            val c = when (val up = raw.uppercaseChar()) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> up
            }
            if (c !in ALPHABET || n == SYMBOLS) {
                out.fill('\u0000')
                return null
            }
            out[n++] = c
        }
        if (n != SYMBOLS) {
            out.fill('\u0000')
            return null
        }
        return out
    }
}
