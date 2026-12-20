# Threat model (Milestone 2)

What the parent controls protect against, how, and what they do **not** protect against yet.
"Verified" means tested on the API 36 emulator and, from Milestone 3 stage 5, also on Android 10–15
emulators (API 29–35); "unit-tested" means JVM/Robolectric tests only.

## What is being protected

1. **Restrictions** stay as the parent set them: nobody changes them without the parent PIN.
2. **The parent can always get out**: with the PIN or the recovery code, LifeLens lifts every
   restriction and gives up Device Owner, even if the PIN is locked out or its key is lost.
3. **The secrets themselves**: the PIN and recovery code cannot be read back or cheaply guessed.

Goal 2 deliberately wins over goal 1 when they conflict: a stuck, unremovable Device Owner is
worse for a family than a weaker lock.

## Who we defend against

| Actor | Assumed abilities |
|---|---|
| **Child** (main adversary) | Holds the unlocked phone for hours; can tap anything, reboot, change the clock, read the Settings app; patient; may watch the parent type |
| **Curious adult / sibling** | Same, briefly |
| **Parent who forgot the PIN** | Has the recovery code (or not) |

Out of scope in M2: rooted phones, malware with Accessibility or overlay access, an attacker with
ADB on a **release** build, forensic extraction, and the OEM or Google.

## Controls

| Threat | Control | Status |
|---|---|---|
| Changing a restriction without the parent | Every `setRestricted` checks the parent session **inside `PolicyRepository`**, under the same lock as the OS call; screens only get a read-only `DeviceOwnerStatus`. An architecture test fails the build if other code touches the write interface, `setSuspended` or `clearDeviceOwner` | Unit-tested; verified on emulator (switch refused with "enter the parent PIN first", audit `AUTH_REQUIRED`) |
| Guessing the PIN | 6–12 digits, no repeated digit or run; 5 free wrong tries, then a wait after each further wrong try: 30 s, 1 min, 5 min, 15 min, then 1 h | Unit-tested |
| Beating the lockout by rebooting or changing the clock | Lockouts run on `elapsedRealtime` plus the boot count; after a reboot the lockout starts again at full length; wall-clock time is never used | Unit-tested |
| Beating the lockout by killing the app mid-check | The failure is written to disk (fsync, atomic rename) **before** the PIN is checked; success resets it | Unit-tested |
| Beating the lockout by corrupting the counter file | Unreadable or corrupt counter → treated as 10 failures with a 1-hour lockout | Unit-tested |
| Reading the PIN off the phone | Only a salted PBKDF2-HMAC-SHA256 hash (≥ 210,000 iterations, calibrated to ~350 ms), encrypted with an AES-256-GCM Android Keystore key (StrongBox when available). Stored in `noBackupFilesDir`; `allowBackup=false` | Unit- and device-tested. Note: the emulator's key is software-backed, not hardware |
| Unlocked phone left on the table | Session is memory-only, 5 minutes, ends when LifeLens leaves the screen (home, app switch, screen off) or on **Lock now** | Verified on emulator (home and back → Locked) |
| Watching or recording the screen | Masked fields; `FLAG_SECURE` on Parent and Recovery screens | Verified on emulator (captures are black) |
| Clearing LifeLens's data to drop the PIN | Android disables **Clear storage** for the Device Owner; `adb shell pm clear` is refused | Verified on emulator (not tested on a non-admin app as a control) |
| Lifting a suspension from the shell | Device Owner suspensions can't be lifted by `pm unsuspend` | Verified in M1 |
| Recovery leaving an app stuck | Device Owner is removed only after every app ever suspended (ledger + stored policy + audit log) reads back as not suspended; otherwise it is kept and recovery can be retried | Unit-tested; verified on emulator (real run 2026-12-18) |
| Crash between "suspend" and "record it" | The package is written to the ledger **before** the OS call | Unit-tested |
| Crash or reboot mid-recovery | Recovery marker `IN_PROGRESS` blocks all new suspensions and startup reconcile; on next start LifeLens keeps lifting restrictions, but never removes Device Owner without a fresh secret | Unit-tested |
| Keystore key lost | PIN reports "can't be checked"; the recovery code is not Keystore-encrypted and still works, for removal or to set a new PIN | Unit-tested |
| PIN locked out | The recovery code has its own counter, so it still works | Unit-tested |
| Reusing a successful check later | Recovery and PIN change need a check from the last 2 minutes, usable once | Unit-tested |

### How hard is guessing?

A 6-digit PIN has under 10⁶ allowed values. After the first 5 tries the limiter allows about one
try per hour, about 24 a day. Finding a random PIN takes on average about 500,000 tries: decades.
The real risk is a **guessable or observed** PIN (birthday, watched over a shoulder), which no
counter fixes.

