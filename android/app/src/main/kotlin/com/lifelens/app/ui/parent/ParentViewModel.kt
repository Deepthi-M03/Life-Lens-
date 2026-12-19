package com.lifelens.app.ui.parent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifelens.app.data.RecoveryCoordinator
import com.lifelens.app.di.IoDispatcher
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.auth.ConfirmCodeResult
import com.lifelens.core.security.auth.NewCodeResult
import com.lifelens.core.security.auth.NewRecoveryCode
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

sealed interface ParentMessage {
    /** A failed PIN or recovery-code check (never [AuthResult.Success]). */
    data class Auth(val result: AuthResult, val method: AuthMethod) : ParentMessage
    data class PinRejected(val problem: PinProblem) : ParentMessage
    data object PinsDoNotMatch : ParentMessage
    data object PinSetUp : ParentMessage
    data object PinChanged : ParentMessage
    data object NewCodeActive : ParentMessage

    /** A shown code could not be confirmed (LifeLens restarted, or a newer code replaced it). */
    data class CodeExpired(val duringSetup: Boolean) : ParentMessage
    data object Unlocked : ParentMessage
    data object Locked : ParentMessage

    /** The check passed but the change could not use it (expired or already used). Try again. */
    data object TryAgain : ParentMessage
}

data class ParentUiState(
    val loading: Boolean = true,
    val isSetUp: Boolean = false,
    /** False only if the stored recovery code is missing or damaged. */
    val hasRecoveryCode: Boolean = true,
    val sessionRemainingMillis: Long = 0,
    /** A slow PBKDF2 check or setup is running. Inputs are disabled meanwhile. */
    val busy: Boolean = false,
    /** A new code to show once. It is not active until [ParentViewModel.acknowledgeRecoveryCode]. */
    val recoveryCode: NewRecoveryCode? = null,
    val recoveryPhase: RecoveryPhase? = null,
    val message: ParentMessage? = null,
) {
    val unlocked: Boolean get() = sessionRemainingMillis > 0
}

/**
 * Parent PIN setup, unlock/lock, PIN change and new recovery codes. Every secret passed in is
 * zeroed after use. Unlocking only starts a session; the PIN check that protects restrictions
 * happens again (as a session check) inside PolicyRepository.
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
            val (setUp, hasCode) = withContext(io) { authenticator.isSetUp() to authenticator.hasRecoveryCode() }
            val phase = recovery.currentState()?.phase
            // Messages are dropped on return: "Unlocked." would be wrong after leaving the app locked it.
            _state.update {
                it.copy(
                    loading = false, isSetUp = setUp, hasRecoveryCode = hasCode, recoveryPhase = phase,
                    sessionRemainingMillis = sessions.remainingMillis(), message = null,
                )
            }
        }
    }

    /** Called about once a second by the screen to update the countdown. */
    fun tick() {
        _state.update { it.copy(sessionRemainingMillis = sessions.remainingMillis()) }
    }

    /** First setup. Nothing is saved until the parent confirms the recovery code shown next. */
    fun setUp(pin: CharArray, confirm: CharArray) = slow(pin, confirm) {
        if (!pin.contentEquals(confirm)) return@slow ParentMessage.PinsDoNotMatch to null
        when (val r = authenticator.setUp(pin)) {
            is SetPinResult.Done -> null to r.recoveryCode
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
     * forgotten. Using the recovery code also makes a new code, shown once; the used one keeps
     * working until the new one is confirmed.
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

    /** Makes a new recovery code after checking the PIN. The current code works until it is confirmed. */
    fun newRecoveryCode(pin: CharArray) = slow(pin) {
        val auth = authenticator.verifyPin(pin)
        if (auth !is AuthResult.Success) return@slow ParentMessage.Auth(auth, AuthMethod.PIN) to null
        when (val r = authenticator.newRecoveryCode(auth.authorization)) {
            is NewCodeResult.Done -> null to r.code
            NewCodeResult.NotAuthorized -> ParentMessage.TryAgain to null
        }
    }

    /**
     * The parent confirmed they wrote the code down: make it the active code (on first setup,
     * this also saves the PIN), then forget it.
     */
    fun acknowledgeRecoveryCode() {
        val code = _state.value.recoveryCode ?: return
        if (_state.value.busy) return
        val duringSetup = !_state.value.isSetUp
        _state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val result = try {
                withContext(io) { authenticator.confirmRecoveryCode(code) }
            } finally {
                code.wipe()
            }
            val message = when (result) {
                ConfirmCodeResult.Active -> if (duringSetup) ParentMessage.PinSetUp else ParentMessage.NewCodeActive
                ConfirmCodeResult.Expired -> ParentMessage.CodeExpired(duringSetup)
            }
            val (setUp, hasCode) = withContext(io) { authenticator.isSetUp() to authenticator.hasRecoveryCode() }
            _state.update {
                it.copy(busy = false, recoveryCode = null, isSetUp = setUp, hasRecoveryCode = hasCode, message = message)
            }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        _state.value.recoveryCode?.let {
            authenticator.discardRecoveryCode(it)
            it.wipe()
        }
    }

    /**
     * Runs a slow check off the main thread with a busy indicator, then zeroes every secret.
     * A new code returned by [block] replaces (and wipes) any code still on screen.
     */
    private fun slow(vararg secrets: CharArray, block: () -> Pair<ParentMessage?, NewRecoveryCode?>) {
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
            val (setUp, hasCode) = withContext(io) { authenticator.isSetUp() to authenticator.hasRecoveryCode() }
            if (code != null) _state.value.recoveryCode?.wipe()
            _state.update {
                it.copy(
                    busy = false,
                    isSetUp = setUp,
                    hasRecoveryCode = hasCode,
                    message = message,
                    recoveryCode = code ?: it.recoveryCode,
                    sessionRemainingMillis = sessions.remainingMillis(),
                )
            }
        }
    }
}
