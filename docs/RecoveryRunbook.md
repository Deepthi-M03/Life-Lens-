# Recovery runbook

How to lift every restriction and remove LifeLens from a phone, including when things go wrong.
Recovery never needs LifeLens to be unlocked first: it checks the PIN or recovery code itself.

> **Removing LifeLens is one-way.** Afterwards LifeLens can't restrict anything. Using it again
> needs a factory reset and new provisioning (see [Provisioning](Provisioning.md)).

## Normal removal

1. Open LifeLens → **Parent** tab → **Remove LifeLens…**
2. Choose **PIN** or **Recovery code**, tick "I understand…", then type the PIN on LifeLens's pad
   (or the code in the field) and press **Lift restrictions and remove LifeLens**.
3. Wait for the result (a few seconds while the secret is checked):
   * **"Done…"**: finished. Every app is usable again and LifeLens is an ordinary app.
     Uninstall it from Settings → Apps if you want its data gone (not yet tested).
     Android finishes releasing LifeLens a few seconds after "Done" (about 22 s on one emulator):
     if the uninstall is refused straight away, wait a moment and try again.
   * Anything else: see below.

What happens inside, in this order (the audit log shows `RECOVERY · STARTED`, then
`COMPLETED` or the reason it stopped):

1. A recovery marker is saved. From now on nothing can be restricted again, and the start-up
   "re-check restrictions" is paused.
2. Stored restrictions are cleared, then every app LifeLens ever suspended is unsuspended and
   allowed to be uninstalled again. Every "Protect this phone" item is turned off, whether or
   not LifeLens remembers turning it on.
3. Each of those apps, and each protection, is checked with Android.
4. Only if no app is still suspended or blocked from uninstalling, and no protection is still on:
   LifeLens gives up Device Owner, and Android confirms it. (Leftovers would outlive LifeLens and
   could no longer be lifted.)

After removal with "Protect this phone" on, **USB debugging stays off**: Android switches it off
when debugging is blocked and does not switch it back on. Turn it on again in Settings →
Developer options if you need it (seen on the emulator, see Evidence below; on a phone where
Developer options was never turned on, first tap Settings → About phone → Build number 7 times).

## When something goes wrong

| What you see | What it means | What to do |
|---|---|---|
| "Wrong PIN" / "Wrong recovery code" | Nothing changed | Try again. The first 5 wrong tries are free; from the 6th on, each wrong try is followed by a wait (30 s, growing to 1 h) |
| "Too many wrong attempts. Try again in …" | That secret is locked for now | Wait, or switch to the **other** method: the PIN and the recovery code have separate counters |
| "The PIN can't be checked: this phone's secure key for it was lost" | The Keystore key protecting the PIN is gone | Use the **recovery code**. It works for removal, or to set a new PIN (Parent tab → "Change PIN, or reset a forgotten PIN") |
| "The stored PIN is damaged" | The PIN file is corrupt | Use the recovery code |
| "That is not a recovery code" | Wrong length or characters (not counted as a try) | Codes look like `ABCDE-12345-FGHJK-67890`; dashes, spaces and case don't matter, and O/I/L are read as 0/1/1 |
| "No parent PIN has been set up yet" | No PIN exists, so there is nothing to check | LifeLens shows only PIN setup in this state: set a PIN, then remove |
| "Not finished: still restricted: …" | Android didn't lift these apps or protections (`protection: …`); LifeLens is **still Device Owner** on purpose, so it can keep trying | Press the button again. If the same item stays listed, note its name and see "Stuck" below |
| "Every restriction was lifted, but Android did not remove LifeLens as Device Owner" | Step 4 was refused | Press the button again. If it keeps failing, see "Stuck" below |
| Phone rebooted or LifeLens crashed during removal | The marker is still "in progress" | Open LifeLens: it lifts restrictions again on its own (it never removes Device Owner by itself). Then run removal again |
| PIN **and** recovery code both lost | No secret can be checked | Only a factory reset removes LifeLens. **It erases everything on the phone.** |

