package com.lifelens.app.ui.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifelens.app.R
import com.lifelens.app.data.RecoveryResult
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.security.auth.AuthMethod

@Composable
fun RecoveryScreen(onBack: () -> Unit, viewModel: RecoveryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SecureWindow()

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.recovery_back)) }
        Text(stringResource(R.string.recovery_title), style = MaterialTheme.typography.headlineSmall)
        if (state.loading) return@Column

        if (state.phase == RecoveryPhase.COMPLETED && !state.isDeviceOwner) {
            Text(stringResource(R.string.recovery_done), style = MaterialTheme.typography.bodyLarge)
            return@Column
        }

        Text(stringResource(R.string.recovery_explain), style = MaterialTheme.typography.bodyMedium)
        if (state.phase == RecoveryPhase.IN_PROGRESS) {
            Banner(stringResource(R.string.recovery_in_progress, state.detail.orEmpty()))
        }

        var secret by remember { mutableStateOf("") }
        var confirmed by remember { mutableStateOf(false) }
        val enabled = !state.busy

        MethodChooser(state.method, enabled) { viewModel.setMethod(it); secret = "" }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, enabled = enabled)
            Text(stringResource(R.string.recovery_confirm), style = MaterialTheme.typography.bodySmall)
        }
        key(state.method) {
            when (state.method) {
                // The PIN goes through LifeLens's own pad, never a keyboard app.
                AuthMethod.PIN -> PinEntry(
                    listOf(stringResource(R.string.field_pin)), stringResource(R.string.recovery_button), enabled && confirmed,
                ) { (pin) -> viewModel.recover(pin) }
                AuthMethod.RECOVERY_CODE -> {
                    RecoveryCodeField(secret, { secret = it }, stringResource(R.string.field_recovery_code), enabled)
                    Button(
                        enabled = enabled && confirmed && secret.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        onClick = {
                            viewModel.recover(secret.toCharArray())
                            secret = ""
                        },
                    ) { Text(stringResource(R.string.recovery_button)) }
                }
            }
        }

        if (state.busy) CheckingIndicator()
        state.result?.let { Text(recoveryResultText(it, state.method), style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun recoveryResultText(result: RecoveryResult, method: AuthMethod): String = when (result) {
    is RecoveryResult.NotAuthorized -> authFailureText(result.auth, method)
    is RecoveryResult.AppsStillRestricted ->
        stringResource(R.string.recovery_apps_still_restricted, result.packages.joinToString(", "))
    is RecoveryResult.DeviceOwnerKept -> stringResource(R.string.recovery_owner_kept, result.message)
    is RecoveryResult.Completed -> stringResource(R.string.recovery_done)
}
