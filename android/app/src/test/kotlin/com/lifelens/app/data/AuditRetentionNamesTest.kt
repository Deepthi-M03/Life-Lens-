package com.lifelens.app.data

import com.lifelens.core.database.AuditRetention
import org.junit.Assert.assertEquals
import org.junit.Test

/** The retention rule names actions and outcomes by string; they must match what the app writes. */
class AuditRetentionNamesTest {

    @Test
    fun `security and recovery entries are the ones kept`() {
        assertEquals(
            listOf(RecoveryCoordinator.ACTION_RECOVERY, PolicyRepository.ACTION_HARDEN, PolicyRepository.ACTION_UNHARDEN),
            AuditRetention.KEPT_ACTIONS,
        )
        assertEquals(
            listOf(PolicyRepository.OUTCOME_AUTH_REQUIRED, PolicyRepository.OUTCOME_RECOVERY_IN_PROGRESS),
            AuditRetention.KEPT_OUTCOMES,
        )
    }

    @Test
    fun `refusals are the outcomes written when an attempt is refused`() {
        assertEquals(
            listOf(RecoveryCoordinator.OUTCOME_NOT_AUTHORIZED, PolicyRepository.OUTCOME_AUTH_REQUIRED, PolicyRepository.OUTCOME_RECOVERY_IN_PROGRESS),
            AuditRetention.REFUSAL_OUTCOMES,
        )
        // NOT_AUTHORIZED is only ever written with the RECOVERY action, which is kept.
        assertEquals(true, AuditRetention.isRefusal(RecoveryCoordinator.ACTION_RECOVERY, RecoveryCoordinator.OUTCOME_NOT_AUTHORIZED))
    }

    @Test
    fun `lift actions are the actions that can restrict an app`() {
        assertEquals(
            listOf(PolicyRepository.ACTION_SUSPEND, PolicyRepository.ACTION_RECONCILE, PolicyRepository.ACTION_BLOCK_UNINSTALL),
            AuditRetention.LIFT_ACTIONS,
        )
    }
}