### Stuck

If removal keeps stopping at the same step:

1. Read the Audit log tab: the latest `RECOVERY` entry says what failed.
2. Retrying is always safe: each step can run again.
3. Last resort: **factory reset** (Settings → System → Reset options → Erase all data). This
   removes LifeLens and all data on the phone. LifeLens never blocks factory reset, by design,
   so this always remains possible.

## Developer checks (ADB)

```powershell
adb shell dpm list-owners                                         # "no owners" after removal (API 30+)
adb shell dumpsys device_policy | Select-String '^\s*Device Owner:\s*$' -Context 0,1   # API 29: no match after removal
adb shell dumpsys package <package> | Select-String suspended=    # suspended=false
adb shell dumpsys device_policy | Select-String "Enabled Device Admins" -Context 0,3   # empty list
adb logcat -d | Select-String LifeLens/Recovery
```

Debug builds only (`testOnly`): `adb shell dpm remove-active-admin
com.lifelens.app/com.lifelens.device.policy.LifeLensDeviceAdminReceiver` removes Device Owner
without the app. It skips step 1–3, so apps can stay suspended: unsuspend them first, or prefer
the in-app removal.

## Evidence

### Debug build, 2026-12-18

Real run on the Pixel_6 emulator (API 36, debug build), using the recovery code with the parent
session locked:

| | Before | After |
|---|---|---|
| `dpm list-owners` | LifeLens | `no owners` |
| Enabled device admins | LifeLens | none |
| `com.lifelens.testtarget` | `suspended=true` | `suspended=false`, launches normally |
| `recovery_state` | none | `COMPLETED`, "Device Owner removed" |
| Ledger rows / restricted policies | – / 1 | 0 / 0 |

Log order: `Recovery started with RECOVERY_CODE` → `setSuspended(false): applied=[…]` →
`Device Owner cleared` → `Device admin disabled` → `Recovery complete`. After restarting
LifeLens: `Reconcile skipped: not Device Owner`.

### Release build (Milestone 3, stage 1), 2026-12-18

Signed **release** build (R8, test signing key, not `testOnly`; Android reports
`testOnlyAdmin=false`), Pixel_6 emulator API 36, two separate wipes.

| Check | Result |
|---|---|
| Outside removal while Device Owner | Refused: `adb uninstall` and `pm uninstall --user 0` → `DELETE_FAILED_DEVICE_POLICY_MANAGER`; `dpm remove-active-admin` → "Attempt to remove non-test admin"; `pm disable-user` → "Cannot disable a protected package"; `pm clear` refused (control: `pm clear` on the test app succeeds) |
| Update signed with the same key | Installs; Device Owner, PIN, restriction kept; reconcile `checked=1 reapplied=0` |
| Update signed with another key (debug build) | Refused: `INSTALL_FAILED_UPDATE_INCOMPATIBLE` |
| Wipe 1: removal with the **PIN** | "Done"; `no owners`; no active admins; test app `suspended=false` and launches; `adb uninstall` then **succeeds** |
| Wipe 2: wrong recovery code, session locked | "Wrong recovery code."; Device Owner and restriction kept; audit `NOT_AUTHORIZED` |
| Wipe 2: removal with the **recovery code**, session locked | "Done"; `no owners`; test app `suspended=false` and launches; audit `STARTED` → `COMPLETED`; Status "Not active"; `adb uninstall` succeeds |

Found and fixed during this run: the audit detail for a refused secret used a class name, which
R8 renames in release builds ("RECOVERY_CODE: g"; now "RECOVERY_CODE: WRONG"), and the message
read "Wrong Recovery code." Both re-checked on a release build.

Seen once (wipe 2): `removeActiveAdmin after clearing Device Owner threw: Admin … does not exist`.
Android had already removed the admin itself after `clearDeviceOwnerApp`; LifeLens logs it and
continues, and the removal completed.

