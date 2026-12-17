# Roadmap

Each milestone lists what is **verified** (with how) and what is **not**. Nothing is called done
without evidence.

## Milestone 1: Device Owner foundation (in progress, branch `feature/native-android-foundation`)

| Item | Status | Evidence |
|---|---|---|
| Gradle project, version catalog, JBR 21 | Built | `gradlew` builds on Gradle 9.1.0 / AGP 9.0.1 |
| Device admin receiver, Android 12+ provisioning activities | Compiled | QR flow not exercised (M6) |
| `DpmDeviceOwnerController` (suspend / unsuspend / protected list) | Unit-tested (Robolectric) | Real-OS test pending emulator run |
| App inventory, Usage access check | Unit-tested (Robolectric) | |
| Room `app_policy`, `audit_log` | Unit-tested (Robolectric) | |
| `PolicyRepository` (store only after OS confirms; audit; reconcile) | Unit-tested | |
| Compose UI: Status / Apps / Audit | Builds, Android Lint clean | Not yet run on a device |
| Unit tests (all modules) | 20 / 20 passing | `gradlew testDebugUnitTest` (JUnit XML) |
| Real suspension on emulator as Device Owner | **Pending** | `tools/run-device-owner-tests.ps1` |
| Backend `/health` | Tested (pytest, ruff) | |
| CI (GitHub Actions) | Not started | |

Known gaps, by design in M1: no parent PIN (anyone holding the device can toggle restrictions),
no hardening user restrictions, no camera/AI, emulator only.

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
