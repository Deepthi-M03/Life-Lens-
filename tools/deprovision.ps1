<#
.SYNOPSIS
  Removes LifeLens as Device Owner (debug/testOnly builds only), lifting all suspensions first.

.DESCRIPTION
  `dpm remove-active-admin` only works because debug builds declare android:testOnly="true".
  A release build can only be removed from inside the app (clearDeviceOwnerApp) or by a
  factory reset. Pass -Uninstall to also remove the app and the test target afterwards.
#>
[CmdletBinding()]
param([switch] $Uninstall)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'LifeLensTools.psm1') -Force

if (Test-LifeLensDeviceOwner) {
    Write-Host 'Tip: un-restrict apps in the LifeLens Apps tab first; suspensions are set by the Device Owner.'
    Invoke-Adb shell dpm remove-active-admin $AdminComponent | Write-Host
    if (Test-LifeLensDeviceOwner) { throw 'LifeLens is still Device Owner.' }
    Write-Host 'Device Owner removed.'
} else {
    Write-Host 'LifeLens is not Device Owner; nothing to remove.'
}

# Report (do not assume) whether any package is still suspended after removal.
$adb = Get-Adb
$targetState = (& $adb shell dumpsys package $TargetId 2>&1) | Select-String -Pattern 'suspended='
Write-Host "Test target state after removal: $(if ($targetState) { $targetState -join '; ' } else { 'not installed or no state reported' })"

if ($Uninstall) {
    Invoke-Adb uninstall $AppId | Write-Host
    Invoke-Adb uninstall $TargetId | Write-Host
}
