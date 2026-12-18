package com.lifelens.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.lifelens.app.R
import com.lifelens.app.data.ReconcileReport
import com.lifelens.app.data.RestrictionResult
import com.lifelens.device.policy.RejectionReason

/** A result to show the user. ViewModels emit these; the UI turns them into text. */
sealed interface UserMessage {
    data class Restriction(val label: String, val restricted: Boolean, val result: RestrictionResult) : UserMessage
    data class Reconciled(val report: ReconcileReport) : UserMessage
}

@Composable
fun UserMessage.text(): String = when (this) {
    is UserMessage.Restriction -> when (result) {
        RestrictionResult.Applied ->
            if (restricted) stringResource(R.string.result_suspended, label) else stringResource(R.string.result_unsuspended, label)
        is RestrictionResult.Rejected -> when (result.reason) {
            RejectionReason.PROTECTED_PACKAGE -> stringResource(R.string.result_rejected_protected, label)
            RejectionReason.NOT_INSTALLED -> stringResource(R.string.result_rejected_not_installed, label)
            RejectionReason.REJECTED_BY_SYSTEM -> stringResource(R.string.result_rejected_system, label)
        }
        RestrictionResult.NotDeviceOwner -> stringResource(R.string.result_not_device_owner)
        is RestrictionResult.Failed -> stringResource(R.string.result_failed, result.message)
        RestrictionResult.AuthRequired -> stringResource(R.string.result_auth_required)
        RestrictionResult.RecoveryInProgress -> stringResource(R.string.result_recovery_in_progress)
    }
    is UserMessage.Reconciled -> when (val r = report) {
        ReconcileReport.NotDeviceOwner -> stringResource(R.string.result_not_device_owner)
        ReconcileReport.RecoveryInProgress -> stringResource(R.string.result_recovery_in_progress)
        is ReconcileReport.Done -> stringResource(R.string.result_reconciled, r.checked, r.reapplied, r.failed)
    }
}
