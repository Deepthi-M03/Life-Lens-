# Architecture

## Overview

```
┌──────────────────────── Android device (enforcement, offline-capable) ─────────────────────────┐
│                                                                                                 │
│  :app  (Compose UI, ViewModels, PolicyRepository, Hilt wiring)                                  │
│    │                                                                                            │
│    ├── :device:policy     DeviceOwnerController ──► DevicePolicyManager.setPackagesSuspended    │
│    │                      LifeLensDeviceAdminReceiver, provisioning activities, protected list  │
│    ├── :device:inventory  PackageManager (launchable apps), UsageStatsManager, AppOps check     │
│    ├── :core:database     Room: app_policy, audit_log                                           │
│    └── :core:common       logging facade, Clock                                                 │
│                                                                                                 │
│  (M3+) CameraX → on-device face detection / liveness / age-group model (frames never stored)    │
└─────────────────────────────────────────────────────────────────────────────────────────────────┘
                     │  (M5+) policy sync, audit upload — no images, no biometrics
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

## Enforcement flow (Milestone 1)

1. The user toggles an app in the **Apps** tab.
2. `PolicyRepository.setRestricted` calls `DeviceOwnerController.setSuspended`.
3. `DpmDeviceOwnerController` refuses if LifeLens is not Device Owner, refuses protected packages
   (launcher, Settings, dialer, LifeLens itself, ...) and packages that aren't installed, then calls
   `DevicePolicyManager.setPackagesSuspended` and records the packages the OS refused.
4. The policy row is written **only if the OS applied the change**. Every attempt is written to
   `audit_log` with its real outcome.
5. The UI re-reads the state from the OS (`isPackageSuspended`), so it shows what Android
   reports, not what was requested.
6. On every app start, `PolicyRepository.reconcile()` re-applies any stored restriction that the
   OS no longer reports as suspended.

## Threat model (summary)

| Threat | M1 status | Mitigation (milestone) |
|---|---|---|
| Child toggles restrictions in LifeLens | **Open** | Parent PIN + Keystore (M2) |
| Safe mode / factory reset / USB debugging bypass | **Open** | `DISALLOW_SAFE_BOOT`, `DISALLOW_FACTORY_RESET`, `DISALLOW_DEBUGGING_FEATURES` in release (M2) |
| Bug suspends critical apps → device lockout | Mitigated | Never-suspend list; testOnly debug builds removable via adb |
| Uninstalling LifeLens | Expected to be blocked by OS (**not yet verified**) | Android is documented to block uninstalling the active Device Owner; to be tested on a disposable emulator |
| Policy data tampering via backup | Mitigated | `allowBackup=false` |
| Photo/screen spoofing of the age check | N/A in M1 | Active liveness challenges (M3); still not foolproof |
| Adult verifies, child then uses device | N/A in M1 | Time-limited unlock windows, re-verification (M5) |
| Biometric data leak | N/A in M1 | On-device only, nothing persisted (ADR-0004) |