Not yet tested: a physical phone, Android 10–15, and the "still suspended" and "Device Owner not
removed" paths on a real OS (both are unit-tested).

### Uninstall blocks (Milestone 3, stage 2), 2026-12-18

Signed release build, one more wipe, recovery code with the session locked: the log shows
`setSuspended(false)` → `setUninstallBlocked(false) … Applied` → `Device Owner cleared`; afterwards
`no owners`, and **both** the test app and LifeLens uninstall with `adb uninstall` (no block left).

### PIN pad and recovery-code confirmation (Milestone 3, stage 3), 2026-12-19

Signed release build, no wipe (the emulator was clean after stage 2), Pixel_6 API 36:

| Check | Result |
|---|---|
| First start as Device Owner, no PIN | Only "Welcome to LifeLens" and PIN setup; no tabs, no Remove, no text field, keyboard never shown |
| Crash before confirming the first code | Back on PIN setup: nothing was saved |
| Setup confirmed, then crash | Still set up; log `Parent PIN set up` only after the confirmation |
| New code made with the PIN, crash before confirming | The previous code still worked (PIN changed with it) |
| New code confirmed | "New recovery code saved"; the replaced code and the never-confirmed one are both refused ("Wrong recovery code.") |
| Removal with the **PIN on the pad**, session locked | "Done"; restricted app unsuspended and unblocked first; `no owners`; LifeLens then uninstalls |
| Emulator itself crashed mid-test | After restart: Device Owner and the restriction still in place |

LifeLens could not be force-stopped while Device Owner, so a crash was simulated with
`am crash` + `am kill`.

### Phone protections (Milestone 3, stage 4), 2026-12-19

Signed release build, no wipe (clean emulator after stage 3), Pixel_6 API 36. A test app was
restricted first, so removal had to lift an app restriction and the protections together.

| Check | Result |
|---|---|
| Before turning on | All five items "allowed" as read from Android; `dumpsys user` showed none of the restrictions |
| "Phone protections" on | "Phone protections are on."; all five items "blocked" as read back from Android; five `HARDEN · APPLIED` audit entries |
| USB debugging blocked | adb went `offline` at once; the rest of the test was done through the emulator window |
| Removal with the **PIN on the pad** | "Done. Every restriction was lifted…"; audit `RECOVERY · STARTED` (PIN) → `COMPLETED` ("Device Owner removed") |
| After a cold restart of the emulator (`-no-snapshot-load`) | LifeLens shows Device Owner "Not active"; the test app's icon is no longer greyed |
| Developer options | Opened normally (Android refuses it while debugging is blocked). USB debugging was **off** and had to be switched on by hand; adb then reconnected without a new authorization prompt |
| Over adb afterwards | `no owners`; test app `suspended=false`; `dumpsys user` lists none of `no_add_user`, `no_safe_boot`, `no_debugging_features`; `dumpsys device_policy` keeps empty entries for these three keys with per-admin and resolved policy `null` |
| Uninstall | LifeLens and the test app both uninstalled with `adb uninstall` |

Not tested on a device: actually trying safe mode, adding a user or installing a third-party
keyboard or accessibility app while protections are on; an item Android refuses; the background
re-check re-applying a lost item; the disabled switch in a debug build; the Room v2 → v3 upgrade
of an existing install (all unit-tested). Factory reset was not tried (it is never blocked).

### Android 10–15 (Milestone 3, stage 5), 2026-12-19

One new emulator per API level (Google APIs x86_64 images, created for this test and separate
from the development emulator), the same signed release build as stage 4. Each level had two
release runs on a fresh install: run 1 ending in removal with the **recovery code**, run 2 ending
in removal with the **PIN while all phone protections were on**. API 36 is covered by stages 1–4.

