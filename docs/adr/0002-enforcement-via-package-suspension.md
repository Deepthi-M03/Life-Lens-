# ADR-0002: Enforce with Device Owner package suspension

* Status: Accepted (2026-12-17)

## Context

LifeLens must actually stop a restricted app from being used. Options considered:

1. **Detect launch, then draw an overlay** (UsageStatsManager polling or AccessibilityService).
   Polling is delayed, so the app is briefly usable. Overlays can be dismissed or raced.
   AccessibilityService for this purpose conflicts with Google Play policy.
2. **Device Owner `DevicePolicyManager.setPackagesSuspended`.** The OS itself refuses to launch
   the app and shows a system dialog. The state persists across reboots and is enforced by the
   system, not by LifeLens staying alive.
3. `setApplicationHidden`: removes the app from the launcher entirely, which is more disruptive
   and confusing for the user.

## Decision

Use option 2. Model: **restricted apps stay suspended**. A later milestone unsuspends an app
for a time window after a successful verification, then re-suspends it.

Safety rules:

* A never-suspend list: LifeLens itself, the default launcher, Settings, the dialer, System UI,
  the package installer and the permission controller (resolved at runtime + a static list).
* Android also refuses some packages itself; those are reported as `REJECTED_BY_SYSTEM`.
* Policy is stored only after the OS confirms. The UI shows the OS-reported state.
* UsageStatsManager is used for information only, never for enforcement.

## Consequences

* Requires Device Owner, which means provisioning on a factory-reset device (docs/Provisioning.md).
* The block dialog is system UI that LifeLens can barely customise.
* Behaviour on OEM builds (Samsung, Xiaomi, ...) is unverified until tested on real hardware.
