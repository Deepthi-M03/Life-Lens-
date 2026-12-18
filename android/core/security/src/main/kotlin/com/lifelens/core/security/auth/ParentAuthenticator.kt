package com.lifelens.core.security.auth

import com.lifelens.core.common.log.LifeLensLog
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.security.attempts.AttemptLimiter
import com.lifelens.core.security.attempts.AttemptResult
import com.lifelens.core.security.pin.PinPolicy
import com.lifelens.core.security.pin.PinProblem
import com.lifelens.core.security.pin.RecoveryCode
import com.lifelens.core.security.pin.SecretHasher
import com.lifelens.core.security.session.ParentSessionManager
import com.lifelens.core.security.store.CredentialStore
import com.lifelens.core.security.store.StoredVerifier
import java.security.SecureRandom

enum class AuthMethod { PIN, RECOVERY_CODE }

/**
 * Proof that a secret was just verified. Only :core:security can create one, it expires after
 * [ParentAuthenticator.FRESH_AUTH_MILLIS], and it can be used once ([consume]).
 * Recovery and PIN changes require one of these; they never accept a session.
 */
class FreshAuthorization internal constructor(
    val method: AuthMethod,
    private val issuedAtElapsedMillis: Long,
) {
    private var used = false

    /** True exactly once, and only while fresh. */
    @Synchronized
    fun consume(now: ElapsedClock): Boolean {
        val age = now.elapsedMillis() - issuedAtElapsedMillis
        if (used || age < 0 || age > ParentAuthenticator.FRESH_AUTH_MILLIS) return false
        used = true
        return true
    }

    override fun toString() = "FreshAuthorization($method)"
}

sealed interface AuthResult {
    data class Success(val authorization: FreshAuthorization) : AuthResult

    /** Wrong secret. [lockoutMillis] > 0 means the next attempt must wait that long. */
    data class Wrong(val failures: Int, val lockoutMillis: Long) : AuthResult
    data class LockedOut(val remainingMillis: Long) : AuthResult
    data object NotSetUp : AuthResult

    /** The stored verifier can never be used (Keystore key lost, or record damaged). Not counted as a guess. */
    data class Unavailable(val reason: StoredVerifier.Reason) : AuthResult

    /** Input cannot possibly be a recovery code. Not counted as a guess. */
    data object Malformed : AuthResult
}

sealed interface SetPinResult {
    /** [recoveryCode] is non-null when a new code was issued; show it once, then zero it. */
    class Done(val recoveryCode: CharArray?) : SetPinResult
    data class Rejected(val problem: PinProblem) : SetPinResult
    data object AlreadySetUp : SetPinResult

    /** The authorization was stale, already used, or missing. */
    data object NotAuthorized : SetPinResult
}

/**
 * The only public way to set up, verify or change parent secrets and to start a parent session.
 *
 * - Every verification goes through the secret's own [AttemptLimiter] (PIN and recovery code
 *   are counted separately), so a PIN lockout never blocks the recovery code.
 * - A PIN whose Keystore key was lost reports [AuthResult.Unavailable]; the recovery code,
 *   which is not Keystore-sealed, still works and can set a new PIN.
 * - Methods are slow (PBKDF2) and must be called off the main thread.
 */