| Check | 29 | 30 | 31 | 32 | 33 | 34 | 35 |
|---|---|---|---|---|---|---|---|
| Instrumented tests, debug build (3 Device Owner, 11 security) | Pass | Pass | Pass | Pass | Pass | Pass¹ | Pass¹ |
| Release build set as Device Owner; not `testOnly` | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| adb `remove-active-admin` refused ("non-test admin") | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| adb uninstall of LifeLens refused, app still installed² | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| First run: PIN setup on the pad, recovery code shown and confirmed | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| PIN unlock | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| Restricted app suspended; its uninstall refused (`DELETE_FAILED_OWNER_BLOCKED`) | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| Restriction and Device Owner survive `am crash` + `am kill` of LifeLens | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| Removal with the recovery code: no owner, app unsuspended, both apps uninstall | Pass | Pass | Pass | Pass | Pass³ | Pass | Pass |
| Phone protections on: all five items "blocked", adb went `offline` at once | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| Cold reboot with protections on: adb still blocked, five items blocked, app still restricted, parent session locked | — | — | — | — | — | Pass | — |
| Removal with the PIN while protected: "Done…" | Pass | Pass | Pass | Pass | Pass | Pass⁴ | Pass |
| Afterwards over adb: no owner, test app `suspended=false`, `dumpsys user` effective restrictions none; both apps uninstall | Pass | Pass | Pass | Pass | Pass | Pass | Pass |
| USB debugging off after removal, switched back on by hand (Build number ×7, Developer options) | Limit | Limit | Limit | Limit | Limit | Limit | Limit |

