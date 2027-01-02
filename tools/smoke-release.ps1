# Run against a disposable emulator or dedicated test device. Never uninstall or clear data.
param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [Parameter(Mandatory = $true)][string]$Apk,
    [ValidateRange(1, 10)][int]$Starts = 3
)
$ErrorActionPreference = 'Stop'
$adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe' } else { 'adb' }
$package = 'com.aistudio.novelreader.kxmpzq'
function Invoke-TestDevice {
    $output = & $adb -s $Serial @args
    if ($LASTEXITCODE) { throw "adb failed: $output" }
    $output
}

$path = (Resolve-Path -LiteralPath $Apk).ProviderPath
$install = Invoke-TestDevice install -r --no-streaming $path
if ($install -notcontains 'Success') { throw "Install failed: $install" }
Invoke-TestDevice shell dumpsys package $package | Select-String 'versionName=|versionCode=|firstInstallTime='
for ($i = 1; $i -le $Starts; $i++) {
    Invoke-TestDevice shell am force-stop $package
    $start = Invoke-TestDevice shell am start -W -n "$package/com.example.MainActivity"
    Start-Sleep -Seconds 6
    $appPid = & $adb -s $Serial shell pidof $package
    $focused = Invoke-TestDevice shell dumpsys activity activities |
        Select-String 'mResumedActivity|topResumedActivity|ResumedActivity:'
    if (!$appPid -or $start -notcontains 'Status: ok' -or
        !($focused | Select-String -SimpleMatch "$package/")) {
        Invoke-TestDevice logcat -b crash -d -t 40
        throw "Release cold start $i failed: $start"
    }
    Write-Output "Cold start $i passed (PID $appPid)"
}
Get-FileHash -Algorithm SHA256 -LiteralPath $path
