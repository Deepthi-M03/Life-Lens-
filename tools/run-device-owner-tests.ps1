<#
.SYNOPSIS
  Runs the Device Owner instrumented tests against the REAL DevicePolicyManager.

.DESCRIPTION
  Uses `am instrument` directly instead of `gradlew connectedAndroidTest`, because the Gradle
  task tries to uninstall the app afterwards, and a Device Owner app cannot be uninstalled.
  Precondition: tools/provision-emulator.ps1 has succeeded on the connected device.
#>
[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'LifeLensTools.psm1') -Force

if (-not (Test-LifeLensDeviceOwner)) { throw 'LifeLens is not Device Owner. Run tools/provision-emulator.ps1 first.' }

Invoke-LifeLensGradle -Tasks @(':app:assembleDebug', ':app:assembleDebugAndroidTest', ':testtarget:assembleDebug')

# Updating a Device Owner app in place keeps Device Owner status.
Invoke-Adb install -r -t (Get-LifeLensApk -Module 'app') | Out-Null
Invoke-Adb install -r -t (Get-LifeLensApk -Module 'testtarget') | Out-Null
Invoke-Adb install -r -t (Get-LifeLensApk -Module 'app' -AndroidTest) | Out-Null

$adb = Get-Adb
$output = & $adb shell am instrument -w -r "$AppId.test/androidx.test.runner.AndroidJUnitRunner" 2>&1
$output | Write-Host

$text = $output -join "`n"
if ($text -match 'FAILURES!!!' -or $text -match 'INSTRUMENTATION_FAILED' -or $text -notmatch 'OK \(\d+ tests?\)') {
    throw 'Instrumented Device Owner tests FAILED (see output above).'
}
Write-Host 'Instrumented Device Owner tests passed.'
