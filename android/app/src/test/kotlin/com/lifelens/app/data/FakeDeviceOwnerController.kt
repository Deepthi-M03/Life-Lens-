package com.lifelens.app.data

import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.RejectionReason
import com.lifelens.device.policy.SuspensionOutcome
import com.lifelens.device.policy.SuspensionState

/** In-memory stand-in for the OS. Used only in JVM tests; never shipped. */
class FakeDeviceOwnerController(
    var deviceOwner: Boolean = true,
    var installed: MutableSet<String> = mutableSetOf(),
    var protected: Set<String> = emptySet(),
    var systemRefuses: Set<String> = emptySet(),
    var throwOnSuspend: Throwable? = null,
) : DeviceOwnerController {

    val suspended = mutableSetOf<String>()

    override fun isDeviceOwner() = deviceOwner
    override fun protectedPackages() = protected

    override fun setSuspended(packageNames: Collection<String>, suspended: Boolean): SuspensionOutcome {
        if (!deviceOwner) return SuspensionOutcome.NotDeviceOwner
        throwOnSuspend?.let { return SuspensionOutcome.Failed(it) }
        val applied = mutableSetOf<String>()
        val rejected = mutableMapOf<String, RejectionReason>()
        for (pkg in packageNames) {
            when {
                suspended && pkg in protected -> rejected[pkg] = RejectionReason.PROTECTED_PACKAGE
                pkg !in installed -> rejected[pkg] = RejectionReason.NOT_INSTALLED
                pkg in systemRefuses -> rejected[pkg] = RejectionReason.REJECTED_BY_SYSTEM
                else -> {
                    if (suspended) this.suspended += pkg else this.suspended -= pkg
                    applied += pkg
                }
            }
        }
        return SuspensionOutcome.Completed(applied, rejected)
    }

    override fun suspensionState(packageName: String): SuspensionState = when {
        !deviceOwner -> SuspensionState.Unknown("not Device Owner")
        packageName !in installed -> SuspensionState.NotInstalled
        packageName in suspended -> SuspensionState.Suspended
        else -> SuspensionState.NotSuspended
    }
}
