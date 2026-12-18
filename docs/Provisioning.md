# Device Owner provisioning

LifeLens restricts apps with Device Owner (DO) APIs. DO is the most privileged role a
third-party app can hold, so read this page before provisioning anything.

## Requirements

* DO can only be set on a device with **no accounts** and **one user**: in practice, straight
  after a factory reset, before any Google account is added.
* Admin component: `com.lifelens.app/com.lifelens.device.policy.LifeLensDeviceAdminReceiver`.

## Development: emulator via adb (the only path verified so far)

```powershell
# DESTRUCTIVE for that AVD: starts it with -wipe-data, then installs and provisions LifeLens.
.\tools\provision-emulator.ps1 -WipeAvd Pixel_6

# Real-OS instrumented tests (suspend/unsuspend :testtarget, protected-package refusals)
.\tools\run-device-owner-tests.ps1

# Remove DO again (works only because debug builds are testOnly)
.\tools\deprovision.ps1 -Uninstall
```

Equivalent manual command:

```powershell
adb install -r -t android\app\build\outputs\apk\debug\app-debug.apk
adb shell dpm set-device-owner com.lifelens.app/com.lifelens.device.policy.LifeLensDeviceAdminReceiver
```

### Known emulator quirk: "already some accounts" right after boot

Observed on the API 36 emulator: immediately after a `-wipe-data` cold boot, `dpm set-device-owner`
failed with `IllegalStateException: Not allowed to set the device owner because there are already
some accounts on the device`, while `dumpsys account` reported `Accounts: 0`. The same command
succeeded about a minute later. The provisioning script checks the account count first, then
retries only for this specific error.

### Why `am instrument` instead of `connectedAndroidTest`

`connectedAndroidTest` uninstalls the app when it finishes. Uninstalling the active Device Owner
is expected to be refused by Android (not yet verified here), and even if it succeeded it would
drop Device Owner. The script installs the APKs and runs `am instrument` directly.

## Removing Device Owner

| Build | How |
|---|---|
| Debug (`android:testOnly="true"`) | `adb shell dpm remove-active-admin <component>` |
| Any build | In the app: Parent → **Remove LifeLens…** with the PIN or recovery code (lifts every restriction first). See the [recovery runbook](RecoveryRunbook.md). Verified on the emulator with a debug build only |
| Release | The in-app removal above, or factory reset |

## Production paths (not yet implemented or tested)

* **QR code** (Android 7+; tap the welcome screen 6 times). The QR code carries the admin
  component, an HTTPS download URL for the APK, and the SHA-256 checksum of the signing
  certificate. On Android 12+ the DPC must handle `GET_PROVISIONING_MODE` and
  `ADMIN_POLICY_COMPLIANCE`. Both activities are declared in `:device:policy`, but the flow has
  not been run end to end. Planned for Milestone 7.
* **Zero-touch / Knox Mobile Enrollment**: needs reseller or enterprise enrolment.
* **Distribution**: Google Play restricts consumer apps that act as a DPC. Plan for sideloading or
  QR distribution unless Google's review is passed.

## What Device Owner can and cannot do here

| Capability | API | Notes |
|---|---|---|
| Suspend / unsuspend apps | `setPackagesSuspended` | Used in M1. Android refuses some packages (returned as failures) |
| Read suspension | `isPackageSuspended` | Used in M1 |
| Block own uninstall | (implicit) | Expected from Android for the active DO; **not yet verified** (Settings shows Uninstall enabled; not tapped) |
| Block clearing own data | (implicit) | **Verified on emulator**: Settings disables Clear storage; `pm clear` is refused |
| Give up Device Owner | `clearDeviceOwnerApp` | Used by recovery (M2). Deprecated since API 26 but still the only self-removal API. **Verified on emulator** (debug build) |
| Hardening restrictions | `addUserRestriction` | Milestone 3, release builds only (safe boot, debugging, add user; factory reset needs a decision) |
| Grant Usage access | n/a | **Not possible**: it is an app-op; the user must enable it in Settings |
