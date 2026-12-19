# Architecture

## Overview

```
┌──────────────────────── Android device (enforcement, offline-capable) ─────────────────────────┐
│                                                                                                 │
│  :app  (Compose UI, ViewModels, PolicyRepository, RecoveryCoordinator, Hilt wiring)             │
│    │                                                                                            │
│    ├── :device:policy     DeviceOwnerController ──► DevicePolicyManager.setPackagesSuspended    │
│    │                      LifeLensDeviceAdminReceiver, provisioning activities, protected list  │
│    ├── :device:inventory  PackageManager (launchable apps), UsageStatsManager, AppOps check     │
│    ├── :core:security     PIN / recovery-code verifiers, Keystore sealing, lockout, session     │
│    ├── :core:database     Room v3: app_policy, audit_log, suspension/hardening ledgers, recovery│
│    └── :core:common       logging facade, Clock, ElapsedClock, BootCounter                      │
│                                                                                                 │
│  (M4+) CameraX → on-device face detection / liveness / age-group model (frames never stored)    │
└─────────────────────────────────────────────────────────────────────────────────────────────────┘
                     │  (M6+) policy sync, audit upload — no images, no biometrics
                     ▼
┌──────────── backend/ (FastAPI) ────────────┐
│ health (M1) · policy sync · audit store     │
│ offline model evaluation (OpenCV)           │
│ SQLite (dev) → PostgreSQL (prod)            │
└─────────────────────────────────────────────┘
```

## Key decisions

| ADR | Decision |
|---|---|
| [0001](adr/0001-monorepo-and-module-layout.md) | Monorepo; DI-free library modules, all wiring in `:app` |
| [0002](adr/0002-enforcement-via-package-suspension.md) | Enforce with Device Owner package suspension, not overlays or AccessibilityService |
| [0003](adr/0003-build-toolchain.md) | AGP 9.0.1 on cached Gradle 9.1.0, daemon pinned to JDK 21 |
| [0004](adr/0004-privacy-and-on-device-inference.md) | On-device inference; no facial data leaves the device or is persisted |

## Enforcement flow (Milestones 1–2)

1. The parent unlocks in the **Parent** tab. `ParentAuthenticator` checks the PIN against its
   PBKDF2 verifier (sealed with an Android Keystore key) and `ParentSessionManager` opens a
   5-minute in-memory session.
2. The parent toggles an app in the **Apps** tab; the ViewModel calls
   `PolicyRepository.setRestricted`. ViewModels only see the read-only `DeviceOwnerStatus`.
3. Under the shared `PolicyLock`, `PolicyRepository` refuses if there is no session
   (`AUTH_REQUIRED`) or a removal is in progress (`RECOVERY_IN_PROGRESS`), writes the package to
   `suspension_ledger` **before** restricting it, then calls `DeviceOwnerController.setSuspended`.
4. `DpmDeviceOwnerController` refuses if LifeLens is not Device Owner, refuses protected packages
   (launcher, Settings, dialer, LifeLens itself, ...) and packages that aren't installed, then calls
   `DevicePolicyManager.setPackagesSuspended` and records the packages the OS refused.
5. The policy row is written **only if the OS applied the change**. Every attempt is written to
   `audit_log` with its real outcome. The UI re-reads the state from the OS.
6. Once the suspension is applied, the app is also blocked from being uninstalled
   (`setUninstallBlocked`); lifting a restriction lifts the block.
7. On every app start, `RecoveryCoordinator.resumeAfterRestart()` continues an interrupted removal
   (lifting only), then `PolicyRepository.reconcile()` re-applies stored suspensions and uninstall
   blocks the OS lost. `RestrictionGuard` runs the same check on boot, after LifeLens updates,
   every 15 minutes (JobScheduler) and on app installs while LifeLens's process is active.

`ArchitectureTest` fails the build if anything other than `PolicyRepository` and
`RecoveryCoordinator` can change OS state.

## Removal flow (Milestone 2)

`RecoveryCoordinator.recover` needs the PIN **or** the recovery code (no session), marks
`recovery_state` `IN_PROGRESS`, lifts every candidate package (ledger ∪ stored policy ∪ audit
history; an app named only in audit entries that are being trimmed is added to the ledger first), lifts their uninstall blocks, checks each with Android, and only if none is still
suspended or blocked calls
`clearDeviceOwnerApp`, reads the result back, and marks `COMPLETED`. See the
[Recovery runbook](RecoveryRunbook.md).

## Threat model (summary)

Full version: [ThreatModel.md](ThreatModel.md).

| Threat | Status | Mitigation (milestone) |
|---|---|---|
| Child toggles restrictions in LifeLens | Mitigated | Parent PIN, checked in the policy layer (M2) |
| Bug suspends critical apps → device lockout | Mitigated | Never-suspend list; verified removal; testOnly debug builds removable via adb |
| Parent loses the PIN | Mitigated | Recovery code (M2) |
| Uninstall / reinstall of a restricted app | Mitigated | Restricted apps are uninstall-blocked (verified, M3); restrictions re-checked on boot, updates and every 15 minutes |
| Extra users, safe mode, USB debugging | Mitigated (verified on the emulator, M3 stage 4) | "Protect this phone", release builds only (M3 stage 4); recovery turns every item off and verifies before giving up Device Owner |
| Factory reset | **Accepted** | Never blocked: it is the last-resort recovery when the PIN and recovery code are both lost |
| Keylogger keyboard captures the PIN | Mitigated | In-app PIN pad (M3, verified); with "Protect this phone", system keyboards only (M3 stage 4, applied on the emulator) |
| Uninstalling LifeLens | Mitigated | Android refuses it for the active Device Owner (verified with a release build, M3) |
| Policy data tampering via backup | Mitigated | `allowBackup=false` |
| Photo/screen spoofing of the age check | N/A yet | Active liveness challenges (M4); still not foolproof |
| Adult verifies, child then uses device | N/A yet | Time-limited unlock windows, re-verification (M6) |
| Biometric data leak | N/A yet | On-device only, nothing persisted (ADR-0004) |
