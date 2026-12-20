package com.lifelens.device.policy

/**
 * Read-only view of Device Owner state. This is what screens get: it cannot change anything.
 */
interface DeviceOwnerStatus {

    /** True only if this app is the device's Device Owner, as reported by DevicePolicyManager. */
    fun isDeviceOwner(): Boolean

    /** Packages that are never suspended, because suspending them could lock the user out. */
    fun protectedPackages(): Set<String>

    /** Reads the suspension state back from the OS. */
    fun suspensionState(packageName: String): SuspensionState

    /** Reads back from the OS whether LifeLens blocks uninstalling [packageName]. */
    fun uninstallBlockState(packageName: String): UninstallBlockState

    /** Reads back from the OS whether [hardening] is in force. */
    fun hardeningState(hardening: Hardening): HardeningState
}

/**
 * The only path through which LifeLens changes OS-level app access. Only the policy layer
 * (PolicyRepository, and the recovery flow) may hold one; screens get [DeviceOwnerStatus].
 * An architecture test in :app enforces this.
 *
 * Implementations must report what the OS actually did. They never pretend a restriction was
 * applied: when the app is not Device Owner, the result is [SuspensionOutcome.NotDeviceOwner].
 */
interface DeviceOwnerController : DeviceOwnerStatus {

    /**
     * Suspends or unsuspends [packageNames] with `DevicePolicyManager.setPackagesSuspended`.
     * Protected packages are refused only when suspending; unsuspending is always allowed.
     */
    fun setSuspended(packageNames: Collection<String>, suspended: Boolean): SuspensionOutcome

    /**
     * Blocks or allows uninstalling [packageName] with `DevicePolicyManager.setUninstallBlocked`,
     * so a restricted app can't be uninstalled and reinstalled unrestricted. Blocking needs the
     * package installed; allowing is always attempted. A block outlives Device Owner, so recovery
     * must lift every block before giving up Device Owner.
     */
    fun setUninstallBlocked(packageName: String, blocked: Boolean): UninstallBlockOutcome

    /**
     * Turns one device-hardening restriction on or off, then reads the state back. Turning off
     * is always attempted. Hardening outlives nothing by itself, but some of it (debugging off,
     * keyboards limited) would make the phone hard to manage, so recovery must lift all of it
     * before giving up Device Owner.
     */
    fun setHardening(hardening: Hardening, on: Boolean): HardeningOutcome

    /**
     * Gives up Device Owner, so LifeLens becomes an ordinary app that can be uninstalled.
     * Irreversible: re-provisioning needs a wiped device. Only the recovery flow may call this,
     * and only after every restriction has been lifted and verified.
     */
    fun clearDeviceOwner(): OwnerRemoval
}

sealed interface OwnerRemoval {
    /** Android confirms LifeLens is no longer Device Owner. */
    data object Removed : OwnerRemoval

    /** LifeLens was not Device Owner to begin with. */
    data object NotDeviceOwner : OwnerRemoval

    /** The call threw, or Android still reports LifeLens as Device Owner afterwards. */
    data class Failed(val message: String) : OwnerRemoval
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

sealed interface UninstallBlockOutcome {
    /** Android now reports the requested state. */
    data object Applied : UninstallBlockOutcome

    /** Nothing was attempted because this app is not Device Owner. */
    data object NotDeviceOwner : UninstallBlockOutcome

    /** Blocking was not attempted because the package is not installed. */
    data object NotInstalled : UninstallBlockOutcome

    /** The call threw, or Android reports a different state afterwards. */
    data class Failed(val message: String) : UninstallBlockOutcome
}

sealed interface UninstallBlockState {
    data object Blocked : UninstallBlockState
    data object NotBlocked : UninstallBlockState
    data class Unknown(val reason: String) : UninstallBlockState
}

sealed interface SuspensionState {
    data object Suspended : SuspensionState
    data object NotSuspended : SuspensionState
    data object NotInstalled : SuspensionState
    data class Unknown(val reason: String) : SuspensionState
}

/**
 * Device-hardening restrictions LifeLens can apply as Device Owner (release builds only).
 *
 * Deliberately **not** here: blocking factory reset. If the PIN and the recovery code are both
 * lost, a factory reset from Settings must stay possible (parent decision, Milestone 3 stage 4).
 * Tests check that no hardening ever touches factory reset.
 */
enum class Hardening(val auditKey: String) {
    /** `UserManager.DISALLOW_ADD_USER`: no new users or guests to escape restrictions in. */
    NO_ADD_USER("no_add_user"),

    /** `UserManager.DISALLOW_SAFE_BOOT`: safe mode would start the phone without LifeLens's restrictions. */
    NO_SAFE_BOOT("no_safe_boot"),

    /** `UserManager.DISALLOW_DEBUGGING_FEATURES`: no USB debugging (adb) to tamper with the phone. */
    NO_DEBUGGING("no_debugging_features"),

    /** `setPermittedInputMethods(empty)`: only the phone's own keyboards, so none can log typing. */
    SYSTEM_KEYBOARDS_ONLY("system_keyboards_only"),

    /** `setPermittedAccessibilityServices(empty)`: only built-in accessibility services, which can read the screen. */
    SYSTEM_ACCESSIBILITY_ONLY("system_accessibility_only"),
    ;

    companion object {
        fun fromAuditKey(key: String): Hardening? = entries.firstOrNull { it.auditKey == key }
    }
}

sealed interface HardeningOutcome {
    /** Android now reports the requested state. */
    data object Applied : HardeningOutcome

    /** Nothing was attempted because this app is not Device Owner. */
    data object NotDeviceOwner : HardeningOutcome

    /** The call threw or was refused, or Android reports a different state afterwards. */
    data class Failed(val message: String) : HardeningOutcome
}

sealed interface HardeningState {
    data object On : HardeningState
    data object Off : HardeningState
    data class Unknown(val reason: String) : HardeningState
}
