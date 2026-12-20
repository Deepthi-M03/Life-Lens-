package com.lifelens.app.data

import com.lifelens.device.policy.DeviceOwnerController
import com.lifelens.device.policy.Hardening
import com.lifelens.device.policy.HardeningOutcome
import com.lifelens.device.policy.HardeningState
import com.lifelens.device.policy.OwnerRemoval
import com.lifelens.device.policy.RejectionReason
import com.lifelens.device.policy.SuspensionOutcome
import com.lifelens.device.policy.SuspensionState
import com.lifelens.device.policy.UninstallBlockOutcome
import com.lifelens.device.policy.UninstallBlockState

/** In-memory stand-in for the OS. Used only in JVM tests; never shipped. */
class FakeDeviceOwnerController(
    var deviceOwner: Boolean = true,
    var installed: MutableSet<String> = mutableSetOf(),
    var protected: Set<String> = emptySet(),
    var systemRefuses: Set<String> = emptySet(),
    var throwOnSuspend: Throwable? = null,
) : DeviceOwnerController {

    val suspended = mutableSetOf<String>()

    /** Every setSuspended call, in order, so tests can assert nothing reached the "OS". */
    val calls = mutableListOf<Pair<Collection<String>, Boolean>>()

    /** Simulates the process dying inside the OS call (the exception escapes). */
    var crashInsideCall: RuntimeException? = null

    override fun isDeviceOwner() = deviceOwner
    override fun protectedPackages() = protected

    override fun setSuspended(packageNames: Collection<String>, suspended: Boolean): SuspensionOutcome {
        calls += packageNames.toList() to suspended
        crashInsideCall?.let { throw it }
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

    /** When set, clearDeviceOwner fails with this message and LifeLens stays Device Owner. */
    var refuseOwnerRemoval: String? = null
    var ownerRemovalCalls = 0

    override fun clearDeviceOwner(): OwnerRemoval {
        ownerRemovalCalls++
        if (!deviceOwner) return OwnerRemoval.NotDeviceOwner
        refuseOwnerRemoval?.let { return OwnerRemoval.Failed(it) }
        deviceOwner = false
        return OwnerRemoval.Removed
    }

    /** Packages whose uninstall is blocked. Like Android, this survives losing Device Owner. */
    val uninstallBlocked = mutableSetOf<String>()

    /** Every setUninstallBlocked call, in order. */
    val blockCalls = mutableListOf<Pair<String, Boolean>>()

    /** Packages for which setUninstallBlocked fails (state unchanged). */
    var refuseBlockChange: Set<String> = emptySet()

    override fun setUninstallBlocked(packageName: String, blocked: Boolean): UninstallBlockOutcome {
        blockCalls += packageName to blocked
        if (!deviceOwner) return UninstallBlockOutcome.NotDeviceOwner
        if (blocked && packageName !in installed) return UninstallBlockOutcome.NotInstalled
        if (packageName in refuseBlockChange) return UninstallBlockOutcome.Failed("refused by fake")
        if (blocked) uninstallBlocked += packageName else uninstallBlocked -= packageName
        return UninstallBlockOutcome.Applied
    }

    override fun uninstallBlockState(packageName: String): UninstallBlockState = when {
        !deviceOwner -> UninstallBlockState.Unknown("not Device Owner")
        packageName in uninstallBlocked -> UninstallBlockState.Blocked
        else -> UninstallBlockState.NotBlocked
    }

    /** Hardening Android reports as on. Survives losing Device Owner, like the real restrictions. */
    val hardening = mutableSetOf<Hardening>()

    /** Every setHardening call, in order. */
    val hardeningCalls = mutableListOf<Pair<Hardening, Boolean>>()

    /** Items for which setHardening fails (state unchanged). */
    var refuseHardening: Set<Hardening> = emptySet()

    /** Simulates the process dying inside a setHardening call (the exception escapes). */
    var crashInsideHardening: RuntimeException? = null

    override fun setHardening(hardening: Hardening, on: Boolean): HardeningOutcome {
        hardeningCalls += hardening to on
        crashInsideHardening?.let { throw it }
        if (!deviceOwner) return HardeningOutcome.NotDeviceOwner
        if (hardening in refuseHardening) return HardeningOutcome.Failed("refused by fake")
        if (on) this.hardening += hardening else this.hardening -= hardening
        return HardeningOutcome.Applied
    }

    override fun hardeningState(hardening: Hardening): HardeningState = when {
        !deviceOwner -> HardeningState.Unknown("not Device Owner")
        hardening in this.hardening -> HardeningState.On
        else -> HardeningState.Off
    }

    override fun suspensionState(packageName: String): SuspensionState = when {
        !deviceOwner -> SuspensionState.Unknown("not Device Owner")
        packageName !in installed -> SuspensionState.NotInstalled
        packageName in suspended -> SuspensionState.Suspended
        else -> SuspensionState.NotSuspended
    }
}
