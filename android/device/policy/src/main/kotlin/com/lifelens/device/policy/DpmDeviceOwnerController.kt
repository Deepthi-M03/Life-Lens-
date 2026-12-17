package com.lifelens.device.policy

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.lifelens.core.common.log.LifeLensLog

/** [DeviceOwnerController] backed by the real `DevicePolicyManager`. */
class DpmDeviceOwnerController(
    context: Context,
    private val protectedPackageProvider: ProtectedPackageProvider,
) : DeviceOwnerController {

    private val appContext = context.applicationContext
    private val dpm: DevicePolicyManager = appContext.getSystemService(DevicePolicyManager::class.java)
    private val pm: PackageManager = appContext.packageManager
    private val admin: ComponentName = LifeLensDeviceAdminReceiver.componentName(appContext)

    override fun isDeviceOwner(): Boolean = dpm.isDeviceOwnerApp(appContext.packageName)

    override fun protectedPackages(): Set<String> = protectedPackageProvider.protectedPackages()

    override fun setSuspended(packageNames: Collection<String>, suspended: Boolean): SuspensionOutcome {
        if (!isDeviceOwner()) {
            LifeLensLog.w(TAG, "setSuspended($suspended) refused: not Device Owner")
            return SuspensionOutcome.NotDeviceOwner
        }

        val rejected = linkedMapOf<String, RejectionReason>()
        val protected = if (suspended) protectedPackages() else emptySet()
        val candidates = packageNames.toSet().filter { pkg ->
            when {
                pkg in protected -> { rejected[pkg] = RejectionReason.PROTECTED_PACKAGE; false }
                !isInstalled(pkg) -> { rejected[pkg] = RejectionReason.NOT_INSTALLED; false }
                else -> true
            }
        }
        if (candidates.isEmpty()) {
            return SuspensionOutcome.Completed(applied = emptySet(), rejected = rejected)
        }

        return try {
            val notChanged = dpm.setPackagesSuspended(admin, candidates.toTypedArray(), suspended).toSet()
            notChanged.forEach { rejected[it] = RejectionReason.REJECTED_BY_SYSTEM }
            val applied = candidates.toSet() - notChanged
            LifeLensLog.i(TAG, "setSuspended($suspended): applied=$applied rejected=$rejected")
            SuspensionOutcome.Completed(applied = applied, rejected = rejected)
        } catch (e: RuntimeException) {
            // SecurityException, IllegalArgumentException, or a system-server failure surfaced
            // as another RuntimeException: report it to the caller instead of crashing.
            LifeLensLog.e(TAG, "setPackagesSuspended threw", e)
            SuspensionOutcome.Failed(e)
        }
    }

    override fun suspensionState(packageName: String): SuspensionState {
        if (!isDeviceOwner()) return SuspensionState.Unknown("not Device Owner")
        return try {
            if (dpm.isPackageSuspended(admin, packageName)) SuspensionState.Suspended else SuspensionState.NotSuspended
        } catch (e: PackageManager.NameNotFoundException) {
            SuspensionState.NotInstalled
        } catch (e: RuntimeException) {
            LifeLensLog.e(TAG, "isPackageSuspended threw", e)
            SuspensionState.Unknown(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun isInstalled(packageName: String): Boolean = try {
        pm.getApplicationInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private companion object {
        const val TAG = "DeviceOwner"
    }
}
