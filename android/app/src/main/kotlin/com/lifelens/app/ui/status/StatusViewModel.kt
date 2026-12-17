package com.lifelens.app.ui.status

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifelens.app.BuildConfig
import com.lifelens.app.data.PolicyRepository
import com.lifelens.app.di.IoDispatcher
import com.lifelens.app.ui.UserMessage
import com.lifelens.device.inventory.UsageAccessChecker
import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.LifeLensDeviceAdminReceiver
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class StatusUiState(
    val loading: Boolean = true,
    val isDeviceOwner: Boolean = false,
    val hasUsageAccess: Boolean = false,
    val protectedPackages: List<String> = emptyList(),
    val provisionCommand: String = "",
    val message: UserMessage? = null,
)

@HiltViewModel
class StatusViewModel @Inject constructor(
    private val controller: DeviceOwnerController,
    private val usageAccess: UsageAccessChecker,
    private val repository: PolicyRepository,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : ViewModel() {

    private val _state = MutableStateFlow(
        StatusUiState(
            provisionCommand = "adb shell dpm set-device-owner " +
                "${BuildConfig.APPLICATION_ID}/${LifeLensDeviceAdminReceiver::class.java.name}",
        ),
    )
    val state: StateFlow<StatusUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val snapshot = withContext(io) {
                Triple(controller.isDeviceOwner(), usageAccess.hasUsageAccess(), controller.protectedPackages().sorted())
            }
            _state.update {
                it.copy(
                    loading = false,
                    isDeviceOwner = snapshot.first,
                    hasUsageAccess = snapshot.second,
                    protectedPackages = snapshot.third,
                )
            }
        }
    }

    fun reconcile() {
        viewModelScope.launch {
            val report = repository.reconcile()
            _state.update { it.copy(message = UserMessage.Reconciled(report)) }
        }
    }

    fun usageAccessSettingsIntent(): Intent = usageAccess.settingsIntent()
}
