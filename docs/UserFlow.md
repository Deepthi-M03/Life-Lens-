# User flows

What a parent and a child can do **today** (debug build, set up with adb), then the planned flows.
Screen and button names match the app.

## 1. Set up (parent, today)

1. Wipe the phone or emulator; add no accounts.
2. Install LifeLens and make it Device Owner with adb ([Provisioning](Provisioning.md)).
3. LifeLens opens (the provisioning script starts it) on **Welcome to LifeLens**: until a PIN is
   set it shows only PIN setup, with no tabs.
4. Type a PIN on LifeLens's own number pad (6–12 digits; repeated digits and runs are refused),
   then the same PIN again.
5. LifeLens shows **Your recovery code** once. Write it down away from the phone, then tap
   **I have written it down**. Only then are the PIN and the code saved; if LifeLens is closed or
   crashes before that, nothing was saved and setup starts again.
6. The tabs appear. **Status** shows Device Owner **Active**.

> Still trust on first use: whoever opens LifeLens first after provisioning sets the PIN, so set it
> straight away.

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
recovery code → enter the new PIN twice on the pad. LifeLens locks afterwards. Using the recovery
code also shows a new code; the used one keeps working until you confirm the new one.

**Parent** → **Make a new recovery code** → PIN → write the new code down → **I have written it
down**. The old code stops working only at that moment.

### Protect this phone (release builds only)

**Parent** → unlock → **Phone protections** switch. It blocks adding users and guests, safe
mode, USB debugging and developer tools, and keyboards and accessibility apps other than the
phone's own. Each item shows what Android reports (blocked / allowed). Factory reset always stays
allowed. Turning the switch off, or removing LifeLens, turns every item off. In debug builds the
switch is disabled ("Available in release builds only"). After removing LifeLens, USB debugging
stays off until turned on again in Developer options.

## 5. Remove LifeLens (parent)

**Parent** → **Remove LifeLens…** → PIN or recovery code → tick the confirmation →
**Lift restrictions and remove LifeLens**. LifeLens lifts every restriction, checks with Android,
and only then stops being Device Owner. Details and troubleshooting:
[Recovery runbook](RecoveryRunbook.md).

## Planned flows

| Flow | Milestone |
|---|---|
| Set-up wizard / QR provisioning, opening straight on PIN setup | 7 |
| Child asks for access → camera check → age group → time-limited unlock, PIN fallback when unsure | 4–6 |