class ParentAuthenticator internal constructor(
    private val credentials: CredentialStore,
    private val hasher: SecretHasher,
    private val iterations: () -> Int,
    private val pinLimiter: AttemptLimiter,
    private val recoveryLimiter: AttemptLimiter,
    private val sessions: ParentSessionManager,
    private val elapsedClock: ElapsedClock,
    private val random: SecureRandom,
) {

    @Synchronized
    fun isSetUp(): Boolean = credentials.hasPin()

    /** First-time setup (trust on first use). Refused if a PIN already exists. */
    @Synchronized
    fun setUp(pin: CharArray): SetPinResult {
        if (credentials.hasPin()) return SetPinResult.AlreadySetUp
        PinPolicy.validate(pin)?.let { return SetPinResult.Rejected(it) }
        val cost = iterations() // calibrate once per operation
        val code = issueRecoveryCode(cost)
        credentials.savePin(hasher.hash(pin, cost))
        LifeLensLog.i(TAG, "Parent PIN set up")
        return SetPinResult.Done(code)
    }

    /** Verifies the PIN and, on success, starts a parent session for policy changes. */
    @Synchronized
    fun unlock(pin: CharArray): AuthResult = verifyPin(pin).also { if (it is AuthResult.Success) sessions.start() }

    /** Verifies the PIN WITHOUT starting a session (recovery, PIN change). */
    @Synchronized
    fun verifyPin(pin: CharArray): AuthResult {
        val verifier = when (val stored = credentials.loadPin()) {
            is StoredVerifier.Present -> stored.verifier
            StoredVerifier.Absent -> return AuthResult.NotSetUp
            is StoredVerifier.Unusable -> return AuthResult.Unavailable(stored.reason)
        }
        return limited(pinLimiter, AuthMethod.PIN) { hasher.verify(pin, verifier) }
    }

    /** Verifies the recovery code. Never starts a session. */
    @Synchronized
    fun verifyRecoveryCode(code: CharArray): AuthResult {
        val verifier = when (val stored = credentials.loadRecovery()) {
            is StoredVerifier.Present -> stored.verifier
            StoredVerifier.Absent -> return AuthResult.NotSetUp
            is StoredVerifier.Unusable -> return AuthResult.Unavailable(stored.reason)
        }
        val canonical = RecoveryCode.normalize(code) ?: return AuthResult.Malformed
        try {
            return limited(recoveryLimiter, AuthMethod.RECOVERY_CODE) { hasher.verify(canonical, verifier) }
        } finally {
            canonical.fill('\u0000')
        }
    }

    /**
     * Sets a new PIN after a fresh PIN or recovery-code verification. The parent session is
     * ended. When the recovery code was used, it is replaced (codes are single-use) and the new
     * one is returned for display.
     */
    @Synchronized
    fun changePin(authorization: FreshAuthorization, newPin: CharArray): SetPinResult {
        PinPolicy.validate(newPin)?.let { return SetPinResult.Rejected(it) }
        if (!authorization.consume(elapsedClock)) return SetPinResult.NotAuthorized
        val cost = iterations()
        val newCode = if (authorization.method == AuthMethod.RECOVERY_CODE) issueRecoveryCode(cost) else null
        credentials.savePin(hasher.hash(newPin, cost))
        sessions.lock()
        LifeLensLog.i(TAG, "Parent PIN changed via ${authorization.method}")
        return SetPinResult.Done(newCode)
    }

    private fun issueRecoveryCode(cost: Int): CharArray {
        val code = RecoveryCode.generate(random)
        val canonical = RecoveryCode.normalize(code) ?: error("generated code failed validation")
        try {
            credentials.saveRecovery(hasher.hash(canonical, cost))
        } finally {
            canonical.fill('\u0000')
        }
        return code
    }

    private fun limited(limiter: AttemptLimiter, method: AuthMethod, check: () -> Boolean): AuthResult =
        when (val r = limiter.attempt(check)) {
            AttemptResult.Success -> AuthResult.Success(FreshAuthorization(method, elapsedClock.elapsedMillis()))
            is AttemptResult.Rejected -> {
                LifeLensLog.w(TAG, "$method rejected (failures=${r.failures})")
                AuthResult.Wrong(r.failures, r.lockoutMillis)
            }
            is AttemptResult.LockedOut -> AuthResult.LockedOut(r.remainingMillis)
        }

    companion object {
        private const val TAG = "ParentAuth"

        /** How long a verification counts as "fresh" for recovery or a PIN change. */
        const val FRESH_AUTH_MILLIS = 2 * 60_000L
    }
}
