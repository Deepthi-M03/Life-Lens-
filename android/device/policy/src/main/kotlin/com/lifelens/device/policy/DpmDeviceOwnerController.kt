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

    override fun setUninstallBlocked(packageName: String, blocked: Boolean): UninstallBlockOutcome {
        if (!isDeviceOwner()) {
            LifeLensLog.w(TAG, "setUninstallBlocked($blocked) refused: not Device Owner")
            return UninstallBlockOutcome.NotDeviceOwner
        }
        if (blocked && !isInstalled(packageName)) return UninstallBlockOutcome.NotInstalled
        try {
            dpm.setUninstallBlocked(admin, packageName, blocked)
        } catch (e: RuntimeException) {
            LifeLensLog.e(TAG, "setUninstallBlocked($blocked) threw for $packageName", e)
            return UninstallBlockOutcome.Failed(e.message ?: e.javaClass.simpleName)
        }
        // Read back: report what Android now says, not what was requested.
        return when (val state = uninstallBlockState(packageName)) {
            UninstallBlockState.Blocked ->
                if (blocked) UninstallBlockOutcome.Applied else UninstallBlockOutcome.Failed("still blocked after unblocking")
            UninstallBlockState.NotBlocked ->
                if (!blocked) UninstallBlockOutcome.Applied else UninstallBlockOutcome.Failed("not blocked after blocking")
            is UninstallBlockState.Unknown -> UninstallBlockOutcome.Failed("state unknown: ${state.reason}")
        }.also { LifeLensLog.i(TAG, "setUninstallBlocked($blocked) $packageName: $it") }
    }

    override fun uninstallBlockState(packageName: String): UninstallBlockState {
        if (!isDeviceOwner()) return UninstallBlockState.Unknown("not Device Owner")
        return try {
            if (dpm.isUninstallBlocked(admin, packageName)) UninstallBlockState.Blocked else UninstallBlockState.NotBlocked
        } catch (e: RuntimeException) {
            LifeLensLog.e(TAG, "isUninstallBlocked threw", e)
            UninstallBlockState.Unknown(e.message ?: e.javaClass.simpleName)
        }
    }

    override fun clearDeviceOwner(): OwnerRemoval {
        if (!isDeviceOwner()) return OwnerRemoval.NotDeviceOwner
        try {
            // Deprecated since API 26 but still the only way for the Device Owner to remove itself.
            @Suppress("DEPRECATION")
            dpm.clearDeviceOwnerApp(appContext.packageName)
        } catch (e: RuntimeException) {
            LifeLensLog.e(TAG, "clearDeviceOwnerApp threw", e)
            return OwnerRemoval.Failed(e.message ?: e.javaClass.simpleName)
        }
        if (isDeviceOwner()) {
            LifeLensLog.e(TAG, "clearDeviceOwnerApp returned but LifeLens is still Device Owner")
            return OwnerRemoval.Failed("still Device Owner after clearDeviceOwnerApp")
        }
        // Normally removed together with Device Owner; if the admin is still active, the app
        // could not be uninstalled, so deactivate it too.
        try {
            if (dpm.isAdminActive(admin)) dpm.removeActiveAdmin(admin)
        } catch (e: RuntimeException) {
            LifeLensLog.w(TAG, "removeActiveAdmin after clearing Device Owner threw: ${e.message}")
        }
        LifeLensLog.i(TAG, "Device Owner cleared")
        return OwnerRemoval.Removed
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
