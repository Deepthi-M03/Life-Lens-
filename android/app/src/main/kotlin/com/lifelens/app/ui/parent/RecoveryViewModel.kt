package com.lifelens.app.ui.parent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifelens.app.data.RecoveryCoordinator
import com.lifelens.app.data.RecoveryResult
import com.lifelens.app.di.IoDispatcher
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.device.policy.DeviceOwnerStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class RecoveryUiState(
    val loading: Boolean = true,
    val isDeviceOwner: Boolean = false,
    val phase: RecoveryPhase? = null,
    val detail: String? = null,
    val busy: Boolean = false,
    val method: AuthMethod = AuthMethod.PIN,
    val result: RecoveryResult? = null,
)

/** The Recovery screen. Needs no parent session: the PIN or recovery code is checked here, every time. */
@HiltViewModel
class RecoveryViewModel @Inject constructor(
    private val coordinator: RecoveryCoordinator,
    private val deviceStatus: DeviceOwnerStatus,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : ViewModel() {

    private val _state = MutableStateFlow(RecoveryUiState())
    val state: StateFlow<RecoveryUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val owner = withContext(io) { deviceStatus.isDeviceOwner() }
            val marker = coordinator.currentState()
            _state.update { it.copy(loading = false, isDeviceOwner = owner, phase = marker?.phase, detail = marker?.detail) }
        }
    }

    fun setMethod(method: AuthMethod) = _state.update { it.copy(method = method, result = null) }

    /** [secret] is zeroed by the coordinator. Ignored (and zeroed) while a run is in progress. */
    fun recover(secret: CharArray) {
        if (_state.value.busy) {
            secret.fill('\u0000')
            return
        }
        val method = _state.value.method
        _state.update { it.copy(busy = true, result = null) }
        viewModelScope.launch {
            val result = coordinator.recover(method, secret)
            _state.update { it.copy(busy = false, result = result) }
            refresh()
        }
    }
}
