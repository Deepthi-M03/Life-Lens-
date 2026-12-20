# Objectives

In priority order. When two conflict, the earlier one wins.

1. **Never trap the device.** The parent can always lift every restriction and remove LifeLens.
   Restrictions are lifted and checked with Android *before* LifeLens gives up Device Owner, and
   critical apps (launcher, Settings, dialer, LifeLens itself) can never be suspended.
2. **Enforce for real.** Restrictions are applied by Android (Device Owner package suspension) and
   the app shows what Android reports, not what was requested. Stored restrictions are re-applied
   if the OS loses them.
3. **Parent-only control.** Every change needs a fresh parent PIN session, checked inside the
   policy layer, not only in the UI. Removal works with the PIN or a separate recovery code.
4. **Privacy first.** No network access in the app today; no images, face data or PINs stored;
   all future camera and age analysis on the device ([ADR-0004](adr/0004-privacy-and-on-device-inference.md)).
5. **Honest status.** A feature is called done only with test or device evidence, recorded in the
   [Roadmap](Roadmap.md).
6. **Age-aware access** (planned): show apps suited to the estimated age group, falling back to the
   parent PIN when unsure.

## Non-goals

* Legal age verification or identifying who a person is.
* Reading messages, browsing history, location or screen content.
* Covert monitoring: LifeLens is visible on the phone and its actions are in an on-device audit log.
* Cloud dependence: enforcement never needs the network.

## Measures of success

| Objective | Measured by |
|---|---|
| Never trap the device | Recovery verified end to end on each supported build type and Android version (Milestone 3) |
| Enforce for real | Device tests that check Android reports the app as suspended; known bypasses listed in the [Threat model](ThreatModel.md) and closed or accepted |
| Parent-only control | Architecture test that only the policy layer changes OS state; locked-state refusals in the audit log |
| Privacy first | Merged manifest has no `INTERNET` permission; unit tests that secrets never reach logs or files |
