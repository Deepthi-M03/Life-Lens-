package com.lifelens.app.ui.parent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifelens.app.data.RecoveryCoordinator
import com.lifelens.app.di.IoDispatcher
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.auth.ParentAuthenticator
import com.lifelens.core.security.auth.SetPinResult
import com.lifelens.core.security.pin.PinProblem
import com.lifelens.core.security.session.ParentSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A recovery code to show once. Not a data class: it is never compared or logged. [wipe] zeroes it. */
class RecoveryCodeDisplay(private val code: CharArray) {
    fun text(): String = String(code)
    fun wipe() = code.fill('\u0000')
    override fun toString() = "RecoveryCodeDisplay(hidden)"
}

sealed interface ParentMessage {
    /** A failed PIN or recovery-code check (never [AuthResult.Success]). */
    data class Auth(val result: AuthResult, val method: AuthMethod) : ParentMessage
    data class PinRejected(val problem: PinProblem) : ParentMessage
    data object PinsDoNotMatch : ParentMessage
    data object PinSetUp : ParentMessage
    data object PinChanged : ParentMessage
    data object Unlocked : ParentMessage
    data object Locked : ParentMessage

    /** The check passed but the change could not use it (expired or already used). Try again. */
    data object TryAgain : ParentMessage
}

data class ParentUiState(
    val loading: Boolean = true,
    val isSetUp: Boolean = false,
    val sessionRemainingMillis: Long = 0,
    /** A slow PBKDF2 check or setup is running. Inputs are disabled meanwhile. */
    val busy: Boolean = false,
    val recoveryCode: RecoveryCodeDisplay? = null,
    val recoveryPhase: RecoveryPhase? = null,
    val message: ParentMessage? = null,
) {
    val unlocked: Boolean get() = sessionRemainingMillis > 0
}

/**
 * Parent PIN setup, unlock/lock and PIN change. Every secret passed in is zeroed after use.
 * Unlocking only starts a session; the PIN check that protects restrictions happens again
 * (as a session check) inside PolicyRepository.
 */
@HiltViewModel
class ParentViewModel @Inject constructor(
    private val authenticator: ParentAuthenticator,
    private val sessions: ParentSessionManager,
    private val recovery: RecoveryCoordinator,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : ViewModel() {

    private val _state = MutableStateFlow(ParentUiState())
    val state: StateFlow<ParentUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val setUp = withContext(io) { authenticator.isSetUp() }
            val phase = recovery.currentState()?.phase
            // Messages are dropped on return: "Unlocked." would be wrong after leaving the app locked it.
            _state.update {
                it.copy(loading = false, isSetUp = setUp, recoveryPhase = phase, sessionRemainingMillis = sessions.remainingMillis(), message = null)
            }
        }
    }

    /** Called about once a second by the screen to update the countdown. */
    fun tick() {
        _state.update { it.copy(sessionRemainingMillis = sessions.remainingMillis()) }
    }

    fun setUp(pin: CharArray, confirm: CharArray) = slow(pin, confirm) {
        if (!pin.contentEquals(confirm)) return@slow ParentMessage.PinsDoNotMatch to null
        when (val r = authenticator.setUp(pin)) {
            is SetPinResult.Done -> ParentMessage.PinSetUp to r.recoveryCode
            is SetPinResult.Rejected -> ParentMessage.PinRejected(r.problem) to null
            SetPinResult.AlreadySetUp, SetPinResult.NotAuthorized -> ParentMessage.TryAgain to null
        }
    }

    fun unlock(pin: CharArray) = slow(pin) {
        when (val r = authenticator.unlock(pin)) {
            is AuthResult.Success -> ParentMessage.Unlocked to null
            else -> ParentMessage.Auth(r, AuthMethod.PIN) to null
        }
    }

    fun lock() {
        sessions.lock()
        _state.update { it.copy(sessionRemainingMillis = 0, message = ParentMessage.Locked) }
    }

    /**
     * Sets a new PIN after checking the current PIN, or the recovery code when the PIN is
     * forgotten. Using the recovery code replaces it; the new code is shown once.
     */
    fun changePin(method: AuthMethod, secret: CharArray, newPin: CharArray, confirm: CharArray) = slow(secret, newPin, confirm) {
        if (!newPin.contentEquals(confirm)) return@slow ParentMessage.PinsDoNotMatch to null
        val auth = when (method) {
            AuthMethod.PIN -> authenticator.verifyPin(secret)
            AuthMethod.RECOVERY_CODE -> authenticator.verifyRecoveryCode(secret)
        }
        if (auth !is AuthResult.Success) return@slow ParentMessage.Auth(auth, method) to null
        when (val r = authenticator.changePin(auth.authorization, newPin)) {
            is SetPinResult.Done -> ParentMessage.PinChanged to r.recoveryCode
            is SetPinResult.Rejected -> ParentMessage.PinRejected(r.problem) to null
            SetPinResult.AlreadySetUp, SetPinResult.NotAuthorized -> ParentMessage.TryAgain to null
        }
    }

    /** The parent confirmed they wrote the code down: forget it. */
    fun acknowledgeRecoveryCode() {
        _state.value.recoveryCode?.wipe()
        _state.update { it.copy(recoveryCode = null) }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        _state.value.recoveryCode?.wipe()
    }

    /** Runs a slow check off the main thread with a busy indicator, then zeroes every secret. */
    private fun slow(vararg secrets: CharArray, block: () -> Pair<ParentMessage, CharArray?>) {
        if (_state.value.busy) {
            secrets.forEach { it.fill('\u0000') }
            return
        }
        _state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val (message, code) = try {
                withContext(io) { block() }
            } finally {
                secrets.forEach { it.fill('\u0000') }
            }
            val setUp = withContext(io) { authenticator.isSetUp() }
            _state.update {
                it.copy(
                    busy = false,
                    isSetUp = setUp,
                    message = message,
                    recoveryCode = code?.let(::RecoveryCodeDisplay) ?: it.recoveryCode,
                    sessionRemainingMillis = sessions.remainingMillis(),
                )
            }
        }
    }
}