The recovery code is 20 random symbols (Crockford base32, about 100 bits), also behind its own
counter: not guessable.

## Known gaps (not mitigated in M2)

| Gap | Why it matters | Plan |
|---|---|---|
| **Factory reset** is allowed | Removes LifeLens completely (and all data on the phone) | **Accepted, by decision (2026-12-19):** it is the only way back if the PIN and the recovery code are both lost, so LifeLens never blocks it. An architecture test fails the build if `DISALLOW_FACTORY_RESET` appears in any main source |
| **Safe mode, adding users, USB debugging, other keyboards and accessibility apps** | Unrestricted unless the parent turns on "Protect this phone" (release builds only, M3 stage 4). Each item is recorded before it is applied, and removal turns every item off and checks it with Android before giving up Device Owner | Verified on the emulator (release build): Android reported each item blocked, adb was cut off, and removal lifted all of them. Not tried on a device: actually booting to safe mode, adding a user or installing another keyboard while blocked. A keyboard or accessibility app already in use can make Android refuse that item; LifeLens shows which and retries in the background |
| **Debug builds are `testOnly`** | Anyone with ADB can run `dpm remove-active-admin` | Use release builds on real phones: verified that a release build refuses it ("non-test admin") |
| **Uninstall** of the active Device Owner | Closed: adb refuses (`DELETE_FAILED_DEVICE_POLICY_MANAGER`; `DELETE_FAILED_INTERNAL_ERROR` on API 32–34, app still installed) and Settings' Uninstall shows "Blocked by work policy" (release build). **Archive** (Android 15+) not tested | Archive: test with a store-installed app |
| **Uninstall and reinstall** a restricted app | Closed on the emulator: restricted apps are uninstall-blocked (adb `DELETE_FAILED_OWNER_BLOCKED`, Settings "Blocked by work policy"). Archive not tested (adb-installed apps have no installer to archive with) | Archive: as above |
| **Late re-checks** | Android defers install broadcasts to LifeLens while it is in the background, so in the background a lost restriction is re-applied by the 15-minute job, which Android may delay when idle | Accepted: the uninstall block prevents the main cause |
| **Release-build recovery** | Verified 2026-12-18 with a signed release build (`testOnlyAdmin=false`), PIN and recovery code, on one API 36 emulator; then on API 29–35 emulators (stage 5, 2026-12-19), including removal with the PIN while all phone protections were on | — |
| Physical phones and OEM builds | Everything above ran on Google emulator images (API 29–36). OEM changes to device policy or Settings are untested | Milestone 7 |
| Uninstall straight after removal | Android finishes removing the admin a few seconds after LifeLens reports "Done" (about 22 s on the API 33 emulator); an uninstall in that window is refused | Accepted: harmless, try again a moment later. The runbook says so |
| Recovery code in a Compose `String` while typing | Can't be wiped from memory | Accepted; cleared from the field after submit. PINs are now held in a wipeable `CharArray` on the in-app pad |
| Recovery code lost if Android kills LifeLens while it is on screen | Closed: a new code is active only once confirmed, so the previous code (or, on first setup, nothing) stays in force; verified on the emulator by crashing LifeLens mid-display | — |
| A keyboard app records the PIN | Closed for the PIN: it is typed on LifeLens's own pad (architecture test: no number keyboard anywhere). The recovery code still uses the keyboard, as a password field | With "Protect this phone" on, only the phone's own keyboards are allowed (stage 4; Android reported it applied on the emulator, not tried with a third-party keyboard) |
| Tampering with `lifelens.db` | Setting the marker to `IN_PROGRESS` makes startup lift restrictions | Needs root or app-sandbox access (out of scope); `allowBackup=false` |
| Audit log is not tamper-evident | Same | Out of scope |
| Flooding the audit log to hide something | Closed (M3 stage 6, schema v4): security and recovery entries are never deleted; only routine entries are trimmed (newest 1000, by write order, not the phone's clock). Identical refused attempts in a row (wrong PIN or code, during a lockout too, or a locked switch) are counted on one entry, so tapping for hours adds a handful of rows, not thousands. Recovery is not affected: trimming never drops an app recovery must lift | Residual: the security group has no cap. It grows with real recovery and protection events, which need the parent's secret, and by one row per distinct refusal after each; storage is a few short strings per row. Not tamper-evident (row above) |
| Trust on first use | Until a PIN is set, LifeLens shows only PIN setup, and whoever opens it first sets the PIN. The provisioning script opens LifeLens right away | QR provisioning: Milestone 7 |
| One unexplained UI glitch (M2) | Once, ticking the recovery checkbox with the keyboard open cleared the PIN field | Gone with the PIN field: PINs now use the pad |
| **Force-stop** of LifeLens | Refused by Android for the Device Owner ("Ignoring request to force stop protected package", release build, M3 stage 3) | — |
