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
#>
[CmdletBinding()]
param(
    [string] $WipeAvd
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

$accounts = (Invoke-Adb shell dumpsys account) | Select-String -Pattern 'Account \{name='
if (@($accounts).Count -gt 0) {
    throw "Device has $(@($accounts).Count) account(s). Device Owner requires none: wipe the device first (-WipeAvd)."
}

Write-Host 'Building debug APKs...'
Invoke-LifeLensGradle -Tasks @(':app:assembleDebug', ':testtarget:assembleDebug')

Write-Host 'Installing (testOnly builds need -t)...'
Invoke-Adb install -r -t (Get-LifeLensApk -Module 'app') | Out-Null
Invoke-Adb install -r -t (Get-LifeLensApk -Module 'testtarget') | Out-Null

if (Test-LifeLensDeviceOwner) {
    Write-Host 'LifeLens is already Device Owner.'
} else {
    Write-Host "Setting Device Owner: $AdminComponent"
    Invoke-Adb shell dpm set-device-owner $AdminComponent | Write-Host
}

if (-not (Test-LifeLensDeviceOwner)) { throw 'Device Owner was NOT set (see output above).' }
Write-Host 'OK: dumpsys device_policy reports LifeLens as Device Owner.'
