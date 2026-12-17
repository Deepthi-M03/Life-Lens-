# Roadmap

Each milestone lists what is **verified** (with how) and what is **not**. Nothing is called done
without evidence.

## Milestone 1: Device Owner foundation (in progress, branch `feature/native-android-foundation`)

| Item | Status | Evidence |
|---|---|---|
| Gradle project, version catalog, JBR 21 | Built | `gradlew` builds on Gradle 9.1.0 / AGP 9.0.1 |
| Device admin receiver, Android 12+ provisioning activities | Compiled | QR flow not exercised (M6) |
| `DpmDeviceOwnerController` (suspend / unsuspend / protected list) | **Verified on emulator** | `DeviceOwnerSuspensionTest` 3/3 on API 36 as Device Owner (2026-12-17) |
| App inventory, Usage access check | Unit-tested (Robolectric) | |
| Room `app_policy`, `audit_log` | Unit-tested (Robolectric) | |
| `PolicyRepository` (store only after OS confirms; audit; reconcile) | Unit-tested | |
| Compose UI: Status / Apps / Audit | **Verified on emulator** | Screenshots in `docs/evidence/milestone-1/` |
| Unit tests (all modules) | 20 / 20 passing | `gradlew testDebugUnitTest` (JUnit XML) |
| Device Owner via adb on a wiped emulator | **Verified** | `dpm list-owners`: `...LifeLensDeviceAdminReceiver,DeviceOwner` |
| Real suspension, end to end through the UI | **Verified** | `dumpsys package` → `suspended=true`; launching the app opens `ActionDisabledByAdminDialog`, app process not started |
| Survives reboot (Device Owner, suspension, policy, audit log) | **Verified** | Rebooted emulator; all four still present |
| Backend `/health` | Tested (pytest, ruff) | |
| CI (GitHub Actions) | Not started | |

Known gaps, by design in M1: no parent PIN (anyone holding the device can toggle restrictions),
no hardening user restrictions, no camera/AI, emulator only (API 36 `google_apis` x86_64 image).

Findings from the emulator run:
* The system block dialog says "Blocked by work policy … contact your IT admin" (enterprise
  wording). Try `setShortSupportMessage` in M2 to make it parent-friendly (untested).
* Right after a cold boot, `dpm set-device-owner` can be refused with "already some accounts"
  even though the device has 0 accounts; a retry ~1 minute later succeeded.
  `provision-emulator.ps1` now retries, but that retry loop itself has not yet run end to end.
* Not tested: physical devices, OEM builds, minSdk 29–35 devices, QR provisioning.

## Milestone 2: Secure the controls
Parent PIN (Argon2/PBKDF2 hash, Android Keystore), hardening user restrictions in release builds
(`DISALLOW_SAFE_BOOT`, `DISALLOW_FACTORY_RESET`, `DISALLOW_DEBUGGING_FEATURES`, `DISALLOW_ADD_USER`),
in-app `clearDeviceOwnerApp` behind the PIN, CI.

## Milestone 3: Camera, face detection, liveness (on-device)
CameraX, ML Kit face detection, active liveness challenge. Frames never persisted.

## Milestone 4: Age-group model and evaluation
LiteRT age-group classifier with a confidence threshold. Backend OpenCV evaluation pipeline
measuring per-group accuracy and bias on consented local datasets.

## Milestone 5: Time-windowed unlock
Verify → unsuspend for N minutes → re-suspend (WorkManager / AlarmManager with `elapsedRealtime`).
Policy sync with the backend.

## Milestone 6: Production provisioning
QR provisioning, release signing, physical-device and OEM testing.
