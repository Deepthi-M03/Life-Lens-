# Features

Status words: **Verified** = tested on the API 36 emulator with a debug build (see the
[Roadmap](Roadmap.md) for evidence); **Unit-tested** = covered by JVM tests only; **Built** =
compiled but not exercised; **Planned** = not built.

## Enforcement

| Feature | Status | Notes |
|---|---|---|
| Device Owner via `adb shell dpm set-device-owner` | Verified | See [Provisioning](Provisioning.md) |
| Restrict (suspend) and unrestrict any launchable app | Verified | Launching it opens Android's own "blocked" dialog (enterprise wording; a parent-friendly message is not added yet) |
| Never-suspend list (launcher, Settings, dialer, LifeLens, core system packages) | Verified | Resolved on the device at call time |
| Re-check stored restrictions (suspension and uninstall block) | Verified (release build) | At app start, on boot, after LifeLens updates, every 15 minutes (Android may delay this when idle), and on app installs/updates while LifeLens is open |
| `adb shell pm unsuspend` can't lift a LifeLens suspension | Verified | Only the Device Owner can |
| On-device audit log of every attempt and its real outcome | Verified | Audit log tab |
| Usage time per app (last 24 h) | Unit-tested | Optional "Usage access"; display only, never used for enforcement |
| Clear storage blocked for LifeLens while Device Owner | Verified | Provided by Android |
| Block uninstalling LifeLens while Device Owner | Verified (release build) | adb and Settings refuse it ("Blocked by work policy") |
| Block uninstalling restricted apps | Verified (release build) | adb (`DELETE_FAILED_OWNER_BLOCKED`) and Settings refuse it; lifted when the restriction is lifted or LifeLens is removed |
| Re-restrict an app that comes back after being uninstalled | Unit-tested | Can't be reproduced on a device while the block works |
| "Protect this phone": no extra users, no safe mode, no USB debugging, system keyboards and accessibility services only | **Verified on emulator** (release build): applied, then lifted by removal | Milestone 3 stage 4; release builds only. Factory reset is never blocked |
| QR / setup-wizard provisioning | Built | Activities exist; flow never run (Milestone 7) |

## Parent controls

| Feature | Status | Notes |
|---|---|---|
| Parent PIN (6–12 digits, weak PINs refused), stored only as a hash | Verified | [Privacy](Privacy.md) |
| One-time recovery code (20 characters) | Verified | Shown once; becomes active only when the parent confirms it (release build) |
| 5-minute unlock session; locks on leaving the app or "Lock now" | Verified | |
| Growing wait after wrong guesses, kept across restarts | Unit-tested | 5 free tries, then 30 s up to 1 h |
| Change PIN, or reset it with the recovery code | Verified | |
| Screenshots blocked on secret screens | Verified | |
| LifeLens shows only PIN setup until a PIN exists (no tabs) | Verified (release build) | Device Owner can already be active; nothing can be restricted without a PIN |
| PIN typed on LifeLens's own number pad, never a keyboard app | Verified (release build) | The recovery code still uses the keyboard (it has letters) |
| Make a new recovery code with the PIN | Verified (release build) | The old code works until the new one is confirmed |
| Open LifeLens after setup-wizard (QR) provisioning | Declared, not tested | Needs QR provisioning, Milestone 7 |

## Removal and recovery

| Feature | Status | Notes |
|---|---|---|
| "Remove LifeLens": lift every restriction, verify, then give up Device Owner | Verified (debug and release builds) | [Recovery runbook](RecoveryRunbook.md) |
| Works with the PIN or recovery code, without an unlock session | Verified | |
| Interrupted removal keeps lifting restrictions after a restart | Unit-tested | Never removes Device Owner without a secret |
| Removal on a signed release build | Verified | PIN and recovery code, each after its own wipe (M3 stage 1) |

## Age-aware access

| Feature | Status | Notes |
|---|---|---|
| Camera, on-device face detection, liveness challenge | Planned | Milestone 4 |
| On-device age-group model with confidence threshold | Planned | Milestone 5 |
| Time-limited unlock after verification | Planned | Milestone 6 |
| Policy sync with the backend (no images, no biometrics) | Planned | Milestone 6 |
