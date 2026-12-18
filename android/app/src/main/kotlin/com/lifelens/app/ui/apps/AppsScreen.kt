package com.lifelens.app.ui.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifelens.app.R
import com.lifelens.app.ui.text
import com.lifelens.device.policy.SuspensionState

@Composable
fun AppsScreen(viewModel: AppsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            stringResource(R.string.apps_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        if (state.loading) {
            CircularProgressIndicator()
            return@Column
        }
        if (!state.isDeviceOwner) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(stringResource(R.string.apps_not_device_owner), Modifier.padding(12.dp))
            }
        }
        if (state.isDeviceOwner && !state.unlocked) {
            Card(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.apps_locked), Modifier.padding(12.dp))
            }
        }
        state.message?.let {
            Text(it.text(), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.rows.isEmpty()) {
            Text(stringResource(R.string.apps_empty))
        }
        LazyColumn {
            items(state.rows, key = { it.packageName }) { row ->
                AppRowItem(
                    row = row,
                    // A protected app can't be suspended, but if Android reports it suspended
                    // (e.g. before it became protected) the switch stays usable to lift it.
                    enabled = state.isDeviceOwner && state.unlocked && state.busyPackage == null &&
                        (!row.isProtected || row.osState == SuspensionState.Suspended),
                    busy = state.busyPackage == row.packageName,
                    onToggle = { viewModel.setRestricted(row, it) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun AppRowItem(row: AppRow, enabled: Boolean, busy: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.label, style = MaterialTheme.typography.titleMedium)
            Text(row.packageName, style = MaterialTheme.typography.bodySmall)
            if (row.isSystemApp) {
                Text(stringResource(R.string.apps_system_app), style = MaterialTheme.typography.labelSmall)
            }
            val stateText = when {
                row.isProtected && row.osState != SuspensionState.Suspended -> stringResource(R.string.apps_protected)
                row.restrictedByPolicy && row.osState == SuspensionState.NotSuspended ->
                    stringResource(R.string.apps_state_mismatch)
                row.osState == SuspensionState.Suspended -> stringResource(R.string.apps_state_suspended)
                row.osState == SuspensionState.NotSuspended -> stringResource(R.string.apps_state_not_suspended)
                else -> stringResource(R.string.apps_state_unknown)
            }
            Text(stateText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (row.uninstallBlocked) {
                Text(stringResource(R.string.apps_uninstall_blocked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            row.foregroundMinutes24h?.let {
                Text(stringResource(R.string.apps_usage_minutes, it.toInt()), style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (busy) {
            CircularProgressIndicator()
        } else {
            Switch(
                // The switch shows what Android reports, not just what was requested.
                checked = row.osState == SuspensionState.Suspended,
                onCheckedChange = onToggle,
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = "Restrict ${row.label}" },
            )
        }
    }
}
