package com.lifelens.app.ui.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifelens.app.R
import com.lifelens.core.database.RecoveryPhase
import com.lifelens.core.security.auth.AuthMethod
import kotlinx.coroutines.delay

@Composable
fun ParentScreen(onOpenRecovery: () -> Unit, viewModel: ParentViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SecureWindow()

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(state.unlocked) {
        while (state.unlocked) {
            delay(1_000)
            viewModel.tick()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.parent_title), style = MaterialTheme.typography.headlineSmall)
        if (state.loading) return@Column

        state.recoveryCode?.let { code ->
            RecoveryCodeCard(code.text(), onDone = viewModel::acknowledgeRecoveryCode)
            return@Column
        }
        if (state.recoveryPhase == RecoveryPhase.IN_PROGRESS) {
            Banner(stringResource(R.string.parent_recovery_in_progress))
        }
        if (state.busy) CheckingIndicator()
        state.message?.let { Text(parentMessageText(it), style = MaterialTheme.typography.bodyMedium) }

        when {
            !state.isSetUp -> SetUpSection(enabled = !state.busy, onSubmit = viewModel::setUp)
            !state.unlocked -> UnlockSection(enabled = !state.busy, onSubmit = viewModel::unlock)
            else -> UnlockedSection(state.sessionRemainingMillis, onLock = viewModel::lock)
        }

        if (state.isSetUp) {
            HorizontalDivider()
            ChangePinSection(enabled = !state.busy, onSubmit = viewModel::changePin)
        }

        HorizontalDivider()
        Text(stringResource(R.string.parent_remove_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.parent_remove_help), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onOpenRecovery) { Text(stringResource(R.string.parent_remove_button)) }
    }
}

@Composable
private fun SetUpSection(enabled: Boolean, onSubmit: (CharArray, CharArray) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    Text(stringResource(R.string.parent_setup_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.parent_setup_help), style = MaterialTheme.typography.bodySmall)
    SecretField(pin, { pin = it }, stringResource(R.string.field_new_pin), AuthMethod.PIN, enabled)
    SecretField(confirm, { confirm = it }, stringResource(R.string.field_confirm_pin), AuthMethod.PIN, enabled)
    Button(
        enabled = enabled && pin.isNotEmpty() && confirm.isNotEmpty(),
        onClick = {
            onSubmit(pin.toCharArray(), confirm.toCharArray())
            pin = ""; confirm = ""
        },
    ) { Text(stringResource(R.string.parent_setup_button)) }
}

@Composable
private fun UnlockSection(enabled: Boolean, onSubmit: (CharArray) -> Unit) {
    var pin by remember { mutableStateOf("") }
    Text(stringResource(R.string.parent_locked), style = MaterialTheme.typography.titleMedium)
    SecretField(pin, { pin = it }, stringResource(R.string.field_pin), AuthMethod.PIN, enabled)
    Button(
        enabled = enabled && pin.isNotEmpty(),
        onClick = {
            onSubmit(pin.toCharArray())
            pin = ""
        },
    ) { Text(stringResource(R.string.parent_unlock_button)) }
}

@Composable
private fun UnlockedSection(remainingMillis: Long, onLock: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.parent_unlocked, formatDuration(remainingMillis)),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onLock) { Text(stringResource(R.string.parent_lock_button)) }
    }
}

@Composable
private fun ChangePinSection(enabled: Boolean, onSubmit: (AuthMethod, CharArray, CharArray, CharArray) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (!open) {
        TextButton(onClick = { open = true }) { Text(stringResource(R.string.parent_change_open)) }
        return
    }
    var method by remember { mutableStateOf(AuthMethod.PIN) }
    var secret by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    Text(stringResource(R.string.parent_change_title), style = MaterialTheme.typography.titleMedium)
    MethodChooser(method, enabled) { method = it; secret = "" }
    SecretField(
        secret, { secret = it },
        stringResource(if (method == AuthMethod.PIN) R.string.field_current_pin else R.string.field_recovery_code),
        method, enabled,
    )
    SecretField(pin, { pin = it }, stringResource(R.string.field_new_pin), AuthMethod.PIN, enabled)
    SecretField(confirm, { confirm = it }, stringResource(R.string.field_confirm_pin), AuthMethod.PIN, enabled)
    Button(
        enabled = enabled && secret.isNotEmpty() && pin.isNotEmpty() && confirm.isNotEmpty(),
        onClick = {
            onSubmit(method, secret.toCharArray(), pin.toCharArray(), confirm.toCharArray())
            secret = ""; pin = ""; confirm = ""
        },
    ) { Text(stringResource(R.string.parent_change_button)) }
}

@Composable
fun MethodChooser(method: AuthMethod, enabled: Boolean, onChange: (AuthMethod) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = method == AuthMethod.PIN, enabled = enabled,
            onClick = { onChange(AuthMethod.PIN) }, label = { Text(stringResource(R.string.secret_pin)) },
        )
        FilterChip(
            selected = method == AuthMethod.RECOVERY_CODE, enabled = enabled,
            onClick = { onChange(AuthMethod.RECOVERY_CODE) }, label = { Text(stringResource(R.string.secret_recovery_code)) },
        )
    }
}

@Composable
private fun RecoveryCodeCard(code: String, onDone: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.code_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.code_help), style = MaterialTheme.typography.bodyMedium)
            Text(code, fontFamily = FontFamily.Monospace, fontSize = 22.sp)
            Text(stringResource(R.string.code_warning), style = MaterialTheme.typography.bodySmall)
            Button(onClick = onDone) { Text(stringResource(R.string.code_done)) }
        }
    }
}

@Composable
fun Banner(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Text(text, Modifier.padding(12.dp))
    }
}

@Composable
private fun parentMessageText(message: ParentMessage): String = when (message) {
    is ParentMessage.Auth -> authFailureText(message.result, message.method)
    is ParentMessage.PinRejected -> pinProblemText(message.problem)
    ParentMessage.PinsDoNotMatch -> stringResource(R.string.pin_mismatch)
    ParentMessage.PinSetUp -> stringResource(R.string.msg_pin_set_up)
    ParentMessage.PinChanged -> stringResource(R.string.msg_pin_changed)
    ParentMessage.Unlocked -> stringResource(R.string.msg_unlocked)
    ParentMessage.Locked -> stringResource(R.string.msg_locked)
    ParentMessage.TryAgain -> stringResource(R.string.msg_try_again)
}
