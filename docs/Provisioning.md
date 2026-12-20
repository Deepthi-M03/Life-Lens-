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

# Signed RELEASE build (not testOnly: afterwards only the in-app removal or a wipe removes it)
. "$env:USERPROFILE\.lifelens-test-signing\use-test-signing.ps1"   # sets LIFELENS_RELEASE_*
.\tools\provision-emulator.ps1 -WipeAvd Pixel_6 -Release
```

The script ends by opening LifeLens, which shows only PIN setup until a PIN is set: set it straight
away (whoever opens LifeLens first sets the PIN).

### Release signing

`android/app/build.gradle.kts` signs the release build only when these environment variables are
set; otherwise it is unsigned (as in CI). No key or password is ever in the repository.

| Variable | Meaning |
|---|---|
| `LIFELENS_RELEASE_KEYSTORE` | Path to the keystore |
| `LIFELENS_RELEASE_KEYSTORE_PASSWORD`, `LIFELENS_RELEASE_KEY_PASSWORD` | Passwords |
| `LIFELENS_RELEASE_KEY_ALIAS` | Key alias |

**The signing key decides who can ever update LifeLens on a provisioned phone.** Android refuses
an update signed with another key (verified: `INSTALL_FAILED_UPDATE_INCOMPATIBLE`), and a Device
Owner can't be uninstalled to make room for one. Losing the production key means provisioned
phones can only get a new LifeLens after the in-app removal or a factory reset. Production key
custody is Milestone 7. The development machine has a **test** key in
`%USERPROFILE%\.lifelens-test-signing\` (outside the repository, not for production).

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
retries only for this specific error (seen again in M3: refused three times, then succeeded).
An earlier version of the script never actually retried, because Windows PowerShell 5.1 turned
adb's error output into a terminating error; fixed in M3.

### Why `am instrument` instead of `connectedAndroidTest`

`connectedAndroidTest` uninstalls the app when it finishes, and Android refuses to uninstall the
active Device Owner (verified with a release build: `DELETE_FAILED_DEVICE_POLICY_MANAGER`). The script installs the APKs and runs `am instrument` directly.

## Removing Device Owner

| Build | How |
|---|---|
| Debug (`android:testOnly="true"`) | `adb shell dpm remove-active-admin <component>` |
| Any build | In the app: Parent → **Remove LifeLens…** with the PIN or recovery code (lifts every restriction first). See the [recovery runbook](RecoveryRunbook.md). Verified on the emulator with a debug build and a signed release build |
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
| Block own uninstall | (implicit) | **Verified on emulator** (release build): `adb uninstall` → `DELETE_FAILED_DEVICE_POLICY_MANAGER`. Settings' Uninstall button was not tapped |
| Block clearing own data | (implicit) | **Verified on emulator**: Settings disables Clear storage; `pm clear` is refused |
| Give up Device Owner | `clearDeviceOwnerApp` | Used by recovery (M2). Deprecated since API 26 but still the only self-removal API. **Verified on emulator** (debug and signed release builds) |
| Hardening restrictions | `addUserRestriction` (`DISALLOW_ADD_USER`, `DISALLOW_SAFE_BOOT`, `DISALLOW_DEBUGGING_FEATURES`), `setPermittedInputMethods`, `setPermittedAccessibilityServices` (empty list = system only) | M3 stage 4, release builds only, parent switch "Protect this phone". **Verified on emulator** (signed release build): applied and read back, adb cut off, all lifted by removal (see the Recovery runbook). `DISALLOW_FACTORY_RESET` is never used |
| Grant Usage access | n/a | **Not possible**: it is an app-op; the user must enable it in Settings |
