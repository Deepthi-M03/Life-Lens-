package com.lifelens.core.security.pin

/**
 * Picks a PBKDF2 iteration count that takes about [targetMillis] on this device, never below
 * [SecretHasher.MIN_ITERATIONS] and never above [maxIterations]. Run once at PIN setup; the
 * chosen count is stored with the verifier.
 *
 * @param timeOneRun measures how long one derivation with the given iteration count takes, in ms.
 */
class IterationCalibrator(
    private val timeOneRun: (iterations: Int) -> Long,
    private val targetMillis: Long = 350,
    private val maxIterations: Int = 2_000_000,
) {
    fun calibrate(): Int {
        val probe = SecretHasher.MIN_ITERATIONS
        val millis = timeOneRun(probe).coerceAtLeast(1)
        val scaled = probe.toLong() * targetMillis / millis
        return scaled.coerceIn(SecretHasher.MIN_ITERATIONS.toLong(), maxIterations.toLong()).toInt()
    }
}
