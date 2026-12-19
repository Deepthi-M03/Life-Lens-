<#
.SYNOPSIS
  Builds LifeLens, installs it on a running emulator/device and makes it Device Owner via adb.

.DESCRIPTION
  Device Owner can only be set when the device has NO accounts and a single user, which in
  practice means right after a factory reset. This script never wipes anything unless you
  pass -WipeAvd, which starts the named AVD with -wipe-data (destroys that AVD's user data).

.EXAMPLE
  # Wipe and boot the Pixel_6 AVD, then provision (destructive for that AVD only):
  .\tools\provision-emulator.ps1 -WipeAvd Pixel_6

.EXAMPLE
  # Provision an already-running, already-clean emulator:
  .\tools\provision-emulator.ps1

.EXAMPLE
  # Provision a signed RELEASE build (not testOnly: adb cannot remove it; only the in-app
  # removal or a wipe can). Needs the LIFELENS_RELEASE_* signing variables (docs/Provisioning.md):
  .\tools\provision-emulator.ps1 -WipeAvd Pixel_6 -Release
#>
[CmdletBinding()]
param(
    [string] $WipeAvd,
    # Required to provision anything that is not an emulator. Device Owner on a physical phone
    # can only be removed from inside LifeLens or by a factory reset.
    [switch] $AllowPhysicalDevice,
    # Build and install the signed release variant instead of the testOnly debug build.
    [switch] $Release
)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'LifeLensTools.psm1') -Force

if ($WipeAvd) {
    $emulator = Join-Path (Get-LifeLensSdk) 'emulator\emulator.exe'
    Write-Host "Starting AVD '$WipeAvd' with -wipe-data (its user data is erased)..."
    Start-Process -FilePath $emulator -ArgumentList @('-avd', $WipeAvd, '-wipe-data', '-no-snapshot-save') | Out-Null
}

Write-Host 'Waiting for device to boot...'
Wait-LifeLensBoot

$devices = (Invoke-Adb devices) | Select-String -Pattern "`tdevice$"
if (@($devices).Count -ne 1) { throw "Expected exactly one connected device, found $(@($devices).Count). Disconnect others." }

$isEmulator = ((Invoke-Adb shell getprop ro.kernel.qemu) -join '').Trim() -eq '1' -or
    ((Invoke-Adb shell getprop ro.boot.qemu) -join '').Trim() -eq '1'
if (-not $isEmulator -and -not $AllowPhysicalDevice) {
    throw 'The connected device is not an emulator. Refusing to provision it; pass -AllowPhysicalDevice if you really mean to.'
}

$accountCounts = (Invoke-Adb shell dumpsys account) | Select-String -Pattern '^\s*Accounts:\s*(\d+)' |
    ForEach-Object { [int]$_.Matches[0].Groups[1].Value }
$totalAccounts = ($accountCounts | Measure-Object -Sum).Sum
if ($totalAccounts -gt 0) {
    throw "Device has $totalAccounts account(s). Device Owner requires none: wipe the device first (-WipeAvd)."
}

if ($Release) {
    if (-not $env:LIFELENS_RELEASE_KEYSTORE) { throw 'LIFELENS_RELEASE_KEYSTORE is not set: an unsigned release build cannot be installed.' }
    Write-Host 'Building the signed release APK and the debug test target...'
    Invoke-LifeLensGradle -Tasks @(':app:assembleRelease', ':testtarget:assembleDebug')
    Write-Host 'Installing the release build (no -t: it is not testOnly)...'
    Invoke-Adb install -r (Get-LifeLensApk -Module 'app' -Variant 'release') | Out-Null
} else {
    Write-Host 'Building debug APKs...'
    Invoke-LifeLensGradle -Tasks @(':app:assembleDebug', ':testtarget:assembleDebug')
    Write-Host 'Installing (testOnly builds need -t)...'
    Invoke-Adb install -r -t (Get-LifeLensApk -Module 'app') | Out-Null
}
Invoke-Adb install -r -t (Get-LifeLensApk -Module 'testtarget') | Out-Null

if (Test-LifeLensDeviceOwner) {
    Write-Host 'LifeLens is already Device Owner.'
} else {
    Write-Host "Setting Device Owner: $AdminComponent"
    # Observed on the API 36 emulator: right after a cold boot, DevicePolicyManagerService can
    # report "already some accounts" although `dumpsys account` shows 0 (its account check is
    # computed asynchronously). We verified 0 accounts above, so retry a few times.
    $adb = Get-Adb
    for ($attempt = 1; $attempt -le 6; $attempt++) {
        # dpm reports refusals on stderr. With ErrorActionPreference=Stop, Windows PowerShell 5.1 turns
        # that into a terminating error, so the retry below never ran: capture it with Continue.
        $ErrorActionPreference = 'Continue'
        $result = (& $adb shell dpm set-device-owner $AdminComponent 2>&1 | ForEach-Object { "$_" }) -join "`n"
        $ErrorActionPreference = 'Stop'
        if ($result -match '(?m)^Success') { Write-Host $result; break }
        if ($result -notmatch 'already some accounts' -or $attempt -eq 6) { throw "set-device-owner failed: $result" }
        Write-Host "Attempt $attempt refused (stale account check right after boot); retrying in 20 s..."
        Start-Sleep -Seconds 20
    }
}

if (-not (Test-LifeLensDeviceOwner)) { throw 'Device Owner was NOT set (see output above).' }
Write-Host 'OK: `dpm list-owners` reports LifeLens as Device Owner.'
# Open LifeLens so the parent sets the PIN straight away (it shows only PIN setup until then).
& $adb shell am start -n com.lifelens.app/.MainActivity | Out-Null
Write-Host 'Opened LifeLens: set the parent PIN now.'
