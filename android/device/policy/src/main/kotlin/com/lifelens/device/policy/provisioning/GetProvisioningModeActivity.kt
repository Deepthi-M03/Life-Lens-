package com.lifelens.device.policy.provisioning

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.lifelens.core.common.log.LifeLensLog

/**
 * Android 12+ provisioning step: the setup wizard asks which mode the DPC wants.
 * LifeLens only supports a fully managed device (Device Owner).
 *
 * Status: declared and compiled; not yet exercised end-to-end (needs QR provisioning, Milestone 6).
 */
class GetProvisioningModeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        val allowed = intent.getIntegerArrayListExtra(
            DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES,
        ).orEmpty()
        val fullyManaged = DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE
        if (allowed.isNotEmpty() && fullyManaged !in allowed) {
            LifeLensLog.w(TAG, "Fully managed mode not offered (allowed=$allowed); cancelling")
            setResult(RESULT_CANCELED)
        } else {
            setResult(
                RESULT_OK,
                Intent().putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE, fullyManaged),
            )
        }
        finish()
    }

    private companion object {
        const val TAG = "Provisioning"
    }
}
