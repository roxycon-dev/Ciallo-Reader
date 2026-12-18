[CmdletBinding()]
param(
    [Parameter(Mandatory)] [ValidatePattern('^emulator-[0-9]+$')] [string] $Serial,
    [Parameter(Mandatory)] [string] $AppApk,
    [Parameter(Mandatory)] [string] $TestApk,
    [Parameter(Mandatory)] [string] $EvidenceFolder,
    [string] $AdbPath,
    [string] $GateScript,
    [switch] $DedicatedAvd,
    [switch] $ReuseInstalled,
    [switch] $IncludeDiscover,
    [switch] $DiscoverOnly,
    [switch] $RequireFullCoverage
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if (-not $DedicatedAvd) { throw 'Use -DedicatedAvd only for an isolated emulator reserved for this test.' }
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$app = (Resolve-Path -LiteralPath $AppApk).Path
$test = (Resolve-Path -LiteralPath $TestApk).Path
if (-not $AdbPath) {
    $fromPath = Get-Command adb -ErrorAction SilentlyContinue
    if ($fromPath) { $AdbPath = $fromPath.Source }
    else { $AdbPath = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
}
$adb = (Resolve-Path -LiteralPath $AdbPath).Path
$pkg = 'com.aistudio.novelreader.kxmpzq.debug'
$instrument = "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
$testClass = 'com.example.source.sync.ManagedRuntimeCatalogDeviceTest'
$base = "/sdcard/Android/data/$pkg/files"
$evidence = [IO.Path]::GetFullPath($EvidenceFolder)

function RunAdb([string[]] $Arguments) {
    $out = & $adb -s $Serial @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "adb failed: $($Arguments -join ' ') `n$($out -join "`n")" }
    return $out
}

function RunFolders([string] $Name = 'catalog-proof') {
    # An app which has never been launched may not have its external-files folder yet.
    $out = & $adb -s $Serial shell "if [ -d '$base' ]; then ls '$base'; fi" 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Could not enumerate fixture evidence: $out" }
    return $out | Where-Object { $_ -match ('^' + [regex]::Escape($Name) + '-[a-f0-9-]{36}$') }
}

function RunDiscover([string] $discoverDir, [string] $hash) {
    $beforeDiscover = @(RunFolders 'discover-proof')
    $discoverClass = 'com.example.discover.ManagedDiscoverDeviceTest'
    $results = (RunAdb @('shell','am','instrument','-w','-r','-e','class',$discoverClass,'-e','catalogProof','true',$instrument)) -join "`n"
    Write-Output $results
    if ($results -notmatch '\bOK \(1 test\)' -or $results -match 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED') {
        throw 'Discover Android instrumentation did not pass. Previously pulled source evidence stays intact.'
    }
    $dirs = @(RunFolders 'discover-proof' | Where-Object { $_ -notin $beforeDiscover })
    if ($dirs.Count -ne 1) { throw 'Expected one new Discover evidence directory.' }
    RunAdb @('pull', "$base/$($dirs[0])", $discoverDir) | Write-Host
    $discoverManifest = Get-Content -Raw -LiteralPath (Join-Path $discoverDir 'discover-proof.json') | ConvertFrom-Json
    if ($discoverManifest.apkSha256 -ne $hash) { throw 'Discover evidence is not from the same APK.' }
    Write-Output "Same-install Discover fixture: $($discoverManifest.beforeRevision) -> $($discoverManifest.afterRevision), APK SHA-256 $hash"
}

if ((RunAdb @('get-state') | Out-String).Trim() -ne 'device') { throw "Emulator not active: $Serial" }
$identity = (RunAdb @('shell','getprop','ro.kernel.qemu') | Out-String).Trim()
if ($identity -ne '1') { throw 'This acceptance test is restricted to an emulator.' }
if (Test-Path -LiteralPath $evidence) { throw 'Evidence destination already exists. Pick a fresh folder.' }
if (-not $ReuseInstalled) {
    RunAdb @('install','-r',$app) | Write-Host
    RunAdb @('install','-r',$test) | Write-Host
}
$hash = (Get-FileHash -LiteralPath $app -Algorithm SHA256).Hash.ToLowerInvariant()
if ($DiscoverOnly) {
    if ($IncludeDiscover -or $RequireFullCoverage) { throw 'Use DiscoverOnly without IncludeDiscover or RequireFullCoverage.' }
    RunDiscover $evidence $hash
    return
}
$previous = @(RunFolders)
$run = (RunAdb @('shell','am','instrument','-w','-r','-e','class',$testClass,'-e','catalogProof','true',$instrument)) -join "`n"
Write-Output $run
if ($run -notmatch '\bOK \(1 test\)' -or $run -match 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED') {
    throw 'Android instrumentation did not pass. No behavior proof was accepted.'
}
$new = @(RunFolders | Where-Object { $_ -notin $previous })
if ($new.Count -ne 1) { throw 'Expected one unambiguous new evidence directory from the passing test.' }
RunAdb @('pull', "$base/$($new[0])", $evidence) | Write-Host
$proof = Join-Path $evidence 'proof.json'
if (-not (Test-Path -LiteralPath $proof)) { throw 'Proof manifest was not generated.' }
$manifest = Get-Content -Raw -LiteralPath $proof | ConvertFrom-Json
if ($manifest.apkSha256 -ne $hash) { throw 'Installed APK evidence does not match the tested APK file.' }
Write-Output "Same-install accepted fixture: $($manifest.beforeRevision) -> $($manifest.afterRevision), APK SHA-256 $hash"
if ($GateScript) {
    $inventory = Join-Path $root 'app\src\androidTest\assets\catalog-304-public.json'
    & python $GateScript --inventory $inventory --proof $proof --evidence $evidence --apk $app
    if ($LASTEXITCODE -ne 0) {
        if ($RequireFullCoverage) { throw 'The all-source release gate has not passed.' }
        Write-Warning 'The all-source gate is not satisfied by this limited automated fixture. See its per-source results above.'
    }
} elseif ($RequireFullCoverage) {
    throw '-RequireFullCoverage also needs -GateScript.'
}



if ($IncludeDiscover) { RunDiscover (Join-Path $evidence 'discover') $hash }
