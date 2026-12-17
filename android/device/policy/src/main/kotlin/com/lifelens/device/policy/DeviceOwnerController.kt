package com.lifelens.device.policy

/**
 * The only path through which LifeLens changes OS-level app access.
 *
 * Implementations must report what the OS actually did. They never pretend a restriction was
 * applied: when the app is not Device Owner, the result is [SuspensionOutcome.NotDeviceOwner].
 */
interface DeviceOwnerController {

    /** True only if this app is the device's Device Owner, as reported by DevicePolicyManager. */
    fun isDeviceOwner(): Boolean

    /** Packages that are never suspended, because suspending them could lock the user out. */
    fun protectedPackages(): Set<String>

    /**
     * Suspends or unsuspends [packageNames] with `DevicePolicyManager.setPackagesSuspended`.
     * Protected packages are refused only when suspending; unsuspending is always allowed.
     */
    fun setSuspended(packageNames: Collection<String>, suspended: Boolean): SuspensionOutcome

    /** Reads the suspension state back from the OS. */
    fun suspensionState(packageName: String): SuspensionState
}

sealed interface SuspensionOutcome {
    /** The call reached the OS. [applied] packages changed state; [rejected] did not. */
    data class Completed(
        val applied: Set<String>,
        val rejected: Map<String, RejectionReason>,
    ) : SuspensionOutcome

    /** Nothing was attempted because this app is not Device Owner. */
    data object NotDeviceOwner : SuspensionOutcome

    /** The OS threw. Nothing should be assumed about the state. */
    data class Failed(val error: Throwable) : SuspensionOutcome
}

enum class RejectionReason {
    /** On the LifeLens never-suspend list (launcher, Settings, dialer, LifeLens itself...). */
    PROTECTED_PACKAGE,

    /** Not installed, or not visible to LifeLens. */
    NOT_INSTALLED,

    /** DevicePolicyManager returned it in its "could not be suspended" list. */
    REJECTED_BY_SYSTEM,
}

sealed interface SuspensionState {
    data object Suspended : SuspensionState
    data object NotSuspended : SuspensionState
    data object NotInstalled : SuspensionState
    data class Unknown(val reason: String) : SuspensionState
}
