# Shared helpers for the LifeLens emulator scripts. Read-only except where a function says so.

$script:RepoRoot = Split-Path -Parent $PSScriptRoot
$script:AndroidDir = Join-Path $script:RepoRoot 'android'
$script:AppId = 'com.lifelens.app'
$script:AdminComponent = 'com.lifelens.app/com.lifelens.device.policy.LifeLensDeviceAdminReceiver'
$script:TargetId = 'com.lifelens.testtarget'

function Get-LifeLensSdk {
    $candidates = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) | Where-Object { $_ }
    foreach ($c in $candidates) { if (Test-Path (Join-Path $c 'platform-tools\adb.exe')) { return $c } }
    throw 'Android SDK not found. Set ANDROID_HOME.'
}

function Get-Adb { Join-Path (Get-LifeLensSdk) 'platform-tools\adb.exe' }

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments)] [string[]] $Arguments)
    $adb = Get-Adb
    $out = & $adb @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "adb $($Arguments -join ' ') failed ($LASTEXITCODE): $out" }
    return $out
}

function Invoke-LifeLensGradle {
    param([Parameter(Mandatory)] [string[]] $Tasks)
    $jbr = 'C:\Program Files\Android\Android Studio\jbr'
    if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { $env:JAVA_HOME = $jbr }
    Push-Location $script:AndroidDir
    try {
        & .\gradlew.bat @Tasks --console=plain
        if ($LASTEXITCODE -ne 0) { throw "Gradle failed: $($Tasks -join ' ')" }
    } finally { Pop-Location }
}

function Wait-LifeLensBoot {
    param([int] $TimeoutSeconds = 300)
    $adb = Get-Adb
    & $adb wait-for-device
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $booted = (& $adb shell getprop sys.boot_completed 2>$null) -join ''
        if ($booted.Trim() -eq '1') { return }
        Start-Sleep -Seconds 3
    }
    throw "Device did not finish booting within $TimeoutSeconds s"
}

function Get-LifeLensApk {
    param([Parameter(Mandatory)] [string] $Module, [string] $Variant = 'debug', [switch] $AndroidTest)
    $dir = if ($AndroidTest) { "$Module\build\outputs\apk\androidTest\$Variant" } else { "$Module\build\outputs\apk\$Variant" }
    $apk = Get-ChildItem (Join-Path $script:AndroidDir $dir) -Filter *.apk -ErrorAction Stop | Select-Object -First 1
    if (-not $apk) { throw "No APK in $dir" }
    return $apk.FullName
}

function Test-LifeLensDeviceOwner {
    # `dpm list-owners` prints one line per owner, e.g.
    #   User 0: admin=com.lifelens.app/com.lifelens.device.policy.LifeLensDeviceAdminReceiver,DeviceOwner
    # or "no owners". Require our package AND a Device Owner marker on the SAME line.
    # (An earlier version matched the whole dumpsys text and gave a false positive.)
    #
    # Android 10 (API 29) has no `dpm list-owners` ("Unknown command"), so fall back to
    # `dumpsys device_policy`. There the owner is a block that starts with a line that is exactly
    # "Device Owner:" and names the admin a few lines below, e.g.
    #   Device Owner:
    #     admin=ComponentInfo{com.lifelens.app/com.lifelens.device.policy.LifeLensDeviceAdminReceiver}
    # API 34+ also prints a "Device Owner Type:" line, so match the header line exactly.
    # Checked on the API 29 (fallback) and API 34 emulators in M3 stage 5.
    $adb = Get-Adb
    # Callers run with ErrorActionPreference=Stop; adb's stderr would then end the script in PS 5.1.
    $ErrorActionPreference = 'Continue'
    $lines = @(& $adb shell dpm list-owners 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -eq 0 -and -not ($lines -match 'Unknown command|usage:')) {
        foreach ($line in $lines) {
            if ($line -match [regex]::Escape("$($script:AppId)/") -and $line -match 'DeviceOwner|Device Owner') { return $true }
        }
        return $false
    }
    return Test-LifeLensDeviceOwnerFromDumpsys -Lines (Invoke-Adb shell dumpsys device_policy)
}

function Test-LifeLensDeviceOwnerFromDumpsys {
    # Pure parser, separate so it can be checked without a device.
    param([string[]] $Lines)
    $lines = @($Lines)
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match '^\s*Device Owner:\s*$') {
            $end = [Math]::Min($i + 4, $lines.Count - 1)
            for ($j = $i + 1; $j -le $end; $j++) {
                if ($lines[$j] -match ('admin=ComponentInfo\{' + [regex]::Escape("$($script:AppId)/"))) { return $true }
            }
        }
    }
    return $false
}

Export-ModuleMember -Function * -Variable AppId, AdminComponent, TargetId, AndroidDir
