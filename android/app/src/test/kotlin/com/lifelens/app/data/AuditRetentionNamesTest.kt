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
    fun `lift actions are the actions that can restrict an app`() {
        assertEquals(
            listOf(PolicyRepository.ACTION_SUSPEND, PolicyRepository.ACTION_RECONCILE, PolicyRepository.ACTION_BLOCK_UNINSTALL),
            AuditRetention.LIFT_ACTIONS,
        )
    }
}
