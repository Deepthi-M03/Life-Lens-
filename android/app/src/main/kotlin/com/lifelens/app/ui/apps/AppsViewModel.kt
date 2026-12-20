package com.lifelens.app.ui.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifelens.app.data.PolicyRepository
import com.lifelens.app.di.IoDispatcher
import com.lifelens.app.ui.UserMessage
import com.lifelens.device.inventory.AppInventory
import com.lifelens.device.inventory.InstalledApp
import com.lifelens.device.inventory.UsageStatsReader
import com.lifelens.core.security.session.ParentSessionGate
import com.lifelens.device.policy.DeviceOwnerStatus
import com.lifelens.device.policy.SuspensionState
import com.lifelens.device.policy.UninstallBlockState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class AppRow(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isProtected: Boolean,
    /** What LifeLens stored as the parent's intent. */
    val restrictedByPolicy: Boolean,
    /** What Android actually reports right now. */
    val osState: SuspensionState,
    /** Android reports that uninstalling this app is blocked (by LifeLens). */
    val uninstallBlocked: Boolean,
    val foregroundMinutes24h: Long?,
)

data class AppsUiState(
    val loading: Boolean = true,
    val isDeviceOwner: Boolean = false,
    /** A parent session is active, so restrictions can be changed. */
    val unlocked: Boolean = false,
    val rows: List<AppRow> = emptyList(),
    val busyPackage: String? = null,
    val message: UserMessage? = null,
)

private data class DeviceSnapshot(
    val isDeviceOwner: Boolean,
    val unlocked: Boolean,
    val apps: List<InstalledApp>,
    val protected: Set<String>,
    val osStates: Map<String, SuspensionState>,
    val uninstallBlocked: Set<String>,
    val usage: Map<String, Long>,
)

private data class Transient(val busyPackage: String? = null, val message: UserMessage? = null)

@HiltViewModel
class AppsViewModel @Inject constructor(
    private val inventory: AppInventory,
    private val deviceStatus: DeviceOwnerStatus,
    private val usageReader: UsageStatsReader,
    private val repository: PolicyRepository,
    private val sessionGate: ParentSessionGate,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : ViewModel() {

    private val snapshot = MutableStateFlow<DeviceSnapshot?>(null)
    private val transient = MutableStateFlow(Transient())

    val state: StateFlow<AppsUiState> = combine(
        snapshot,
        repository.observeRestrictedPackages(),
        transient,
    ) { snap, restricted, t ->
        if (snap == null) {
            AppsUiState(loading = true)
        } else {
            AppsUiState(
                loading = false,
                isDeviceOwner = snap.isDeviceOwner,
                unlocked = snap.unlocked,
                rows = snap.apps.map { app ->
                    AppRow(
                        packageName = app.packageName,
                        label = app.label,
                        isSystemApp = app.isSystemApp,
                        isProtected = app.packageName in snap.protected,
                        restrictedByPolicy = app.packageName in restricted,
                        osState = snap.osStates[app.packageName] ?: SuspensionState.Unknown("not read"),
                        uninstallBlocked = app.packageName in snap.uninstallBlocked,
                        foregroundMinutes24h = snap.usage[app.packageName]?.let { TimeUnit.MILLISECONDS.toMinutes(it) },
                    )
                },
                busyPackage = t.busyPackage,
                message = t.message,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppsUiState())

    fun refresh() {
        viewModelScope.launch {
            snapshot.value = withContext(io) {
                val apps = inventory.launchableApps()
                DeviceSnapshot(
                    isDeviceOwner = deviceStatus.isDeviceOwner(),
                    unlocked = sessionGate.isActive(),
                    apps = apps,
                    protected = deviceStatus.protectedPackages(),
                    osStates = apps.associate { it.packageName to deviceStatus.suspensionState(it.packageName) },
                    uninstallBlocked = blockedAmong(apps.map { it.packageName }),
                    usage = usageReader.foregroundTimeLast24h(),
                )
            }
        }
    }

    fun setRestricted(row: AppRow, restricted: Boolean) {
        if (transient.value.busyPackage != null) return
        viewModelScope.launch {
            transient.update { it.copy(busyPackage = row.packageName) }
            val result = repository.setRestricted(row.packageName, restricted)
            // Always re-read from the OS so the UI shows what Android reports, not what we asked for.
            val (newState, blocked) = withContext(io) {
                deviceStatus.suspensionState(row.packageName) to blockedAmong(listOf(row.packageName)).isNotEmpty()
            }
            snapshot.update { snap ->
                snap?.copy(
                    unlocked = sessionGate.isActive(),
                    osStates = snap.osStates + (row.packageName to newState),
                    uninstallBlocked = if (blocked) snap.uninstallBlocked + row.packageName else snap.uninstallBlocked - row.packageName,
                )
            }
            transient.value = Transient(busyPackage = null, message = UserMessage.Restriction(row.label, restricted, result))
        }
    }

    private fun blockedAmong(packages: List<String>): Set<String> =
        packages.filterTo(mutableSetOf()) { deviceStatus.uninstallBlockState(it) == UninstallBlockState.Blocked }
}
