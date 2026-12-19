# Privacy

What LifeLens stores, where, for how long, and what it never stores. This describes the code as of
Milestone 2. Camera and AI features (Milestones 3–4) are not built yet; their rules are fixed in
[ADR-0004](adr/0004-privacy-and-on-device-inference.md).

## Nothing leaves the device

The Android app declares **no `INTERNET` permission** (checked in the merged manifest; the release
APK's permissions are `PACKAGE_USAGE_STATS`, `RECEIVE_BOOT_COMPLETED` for the after-reboot
restriction check, and Android's own permission for not-exported receivers), so it cannot send
anything anywhere. There is no analytics, crash reporting or advertising SDK.
`android:allowBackup="false"`: Android's cloud and device-to-device backup skip the app's data.

## What is stored on the device

| Data | Where | Contents | Kept until |
|---|---|---|---|
| App policy | Room `lifelens.db`, table `app_policy` | Package name, restricted yes/no, time of change | Uninstall |
| Audit log | `lifelens.db`, `audit_log` | Time, action (`SUSPEND`, `UNSUSPEND`, `BLOCK_UNINSTALL`, `UNBLOCK_UNINSTALL`, `HARDEN`, `UNHARDEN`, `RECONCILE`, `RECOVERY`), package name, outcome, short detail; for a refused attempt repeated in a row, a count and the latest time | Uninstall. Only the newest 1000 routine entries are kept; security and recovery entries are never deleted, and identical refused attempts in a row are counted on one entry ([Database](Database.md#audit_log)) |
| Suspension ledger | `lifelens.db`, `suspension_ledger` | Every package LifeLens ever tried to suspend, first and last attempt time | Cleared when recovery completes |
| Hardening ledger | `lifelens.db`, `hardening_ledger` | Which phone protections the parent wants on, first attempt and last change time. No personal data | Uninstall (recovery marks every row not wanted) |
| Recovery marker | `lifelens.db`, `recovery_state` | One row: phase, start and update time, short detail | Uninstall |
| PIN verifier | `noBackupFilesDir/parent_auth/pin.sealed` | Salt, iteration count and PBKDF2 hash of the PIN, encrypted with an Android Keystore key | Uninstall |
| Recovery-code verifier | `parent_auth/recovery.verifier` | Salt, iteration count and PBKDF2 hash of the code (not encrypted: see below) | Uninstall |
| Attempt counters | `parent_auth/pin.attempts`, `recovery.attempts` | Failure count, lockout length, a monotonic-clock anchor, boot count | Uninstall |
| Keystore key | Android Keystore, alias `lifelens_parent_pin_v1` | AES-256 key that never leaves the Keystore | Uninstall |
| Parent session | Memory only | Start time on the monotonic clock | 5 minutes, leaving the app, or Lock |

All of it lives in the app's private storage, which other apps cannot read. The database is not
encrypted by LifeLens; it relies on Android's file-based encryption.

### Never stored

* **The PIN or the recovery code.** Only salted PBKDF2-HMAC-SHA256 hashes (16-byte salt, at least
  210,000 iterations) are kept. The recovery code is shown once and not kept in readable form;
  until the parent confirms it, its hash (and on first setup the PIN's) is held only in memory.
  PINs are typed on LifeLens's own pad, so no keyboard app sees them.
* Images, face crops, face embeddings or age estimates (no camera code exists yet; ADR-0004 applies
  when it does).
* App usage time. The Apps tab reads the last 24 hours from Android's Usage access, if the user
  granted it, and only displays it.
* Who used the phone. The audit log records what LifeLens did, not who was holding the phone.

## Secrets in memory and on screen

* PINs and codes are passed around as `CharArray` and overwritten with zeros after each check.
  Unit tests check that log output never contains the PIN, a wrong guess or the recovery code, and
  that the stored files never contain the PIN or code in plain text.
* Limit: while being typed, the PIN sits in a Compose text field as an ordinary `String`, which
  cannot be wiped. It is cleared from the field right after submitting.
* Typed secrets are never put into Android's saved-instance state (plain `remember`, not
  `rememberSaveable`), so they are not written to disk if Android saves the screen.
* The Parent and Recovery screens set `FLAG_SECURE`: no screenshots, screen recording or
  recent-apps thumbnail. Verified on the emulator (screen captures come out black).

## Logs (logcat)

LifeLens logs actions, package names, counts and outcomes, never secrets. Release builds log at
INFO and above; debug builds also log DEBUG. Logcat is readable by the user over adb, not by other
apps.

## Removing LifeLens and its data

1. **Remove LifeLens** (Parent tab), with the PIN or the recovery code: every restriction is lifted
   and LifeLens stops being Device Owner. See the [recovery runbook](RecoveryRunbook.md).
2. Uninstall it from Settings → Apps. Android deletes the database, the `parent_auth` files and
   the Keystore key with the app.

Step 1 keeps the database (including the audit log) and the PIN files until step 2. Uninstalling
after recovery has not yet been tested.

## Why the recovery-code verifier is not encrypted

If the Keystore key is lost (for example if the device's Keystore is reset or damaged), an
encrypted verifier could never be checked again, and the parent would be locked out of both the
PIN and recovery. The code has about 100 bits of randomness, so its hash cannot be brute-forced
even by someone who copies the file off a rooted phone. The PIN verifier, which comes from only 6–12
digits, is the one that needs the Keystore's protection.
