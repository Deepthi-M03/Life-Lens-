# Roadmap

Each milestone lists what is **verified** (with how) and what is **not**. Nothing is called done
without evidence.

## Milestone 1: Device Owner foundation (done, merged to `main` 2026-12-17)

| Item | Status | Evidence |
|---|---|---|
| Gradle project, version catalog, JBR 21 | Built | `gradlew` builds on Gradle 9.1.0 / AGP 9.0.1 |
| Device admin receiver, Android 12+ provisioning activities | Compiled | QR flow not exercised (M6) |
| `DpmDeviceOwnerController` (suspend / unsuspend / protected list) | **Verified on emulator** | `DeviceOwnerSuspensionTest` 3/3 on API 36 as Device Owner (2026-12-17) |
| App inventory, Usage access check | Unit-tested (Robolectric) | |
| Room `app_policy`, `audit_log` | Unit-tested (Robolectric) | |
| `PolicyRepository` (store only after OS confirms; audit; reconcile) | Unit-tested | |
| Reconcile on the real OS | **Verified on emulator** | Suspension lifted → LifeLens cold start → `suspended=true`, log `checked=1 reapplied=1 failed=0` |
| Shell cannot lift a Device Owner suspension | **Verified on emulator** | `adb shell pm unsuspend` left `suspended=true` (suspending package `android`) |
| Release build with R8 | Builds | `assembleRelease` succeeds (unsigned); never installed or run |
| Compose UI: Status / Apps / Audit | **Verified on emulator** | Screenshots in `docs/evidence/milestone-1/` |
| Unit tests (all modules) | 20 / 20 passing | `gradlew testDebugUnitTest` (JUnit XML) |
| Device Owner via adb on a wiped emulator | **Verified** | `dpm list-owners`: `...LifeLensDeviceAdminReceiver,DeviceOwner` |
| Real suspension, end to end through the UI | **Verified** | `dumpsys package` → `suspended=true`; launching the app opens `ActionDisabledByAdminDialog`, app process not started |
| Survives reboot (Device Owner, suspension, policy, audit log) | **Verified** | Rebooted emulator; all four still present |
| Backend `/health` | Tested (pytest, ruff) | |
| CI (GitHub Actions) | Workflows written, not yet run | `.github/workflows/android.yml`, `backend.yml` |

Known gaps, by design in M1: no parent PIN (anyone holding the device can toggle restrictions),
no hardening user restrictions, no camera/AI, emulator only (API 36 `google_apis` x86_64 image).

Findings from the emulator run:
* The system block dialog says "Blocked by work policy … contact your IT admin" (enterprise
  wording). Try `setShortSupportMessage` in M2 to make it parent-friendly (untested).
* Right after a cold boot, `dpm set-device-owner` can be refused with "already some accounts"
  even though the device has 0 accounts; a retry ~1 minute later succeeded.
  `provision-emulator.ps1` now retries, but that retry loop itself has not yet run end to end.
* Not tested: physical devices, OEM builds, minSdk 29–35 devices, QR provisioning, whether
  Android blocks uninstalling or clearing data of the active Device Owner.

Hardening after the M1 audit: startup reconcile can no longer crash the app (scope exception
handler; controller reports any `RuntimeException` as `Failed`); uninstalled restricted apps are
skipped by reconcile instead of being audited as failures; an already-suspended protected app can
be unsuspended from the UI; the instrumented test restores the target's previous state; the
provisioning script refuses non-emulator devices unless `-AllowPhysicalDevice` is passed.

## Milestone 2: Secure controls and safe recovery (on `feature/m2-parent-security`, not merged)

Design: parent PIN at the policy boundary, recovery that never depends on a session. Details:
[Threat model](ThreatModel.md), [Privacy](Privacy.md), [Recovery runbook](RecoveryRunbook.md).

| Item | Status | Evidence |
|---|---|---|
| PIN rules (6–12 digits, no repeats or runs) | Unit-tested | `PinPolicyTest` |
| PBKDF2-HMAC-SHA256 hashing, ≥ 210,000 iterations, calibrated ~350 ms | Unit-tested | `SecretHasherTest` incl. RFC 7914 test vector |
| Keystore AES-256-GCM sealing of the PIN verifier | **Verified on emulator** | `KeystoreSealerDeviceTest` 6/6 (key is software-backed on the emulator) |
| Recovery code (20 symbols, ~100 bits), separate counter | Unit- and device-tested | `ParentSecurityDeviceTest` 5/5 |
| Persistent lockout (`elapsedRealtime` + boot count, fail-before-check) | Unit-tested | `AttemptLimiterTest` 11 |
| In-memory parent session, 5 min, ends on leaving the app | **Verified on emulator** | Home and back → Locked |
| PIN required inside `PolicyRepository` | **Verified on emulator** | Locked switch refused, audit `AUTH_REQUIRED` |
| Architecture test: only the policy layer can change OS state | Unit-tested; shown to fail on a planted bypass | `ArchitectureTest` 7 |
| Room v1 → v2 migration (ledger, recovery marker), no destructive fallback | **Verified on emulator** | Real upgrade kept the restriction and audit rows; `integrity_check` ok |
| Suspension ledger written before the OS call | Unit-tested | `PolicyRepositoryTest` |
| `RecoveryCoordinator` (lift, verify, then remove Device Owner) | Unit-tested 12; **verified on emulator** | Real run 2026-12-18: `no owners`, test app `suspended=false`, see runbook |
| Restart during recovery keeps lifting, never removes Device Owner by itself | Unit-tested | |
| Parent and Recovery screens, `FLAG_SECURE` | **Verified on emulator** | Walkthrough; captures black |
| Clear storage blocked for the Device Owner | **Verified on emulator** | Button disabled; `pm clear` refused |
| Unit tests (all modules) | 135 / 135 passing; lint 0 issues | `gradlew testDebugUnitTest lintDebug` |
| Instrumented tests | 11 / 11 (`:core:security`), 3 / 3 (`:app`, M1) | `connectedDebugAndroidTest`, `am instrument` |

Not done or not verified in M2:
* **Hardening user restrictions** (`DISALLOW_FACTORY_RESET`, `DISALLOW_SAFE_BOOT`,
  `DISALLOW_DEBUGGING_FEATURES`, `DISALLOW_ADD_USER`) were deliberately left out so they can't
  get in the way of recovery while it is new. Moved to Milestone 2.1.
* Recovery with a **release** build (only a `testOnly` debug build was tested), uninstall after
  recovery, uninstall of the active Device Owner, physical phones.
* "Issue a new recovery code" with the PIN; `setShortSupportMessage` for the block dialog; CI run.

## Milestone 2.1: Hardening (release builds)
Hardening user restrictions behind a release-only switch, tested together with recovery on the
emulator (recovery must lift them before giving up Device Owner). Signed release build tested end
to end. CI workflows run.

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
