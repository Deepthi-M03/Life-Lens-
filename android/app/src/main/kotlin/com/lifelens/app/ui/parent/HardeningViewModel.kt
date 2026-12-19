package com.lifelens.app.ui.parent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifelens.app.data.HardeningResult
import com.lifelens.app.data.PolicyRepository
import com.lifelens.app.di.IoDispatcher
import com.lifelens.device.policy.DeviceOwnerStatus
import com.lifelens.device.policy.Hardening
import com.lifelens.device.policy.HardeningState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class HardeningUiState(
    /** Release build: hardening may be turned on. */
    val available: Boolean = false,
    /** The parent wants it on (from the ledger). */
    val wanted: Boolean = false,
    /** What Android reports for each item right now. */
    val items: Map<Hardening, HardeningState> = emptyMap(),
    val busy: Boolean = false,
    val result: HardeningResult? = null,
)

/** The "Protect this phone" switch. Every change goes through PolicyRepository (session-checked there). */
@HiltViewModel
class HardeningViewModel @Inject constructor(
    private val repository: PolicyRepository,
    private val status: DeviceOwnerStatus,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : ViewModel() {

    private val _state = MutableStateFlow(HardeningUiState(available = repository.isHardeningAvailable))
    val state: StateFlow<HardeningUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeHardeningWanted().collect { wanted -> _state.update { it.copy(wanted = wanted) } }
        }
    }

    /** Re-reads every item from Android. */
    fun refresh() {
        viewModelScope.launch {
            val items = withContext(io) { readItems() }
            _state.update { it.copy(items = items) }
        }
    }

    fun setOn(on: Boolean) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, result = null) }
        viewModelScope.launch {
            val result = repository.setPhoneProtection(on)
            val items = withContext(io) { readItems() }
            _state.update { it.copy(busy = false, result = result, items = items) }
        }
    }

    private fun readItems(): Map<Hardening, HardeningState> = Hardening.entries.associateWith { status.hardeningState(it) }
}
