package com.lifelens.core.security.auth

import com.lifelens.core.common.log.LifeLensLog
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.security.attempts.AttemptLimiter
import com.lifelens.core.security.attempts.AttemptResult
import com.lifelens.core.security.pin.PinPolicy
import com.lifelens.core.security.pin.PinProblem
import com.lifelens.core.security.pin.RecoveryCode
import com.lifelens.core.security.pin.SecretHasher
import com.lifelens.core.security.pin.SecretVerifier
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

/**
 * A recovery code that was just made and shown, but is **not active yet**. It becomes active
 * only through [ParentAuthenticator.confirmRecoveryCode], called once the parent has written it
 * down. Until then any previous code keeps working, so a crash or a closed screen can never
 * leave the parent with an active code they never saw.
 *
 * Held only in memory: if LifeLens's process ends before confirmation, it is gone and a new one
 * must be made. [wipe] zeroes the code; [toString] never shows it.
 */
class NewRecoveryCode internal constructor(private val code: CharArray, internal val pending: Any) {
    fun text(): String = String(code)
    fun wipe() = code.fill('\u0000')
    override fun toString() = "NewRecoveryCode(hidden)"
}

sealed interface ConfirmCodeResult {
    /** The code is now the active recovery code (and, on first setup, the PIN is saved). */
    data object Active : ConfirmCodeResult

    /** Nothing was saved: a newer code replaced this one, or LifeLens restarted. Make a new one. */
    data object Expired : ConfirmCodeResult
}

sealed interface NewCodeResult {
    data class Done(val code: NewRecoveryCode) : NewCodeResult

    /** The authorization was stale, already used, or missing. */
    data object NotAuthorized : NewCodeResult
}

sealed interface SetPinResult {
    /**
     * [recoveryCode] is non-null when a new code was made. Show it once; it is active only
     * after [ParentAuthenticator.confirmRecoveryCode].
     */
    class Done(val recoveryCode: NewRecoveryCode?) : SetPinResult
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

    /** A code shown but not yet confirmed, and on first setup the PIN that goes with it. */
    private class Pending(val recovery: SecretVerifier, val pin: SecretVerifier?)

    /** At most one; a newer code replaces it. Memory only, by design (see [NewRecoveryCode]). */
    private var pending: Pending? = null

    /** True once a PIN is saved. During first setup that happens only when the code is confirmed. */
    @Synchronized
    fun isSetUp(): Boolean = credentials.hasPin()

    /** True if a recovery code is stored and readable. */
    @Synchronized
    fun hasRecoveryCode(): Boolean = credentials.loadRecovery() is StoredVerifier.Present

    /**
     * First-time setup (trust on first use). Refused if a PIN already exists. Saves **nothing**:
     * the PIN and the recovery code are saved together by [confirmRecoveryCode], so there is
     * never a PIN without a recovery code the parent has seen. Calling it again starts over.
     */
    @Synchronized
    fun setUp(pin: CharArray): SetPinResult {
        if (credentials.hasPin()) return SetPinResult.AlreadySetUp
        PinPolicy.validate(pin)?.let { return SetPinResult.Rejected(it) }
        val cost = iterations() // calibrate once per operation
        val pinVerifier = hasher.hash(pin, cost)
        val code = makeRecoveryCode(cost, pin = pinVerifier)
        LifeLensLog.i(TAG, "Parent PIN chosen; waiting for the recovery code to be confirmed")
        return SetPinResult.Done(code)
    }

    /**
     * Makes [code] the active recovery code; on first setup, also saves the PIN. Only the most
     * recent code can be confirmed, and only once.
     */
    @Synchronized
    fun confirmRecoveryCode(code: NewRecoveryCode): ConfirmCodeResult {
        val p = pending
        if (p == null || code.pending !== p) return ConfirmCodeResult.Expired
        pending = null
        if (p.pin != null && credentials.hasPin()) return ConfirmCodeResult.Expired
        // Recovery code first: a crash between the two writes leaves no PIN, so setup simply
        // runs again (and replaces this code); it never leaves a PIN without a code.
        credentials.saveRecovery(p.recovery)
        p.pin?.let(credentials::savePin)
        LifeLensLog.i(TAG, if (p.pin != null) "Parent PIN set up" else "New recovery code active")
        return ConfirmCodeResult.Active
    }

    /** Forgets [code] without making it active (the screen showing it went away). */
    @Synchronized
    fun discardRecoveryCode(code: NewRecoveryCode) {
        if (code.pending === pending) pending = null
    }

    /**
     * Makes a new recovery code after a fresh PIN or recovery-code check. The current code keeps
     * working until the new one is confirmed.
     */
    @Synchronized
    fun newRecoveryCode(authorization: FreshAuthorization): NewCodeResult {
        if (!authorization.consume(elapsedClock)) return NewCodeResult.NotAuthorized
        return NewCodeResult.Done(makeRecoveryCode(iterations(), pin = null))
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
     * ended. When the recovery code was used, a new one is made and returned for display; the used
     * one keeps working until the new one is confirmed.
     */
    @Synchronized
    fun changePin(authorization: FreshAuthorization, newPin: CharArray): SetPinResult {
        PinPolicy.validate(newPin)?.let { return SetPinResult.Rejected(it) }
        if (!authorization.consume(elapsedClock)) return SetPinResult.NotAuthorized
        val cost = iterations()
        credentials.savePin(hasher.hash(newPin, cost))
        val newCode = if (authorization.method == AuthMethod.RECOVERY_CODE) makeRecoveryCode(cost, pin = null) else null
        sessions.lock()
        LifeLensLog.i(TAG, "Parent PIN changed via ${authorization.method}")
        return SetPinResult.Done(newCode)
    }

    /** A new code, pending until confirmed. Replaces any earlier pending code. */
    private fun makeRecoveryCode(cost: Int, pin: SecretVerifier?): NewRecoveryCode {
        val code = RecoveryCode.generate(random)
        val canonical = RecoveryCode.normalize(code) ?: error("generated code failed validation")
        val verifier = try {
            hasher.hash(canonical, cost)
        } finally {
            canonical.fill('\u0000')
        }
        val p = Pending(verifier, pin)
        pending = p
        return NewRecoveryCode(code, p)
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
