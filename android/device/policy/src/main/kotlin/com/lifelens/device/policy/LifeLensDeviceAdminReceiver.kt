package com.lifelens.device.policy

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.lifelens.core.common.log.LifeLensLog

/**
 * The device-admin component that Device Owner is assigned to:
 * `adb shell dpm set-device-owner <applicationId>/com.lifelens.device.policy.LifeLensDeviceAdminReceiver`
 */
class LifeLensDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        LifeLensLog.i(TAG, "Device admin enabled")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        LifeLensLog.w(TAG, "Device admin disabled")
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        LifeLensLog.i(TAG, "Provisioning complete")
    }

    companion object {
        private const val TAG = "AdminReceiver"

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, LifeLensDeviceAdminReceiver::class.java)
    }
}
