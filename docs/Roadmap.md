# Roadmap

Each milestone lists what is **verified** (with how) and what is **not**. Nothing is called done
without evidence.

## Milestone 1: Device Owner foundation (done, merged to `main` 2026-12-17)

| Item | Status | Evidence |
|---|---|---|
| Gradle project, version catalog, JBR 21 | Built | `gradlew` builds on Gradle 9.1.0 / AGP 9.0.1 |
| Device admin receiver, Android 12+ provisioning activities | Compiled | QR flow not exercised (M7) |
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
| CI (GitHub Actions) | **Runs** on every push and PR (passed for PR #1 and PR #2) | `android.yml`: unit tests, lint, debug build; `backend.yml`: ruff, pytest |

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

## Milestone 2: Secure controls and safe recovery (done, merged to `main` 2026-12-18)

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
  get in the way of recovery while it is new. Moved to Milestone 3.
* Recovery with a **release** build (only a `testOnly` debug build was tested), uninstall after
  recovery, uninstall of the active Device Owner, physical phones.
* "Issue a new recovery code" with the PIN (done in M3 stage 3); `setShortSupportMessage` for the block dialog.
* CI runs unit tests, lint and the debug build on every PR (passed for PR #2), but no device tests.

## Milestone 3: Enforcement integrity and release readiness (in progress, `feature/m3-enforcement-integrity`)

Approved 2026-12-18. Replaces the earlier "Milestone 2.1" and moves camera work to Milestone 4.
Order matters: release-build recovery is proven **before** any hardening, because every
hardening step makes a failed recovery more costly.

| Stage | Goal | Acceptance | Status |
|---|---|---|---|
| 0 | Docs match the code; CI builds the release variant | Every doc claim backed by code or evidence; `assembleRelease lintRelease` in CI | **Done**: release build and release lint pass locally and in CI (run for `ba49785`); R8 keeps the admin receiver and provisioning activities |
| 1 | Prove recovery on a signed, non-`testOnly` release build | Device Owner set, uninstall refused, suspend works, PIN and recovery code each remove Device Owner, app then uninstalls, same-key update keeps Device Owner | **Done** on one API 36 emulator, two wipes (2026-12-18): all met; other-key update refused. Found and fixed an R8-only audit bug. Evidence: [Recovery runbook](RecoveryRunbook.md#release-build-milestone-3-stage-1-2026-12-18). Instrumented tests still run on the debug build only |
| 2 | Close the uninstall-and-reinstall bypass | Restricted apps can't be uninstalled; reinstalled apps are restricted again; re-check on boot, package changes and periodically; recovery lifts uninstall blocks | **Done** (2026-12-18, release build, one wipe): uninstall refused by adb and Settings; re-check verified on boot, LifeLens update, forced periodic run and app updates (install broadcasts are held back while LifeLens is in the background); removal lifted the block and both apps then uninstalled. Reinstall re-restriction is unit-tested only (can't happen while the block works). 148/148 unit tests; mutation check passed |
| 3 | First use and PIN entry | No path with Device Owner active and no PIN; in-app PIN pad (no system keyboard); new recovery code with the PIN; a code is active only once acknowledged | **Done** (2026-12-19, release build): first-run gate, pad, new code and confirmation verified on the emulator, including crashes before confirming; removal with the PIN on the pad. 159/159 unit tests; 3 mutants caught |
| 4 | Hardening restrictions, release builds only | Extra users, safe boot, debugging, permitted keyboards and accessibility services; recorded before applying; recovery clears and verifies each. Factory reset stays allowed (decided 2026-12-19: it is the last-resort recovery). Blocking new apps by default is not part of this stage | **Done** (2026-12-19, release build, no wipe): all five items blocked as read from Android; adb cut off; removal with the PIN lifted them and the app restriction, then removed Device Owner; after a cold restart no restriction remained and USB debugging had to be re-enabled by hand. 181/181 unit tests; 7 mutants caught. Evidence: [Recovery runbook](RecoveryRunbook.md#phone-protections-milestone-3-stage-4-2026-12-19). Not exercised on a device: safe mode, adding users and third-party keyboards while blocked |
| 5 | Compatibility | Device tests and release recovery pass on Android 10–15 emulators (API 29–35) and API 36 | **Done** (2026-12-19, one fresh emulator per API level 29–35; API 36 is covered by stages 1–4): no failures. On each level the debug instrumented tests (3 Device Owner, 11 security) passed, and the signed release build passed provisioning, adb removal refused, uninstall refused, first-run PIN setup, PIN unlock, restriction and uninstall block, survival of a LifeLens crash, removal with the recovery code, all five phone protections blocked with adb cut off, removal with the PIN while protected, and a clean end state. Survival of a cold reboot with protections on was checked on API 34 only. Platform limits found: API 29 has no `dpm list-owners` (tooling now falls back to `dumpsys`); Android finishes removing the admin a few seconds after "Done" (about 22 s on API 33), so an immediate uninstall can be refused. Evidence: [Recovery runbook](RecoveryRunbook.md#android-1015-milestone-3-stage-5-2026-12-19). Not covered: physical phones and OEM builds (Milestone 7) |
| 6 | Audit retention | Bounded audit log that keeps security and recovery entries; non-destructive Room v3 → v4 migration (v3 is taken by stage 4) | **Done** (2026-12-19, schema v4). Security and recovery entries are never deleted; only routine entries are trimmed (newest 1000, by write order, not the clock), and before an entry recovery reads is trimmed its app goes into the suspension ledger. Identical refused attempts in a row are counted on one entry (`repeatCount`, `lastTimestampMillis`, shown on the audit screen), which closes the lockout-flooding gap of the first version (that version capped security entries at 5000 and stayed on v3). Migration 3 → 4 adds the two columns and changes no row. Verified: JVM migration tests from real v3 files (every row and id kept, integrity check, Room validation, nothing trimmed on open, refused without the migration, SQL matches `4.json`); retention and migration SQL on the phone's own SQLite (API 29: 3.22.0, API 35: 3.44.3); in-place update of the signed release from `b81dece` (v3) on API 29 and API 35 kept Device Owner, the restriction, the PIN and the audit history, and removal worked after it; a seeded v3 install with 1523 entries migrated to v4, trimmed to 1000 routine + all 20 security entries, moved an app only the old log knew about into the ledger, counted repeated wrong codes on one entry, and recovery completed. 201/201 unit tests; 7 mutants caught. Residual: the security group has no cap; it grows with real recovery and protection events ([Threat model](ThreatModel.md)). Evidence: [Recovery runbook](RecoveryRunbook.md#audit-retention-milestone-3-stage-6-2026-12-19) |

## Milestone 4: Camera, face detection, liveness (on-device)
CameraX, ML Kit face detection, active liveness challenge. Frames never persisted. Needs a legal and
privacy review first (children's biometric data) and 16 KB page-size-compatible native libraries.

## Milestone 5: Age-group model and evaluation
LiteRT age-group classifier with a confidence threshold. Backend OpenCV evaluation pipeline
measuring per-group accuracy and bias on consented local datasets.

## Milestone 6: Time-windowed unlock
Verify → unsuspend for N minutes → re-suspend (WorkManager / AlarmManager with `elapsedRealtime`).
Policy sync with the backend.

## Milestone 7: Production provisioning
QR provisioning, signing-key custody and distribution, physical-device and OEM testing.
