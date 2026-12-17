package com.lifelens.app.ui.status

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifelens.app.R
import com.lifelens.app.ui.text
import com.lifelens.core.common.log.LifeLensLog

@Composable
fun StatusScreen(viewModel: StatusViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Re-read on every resume: the user may come back from Settings or from running adb.
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.status_title), style = MaterialTheme.typography.headlineSmall)
        if (state.loading) {
            CircularProgressIndicator()
            return@Column
        }

        StatusRow(
            stringResource(R.string.status_device_owner),
            stringResource(if (state.isDeviceOwner) R.string.status_active else R.string.status_inactive),
            ok = state.isDeviceOwner,
        )
        if (!state.isDeviceOwner) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.status_not_device_owner_help))
                    SelectionContainer {
                        Text(state.provisionCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        StatusRow(
            stringResource(R.string.status_usage_access),
            stringResource(if (state.hasUsageAccess) R.string.status_granted else R.string.status_not_granted),
            ok = state.hasUsageAccess,
        )
        if (!state.hasUsageAccess) {
            Text(stringResource(R.string.status_usage_access_help), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                try {
                    context.startActivity(viewModel.usageAccessSettingsIntent())
                } catch (e: ActivityNotFoundException) {
                    LifeLensLog.e("StatusScreen", "No Usage access settings screen on this device", e)
                }
            }) { Text(stringResource(R.string.status_open_usage_settings)) }
        }

        Text(
            stringResource(R.string.status_protected_packages) + " (${state.protectedPackages.size})",
            style = MaterialTheme.typography.titleSmall,
        )
        Text(state.protectedPackages.joinToString("\n"), style = MaterialTheme.typography.bodySmall)

        Button(onClick = viewModel::reconcile, enabled = state.isDeviceOwner) {
            Text(stringResource(R.string.status_reconcile))
        }
        state.message?.let { Text(it.text()) }
    }
}

@Composable
private fun StatusRow(label: String, value: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Text(
            value,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
