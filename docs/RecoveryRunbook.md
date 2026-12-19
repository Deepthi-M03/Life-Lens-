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
   * Anything else: see below.

What happens inside, in this order (the audit log shows `RECOVERY · STARTED`, then
`COMPLETED` or the reason it stopped):

1. A recovery marker is saved. From now on nothing can be restricted again, and the start-up
   "re-check restrictions" is paused.
2. Stored restrictions are cleared, then every app LifeLens ever suspended is unsuspended and
   allowed to be uninstalled again.
3. Each of those apps is checked with Android.
4. Only if none is still suspended or blocked from uninstalling: LifeLens gives up Device Owner,
   and Android confirms it. (A leftover uninstall block would outlive LifeLens and leave that app
   impossible to uninstall.)

## When something goes wrong

| What you see | What it means | What to do |
|---|---|---|
| "Wrong PIN" / "Wrong recovery code" | Nothing changed | Try again. The first 5 wrong tries are free; from the 6th on, each wrong try is followed by a wait (30 s, growing to 1 h) |
| "Too many wrong attempts. Try again in …" | That secret is locked for now | Wait, or switch to the **other** method: the PIN and the recovery code have separate counters |
| "The PIN can't be checked: this phone's secure key for it was lost" | The Keystore key protecting the PIN is gone | Use the **recovery code**. It works for removal, or to set a new PIN (Parent tab → "Change PIN, or reset a forgotten PIN") |
| "The stored PIN is damaged" | The PIN file is corrupt | Use the recovery code |
| "That is not a recovery code" | Wrong length or characters (not counted as a try) | Codes look like `ABCDE-12345-FGHJK-67890`; dashes, spaces and case don't matter, and O/I/L are read as 0/1/1 |
| "No parent PIN has been set up yet" | No PIN exists, so there is nothing to check | LifeLens shows only PIN setup in this state: set a PIN, then remove |
| "Not finished: these apps are still restricted: …" | Android didn't lift them; LifeLens is **still Device Owner** on purpose, so it can keep trying | Press the button again. If the same app stays listed, note its name and see "Stuck" below |
| "Every restriction was lifted, but Android did not remove LifeLens as Device Owner" | Step 4 was refused | Press the button again. If it keeps failing, see "Stuck" below |
| Phone rebooted or LifeLens crashed during removal | The marker is still "in progress" | Open LifeLens: it lifts restrictions again on its own (it never removes Device Owner by itself). Then run removal again |
| PIN **and** recovery code both lost | No secret can be checked | Only a factory reset removes LifeLens. **It erases everything on the phone.** |

### Stuck

If removal keeps stopping at the same step:

1. Read the Audit log tab: the latest `RECOVERY` entry says what failed.
2. Retrying is always safe: each step can run again.
3. Last resort: **factory reset** (Settings → System → Reset options → Erase all data). This
   removes LifeLens and all data on the phone. LifeLens does not block factory reset in this
   milestone.

## Developer checks (ADB)

```powershell
adb shell dpm list-owners                                         # "no owners" after removal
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
