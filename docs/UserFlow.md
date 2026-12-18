# User flows

What a parent and a child can do **today** (debug build, set up with adb), then the planned flows.
Screen and button names match the app.

## 1. Set up (parent, today)

1. Wipe the phone or emulator; add no accounts.
2. Install LifeLens and make it Device Owner with adb ([Provisioning](Provisioning.md)).
3. Open LifeLens. **Status** shows Device Owner **Active**.
4. **Parent** tab → **Set a parent PIN**: 6–12 digits; repeated digits and runs are refused.
5. LifeLens shows **Your recovery code** once. Write it down away from the phone, then tap
   **I have written it down**.

> Gap: until a PIN is set, whoever opens LifeLens first sets it. Milestone 3 makes PIN setup part of
> provisioning.

## 2. Restrict an app (parent)

1. **Parent** → enter the PIN → **Unlock**. The screen shows the time left (5 minutes).
2. **Apps** → switch the app on. The row shows **Suspended by Android** only once Android confirms.
3. **Lock now**, or leave LifeLens: the session ends and the Apps tab shows **Locked**.

Every attempt, including refused ones, is in the **Audit log** tab.

## 3. What the child sees

* A restricted app's icon stays on the home screen; opening it shows Android's own "blocked"
  dialog. The app does not start.
* A restricted app can't be uninstalled: Settings shows "Blocked by work policy". The Apps tab
  shows it as "Can't be uninstalled while restricted".
* In LifeLens, the Apps tab is **Locked**; switches can't be changed without the PIN.
* Wrong PIN guesses: 5 free tries, then a growing wait (30 s up to 1 h per try), kept across
  restarts.

## 4. Change or reset the PIN (parent)

**Parent** → **Change PIN, or reset a forgotten PIN with the recovery code** → choose PIN or
recovery code → enter the new PIN twice. LifeLens locks afterwards.

## 5. Remove LifeLens (parent)

**Parent** → **Remove LifeLens…** → PIN or recovery code → tick the confirmation →
**Lift restrictions and remove LifeLens**. LifeLens lifts every restriction, checks with Android,
and only then stops being Device Owner. Details and troubleshooting:
[Recovery runbook](RecoveryRunbook.md).

## Planned flows

| Flow | Milestone |
|---|---|
| Set-up wizard / QR provisioning with PIN setup built in | 3 (PIN), 7 (QR) |
| Child asks for access → camera check → age group → time-limited unlock, PIN fallback when unsure | 4–6 |