1. The first run failed because `set-device-owner` was refused right after boot ("already some
   accounts"); a minute later there were 0 accounts and the rerun passed. The scripts now retry.
2. `DELETE_FAILED_DEVICE_POLICY_MANAGER` on API 29–31 and 35, `DELETE_FAILED_INTERNAL_ERROR` on
   API 32–34.
3. An uninstall straight after "Done" was refused (`DELETE_FAILED_DEVICE_POLICY_MANAGER`) while
   `dumpsys device_policy` still showed "Removing Device Admins"; Android finished about 22 s
   later and the uninstall then worked. Other levels finished before the uninstall was tried.
4. Done after the cold reboot above.

Platform differences: API 29 has no `dpm list-owners` ("unknown command"), so
`tools/LifeLensTools.psm1` falls back to `dumpsys device_policy` (checked on the API 29 and 34
emulators: false before provisioning, true after, false after removal). From API 34 that dump
also has a "Device Owner Type:" line, which the check ignores.

How run 2 was driven: with adb cut off, taps and the PIN went through the emulator console
(`event mouse`) and results were read from emulator screenshots, then checked over adb once USB
debugging was back on. Not covered: real touch input, the cold reboot on levels other than 34,
physical phones and OEM builds (Milestone 7).

### Audit retention (Milestone 3, stage 6), 2026-12-19

Trimming must never make recovery miss an app. Recovery lifts every app in the ledger, the stored
policy, or a `SUSPEND` / `RECONCILE` / `BLOCK_UNINSTALL` audit entry; before such an entry is
trimmed, its app is added to the ledger. Security and recovery entries are never trimmed
(schema v4); identical refused attempts in a row are counted on one entry.

What this means when recovering: the audit tab can show an entry such as
"RECOVERY · NOT_AUTHORIZED … 4 times in total, last at …". That is one entry standing for
repeated wrong attempts, not a fault. Nothing about removal changes: the PIN, the recovery code
and, as the last resort, factory reset work as before.

#### Schema v4 (repeat counts, no cap on security entries), 2026-12-19

Test emulators only, each wiped first: `LifeLens_API29` and `LifeLens_API35`. Pixel_5 and Pixel_6
were not touched. The "old" builds are `b81dece` (schema v3), signed with the same test key.

| Check | Result |
|---|---|
| Retention SQL and the v3 → v4 migration on the phone's own SQLite (`AuditRetentionDeviceTest`, `MigrationDeviceTest`: a v3 file made with the exact `3.json` SQL, in WAL mode, whose first access after the upgrade is an audit insert in a transaction) | API 29 (SQLite 3.22.0) and API 35 (SQLite 3.44.3): OK (4 tests) |
| Signed release, API 29 and API 35: install `b81dece`, provision, set PIN and recovery code, restrict the test app, then update in place to the v4 release | On both: update succeeded; still Device Owner, test app still suspended, LifeLens opened to Status (PIN kept), audit tab still lists the earlier `SUSPEND` and `BLOCK_UNINSTALL` entries; PIN unlock; restriction and Device Owner survived `am crash` + `am kill`; removal with the recovery code: no owner, app unsuspended; both apps uninstalled |
| API 29, debug builds: `b81dece` provisioned with the test app restricted, database grown via `run-as` to 1523 entries (1503 routine, 20 wrong-PIN `RECOVERY`, one old `SUSPEND` for an app no other table knows), still v3 | Update to the v4 build kept Device Owner and the restriction |
| First entry after the update (unrestricting the test app), database pulled | `user_version` 4, `PRAGMA integrity_check` ok, both new columns present, `lastTimestampMillis` set on every row; 1020 entries: routine exactly 1000 (newest), all 20 seeded refusals still there as 20 separate rows (old rows are never merged); the old app's entry was trimmed and the app is now in the ledger |
| Restrict again, then wrong recovery codes on the removal screen | Each refused; still Device Owner and restricted. In the database: one `RECOVERY · NOT_AUTHORIZED · RECOVERY_CODE: MALFORMED` row with `repeatCount` 4; the audit tab (read from the UI dump) shows "4 times in total, last at 8:53:56 PM" |
| Then remove with the real recovery code | "Done"; no owner, app unsuspended, both apps uninstalled |

Harness notes, so the results file reads correctly: the first seeded run logged two FAIL rows.
One was "Unlock with PIN" when the session was already unlocked (no pad to tap; the next change
applied without `AUTH_REQUIRED`). The other: my script typed the wrong code once and tapped three
times, but LifeLens clears the field after each submit, so only one attempt was made, and the
database correctly showed a count of 1. The script was fixed to type before every tap and the
run resumed from the same phone state. A screenshot of the count line was not kept (the capture
file was corrupted); the UI dump above is the evidence.

Not tested on a device: a lockout lasting hours (the 10,100-attempt flood is a JVM test),
recovery resumed after a crash with a trimmed log (the resume path reads the same candidates),
and a real v3 → v4 upgrade on API levels other than 29 and 35.

#### First version (two capped groups, schema v3), 2026-12-19

Superseded by the v4 rework above; kept for the record.

| Check | Result |
|---|---|
| Trimming SQL on the phone's own SQLite (`AuditRetentionDeviceTest`, no Device Owner needed) | API 29 (SQLite 3.22.0) and API 35 (SQLite 3.44.3): OK (2 tests) |
| API 29, signed release: install `b81dece` (before trimming), provision, set PIN, restrict the test app, then update in place to the new release | Update succeeded; still Device Owner, test app still suspended; LifeLens opened to Status (PIN kept, no setup again); audit tab still lists the earlier `SUSPEND` and `BLOCK_UNINSTALL` entries |
| Same install after the update | PIN unlock; restriction and Device Owner survive `am crash` + `am kill`; removal with the recovery code: no owner, app unsuspended; both apps uninstalled |
| API 29, debug builds: `b81dece` provisioned with the test app restricted, then the database grown (via `run-as`) to 1523 entries: 1503 routine, 20 wrong-PIN `RECOVERY` entries, and one old `SUSPEND` for an app no other table knows (as an install from Milestone 1 could have) | Update to the new build kept Device Owner and the restriction; nothing trimmed until the next entry |
| First entry after the update (unrestricting the test app) | 1020 entries left: routine exactly 1000 (newest), all 20 security entries kept; the old app's entry was trimmed and the app is now in the suspension ledger |
| Restrict again, then remove with the recovery code | "Done"; no owner, app unsuspended, both apps uninstalled (the extra ledger app is not installed, which recovery treats as nothing to lift) |

The 5000 security-entry cap this version had no longer exists.
