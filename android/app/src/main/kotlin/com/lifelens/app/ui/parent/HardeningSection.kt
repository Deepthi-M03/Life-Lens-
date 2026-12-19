package com.lifelens.app.ui.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifelens.app.R
import com.lifelens.app.data.HardeningResult
import com.lifelens.device.policy.Hardening
import com.lifelens.device.policy.HardeningState

/** "Protect this phone": one switch for every hardening item, with Android's state per item. */
@Composable
fun HardeningSection(unlocked: Boolean, viewModel: HardeningViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(unlocked) { viewModel.refresh() }

    Text(stringResource(R.string.hardening_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.hardening_help), style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.hardening_switch), modifier = Modifier.weight(1f))
        Switch(
            checked = state.wanted,
            // Turning off is allowed in any build; turning on only where hardening is available.
            enabled = unlocked && !state.busy && (state.available || state.wanted),
            onCheckedChange = viewModel::setOn,
        )
    }
    when {
        !state.available -> Text(stringResource(R.string.hardening_release_only), style = MaterialTheme.typography.bodySmall)
        !unlocked -> Text(stringResource(R.string.hardening_unlock_first), style = MaterialTheme.typography.bodySmall)
    }
    if (state.busy) CheckingIndicator()
    state.result?.let { Text(hardeningResultText(it, state.wanted), style = MaterialTheme.typography.bodyMedium) }
    Hardening.entries.forEach { h ->
        val itemState = state.items[h]
        Text(
            "• " + stringResource(hardeningLabel(h)) + " — " + stringResource(
                when (itemState) {
                    HardeningState.On -> R.string.hardening_state_on
                    HardeningState.Off -> R.string.hardening_state_off
                    is HardeningState.Unknown, null -> R.string.hardening_state_unknown
                },
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun hardeningLabel(h: Hardening): Int = when (h) {
    Hardening.NO_ADD_USER -> R.string.hardening_no_add_user
    Hardening.NO_SAFE_BOOT -> R.string.hardening_no_safe_boot
    Hardening.NO_DEBUGGING -> R.string.hardening_no_debugging
    Hardening.SYSTEM_KEYBOARDS_ONLY -> R.string.hardening_keyboards
    Hardening.SYSTEM_ACCESSIBILITY_ONLY -> R.string.hardening_accessibility
}

@Composable
private fun hardeningResultText(result: HardeningResult, wanted: Boolean): String = when (result) {
    is HardeningResult.Done ->
        if (result.failed.isNotEmpty()) {
            stringResource(R.string.hardening_msg_partial, result.failed.entries.joinToString("; ") { (h, why) -> "${h.auditKey} ($why)" })
        } else {
            stringResource(if (wanted) R.string.hardening_msg_on else R.string.hardening_msg_off)
        }
    HardeningResult.AuthRequired -> stringResource(R.string.hardening_msg_auth)
    HardeningResult.NotAvailable -> stringResource(R.string.hardening_msg_not_available)
    HardeningResult.NotDeviceOwner -> stringResource(R.string.hardening_msg_not_owner)
    HardeningResult.RecoveryInProgress -> stringResource(R.string.hardening_msg_recovery)
}
