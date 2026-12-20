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
import androidx.compose.runtime.key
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

/**
 * The Parent tab. With [firstRun] it is the whole app until a PIN exists: a welcome text and PIN
 * setup only, plus removal if a recovery code is somehow stored without a PIN.
 */
@Composable
fun ParentScreen(onOpenRecovery: () -> Unit, viewModel: ParentViewModel = hiltViewModel(), firstRun: Boolean = false) {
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
        Text(
            stringResource(if (firstRun) R.string.firstrun_title else R.string.parent_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (state.loading) return@Column

        if (state.busy) CheckingIndicator()
        state.message?.let { Text(parentMessageText(it), style = MaterialTheme.typography.bodyMedium) }

        state.recoveryCode?.let { code ->
            RecoveryCodeCard(code.text(), forSetup = !state.isSetUp, enabled = !state.busy, onDone = viewModel::acknowledgeRecoveryCode)
            return@Column
        }
        if (state.recoveryPhase == RecoveryPhase.IN_PROGRESS) {
            Banner(stringResource(R.string.parent_recovery_in_progress))
        }
        if (state.isSetUp && !state.hasRecoveryCode) {
            Banner(stringResource(R.string.parent_no_recovery_code))
        }
        if (firstRun) Text(stringResource(R.string.firstrun_help), style = MaterialTheme.typography.bodyMedium)

        when {
            !state.isSetUp -> SetUpSection(enabled = !state.busy, onSubmit = viewModel::setUp)
            !state.unlocked -> UnlockSection(enabled = !state.busy, onSubmit = viewModel::unlock)
            else -> UnlockedSection(state.sessionRemainingMillis, onLock = viewModel::lock)
        }

        if (state.isSetUp) {
            HorizontalDivider()
            ChangePinSection(enabled = !state.busy, onSubmit = viewModel::changePin)
            NewCodeSection(enabled = !state.busy, onSubmit = viewModel::newRecoveryCode)
            HorizontalDivider()
            HardeningSection(unlocked = state.unlocked)
        }

        // On first run there is nothing to remove with unless a recovery code is stored.
        if (!firstRun || state.hasRecoveryCode) {
            HorizontalDivider()
            Text(stringResource(R.string.parent_remove_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.parent_remove_help), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onOpenRecovery) { Text(stringResource(R.string.parent_remove_button)) }
        }
    }
}

@Composable
private fun SetUpSection(enabled: Boolean, onSubmit: (CharArray, CharArray) -> Unit) {
    Text(stringResource(R.string.parent_setup_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.parent_setup_help), style = MaterialTheme.typography.bodySmall)
    PinEntry(
        prompts = listOf(stringResource(R.string.field_choose_pin), stringResource(R.string.field_choose_pin_again)),
        submitLabel = stringResource(R.string.parent_setup_button),
        enabled = enabled,
    ) { (pin, confirm) -> onSubmit(pin, confirm) }
}

@Composable
private fun UnlockSection(enabled: Boolean, onSubmit: (CharArray) -> Unit) {
    Text(stringResource(R.string.parent_locked), style = MaterialTheme.typography.titleMedium)
    PinEntry(
        prompts = listOf(stringResource(R.string.field_pin)),
        submitLabel = stringResource(R.string.parent_unlock_button),
        enabled = enabled,
    ) { (pin) -> onSubmit(pin) }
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
    var code by remember { mutableStateOf("") }
    Text(stringResource(R.string.parent_change_title), style = MaterialTheme.typography.titleMedium)
    MethodChooser(method, enabled) { method = it; code = "" }
    val newPin = stringResource(R.string.field_new_pin)
    val again = stringResource(R.string.field_confirm_pin)
    val submit = stringResource(R.string.parent_change_button)
    // A new key when the method changes, so nothing typed for one method carries over.
    key(method) {
        when (method) {
            AuthMethod.PIN -> PinEntry(listOf(stringResource(R.string.field_current_pin), newPin, again), submit, enabled) {
                (current, pin, confirm) -> onSubmit(AuthMethod.PIN, current, pin, confirm)
            }
            AuthMethod.RECOVERY_CODE -> {
                RecoveryCodeField(code, { code = it }, stringResource(R.string.field_recovery_code), enabled)
                PinEntry(listOf(newPin, again), submit, enabled && code.isNotBlank()) { (pin, confirm) ->
                    onSubmit(AuthMethod.RECOVERY_CODE, code.toCharArray(), pin, confirm)
                    code = ""
                }
            }
        }
    }
}

@Composable
private fun NewCodeSection(enabled: Boolean, onSubmit: (CharArray) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (!open) {
        TextButton(onClick = { open = true }) { Text(stringResource(R.string.parent_new_code_open)) }
        return
    }
    Text(stringResource(R.string.parent_new_code_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.parent_new_code_help), style = MaterialTheme.typography.bodySmall)
    PinEntry(listOf(stringResource(R.string.field_pin)), stringResource(R.string.parent_new_code_button), enabled) { (pin) ->
        onSubmit(pin)
    }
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
private fun RecoveryCodeCard(code: String, forSetup: Boolean, enabled: Boolean, onDone: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.code_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.code_help), style = MaterialTheme.typography.bodyMedium)
            Text(code, fontFamily = FontFamily.Monospace, fontSize = 22.sp)
            Text(stringResource(R.string.code_warning), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(if (forSetup) R.string.code_not_active_setup else R.string.code_not_active_new),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onDone, enabled = enabled) { Text(stringResource(R.string.code_done)) }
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
    ParentMessage.NewCodeActive -> stringResource(R.string.msg_new_code_active)
    is ParentMessage.CodeExpired ->
        stringResource(if (message.duringSetup) R.string.msg_code_expired_setup else R.string.msg_code_expired_new)
    ParentMessage.Unlocked -> stringResource(R.string.msg_unlocked)
    ParentMessage.Locked -> stringResource(R.string.msg_locked)
    ParentMessage.TryAgain -> stringResource(R.string.msg_try_again)
}
