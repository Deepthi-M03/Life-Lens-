package com.lifelens.device.policy.provisioning

import android.app.Activity
import android.os.Bundle
import com.lifelens.core.common.log.LifeLensLog

/**
 * Android 12+ provisioning step: the DPC applies its initial policies, then returns OK.
 * Milestone 1 applies no policies at provisioning time; restrictions are set later from the UI.
 *
 * Status: declared and compiled; not yet exercised end-to-end (needs QR provisioning, Milestone 7).
 */
class PolicyComplianceActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LifeLensLog.i("Provisioning", "Admin policy compliance requested")
        setResult(RESULT_OK)
        finish()
    }
}
