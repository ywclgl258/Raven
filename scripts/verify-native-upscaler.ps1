# Verifies that the checked-in libraven_upscaler.so binaries match the Rust sources
# they claim to be built from, without requiring an Android NDK or cargo on CI.
#
# Usage:
#   pwsh -File .\scripts\verify-native-upscaler.ps1                 # verify
#   pwsh -File .\scripts\verify-native-upscaler.ps1 -UpdateManifest # after a real rebuild
#
# The manifest pins each ABI binary plus a combined hash of Cargo.toml/Cargo.lock/src.
# A source edit without rebuilding (or a rebuild without refreshing the manifest)
# therefore fails the check instead of shipping a stale .so silently.
param([switch]$UpdateManifest)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root

$abis = @('arm64-v8a', 'armeabi-v7a', 'x86_64')
$jniRoot = 'core/media/src/main/jniLibs'
$manifestPath = Join-Path $root 'native/raven-upscaler/prebuilt.sha256'

function Get-RelativeUnixPath([string]$fullPath) {
    $prefix = $root.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
    if ($fullPath.StartsWith($prefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        return $fullPath.Substring($prefix.Length).Replace('\', '/')
    }
    throw "Path outside repository: $fullPath"
}

$sourceFiles = @(Get-ChildItem -LiteralPath 'native/raven-upscaler' -Recurse -File |
    Where-Object {
        $_.FullName -notmatch '[\\/]target[\\/]' -and
        ($_.Name -in @('Cargo.toml', 'Cargo.lock') -or $_.Extension -eq '.rs')
    } | Sort-Object FullName)
if ($sourceFiles.Count -eq 0) { throw 'No Raven upscaler sources found under native/raven-upscaler.' }

$sourceHashInput = foreach ($file in $sourceFiles) {
    # Normalize line endings so the manifest produced on a Windows (CRLF) checkout
    # matches the LF checkout used by CI.
    $content = [System.IO.File]::ReadAllText($file.FullName) -replace "`r`n", "`n"
    $hash = [System.BitConverter]::ToString(
        [System.Security.Cryptography.SHA256]::Create().ComputeHash(
            [System.Text.Encoding]::UTF8.GetBytes($content)
        )
    ).Replace('-', '')
    '{0}  {1}' -f (Get-RelativeUnixPath $file.FullName), $hash
}
$sourceHash = [System.BitConverter]::ToString(
    [System.Security.Cryptography.SHA256]::Create().ComputeHash(
        [System.Text.Encoding]::UTF8.GetBytes(($sourceHashInput -join "`n"))
    )
).Replace('-', '')

$jniNames = @([regex]::Matches((Get-Content -Raw -Encoding UTF8 -LiteralPath 'native/raven-upscaler/src/lib.rs'),
        'Java_[A-Za-z0-9_]+') | ForEach-Object { $_.Value } | Sort-Object -Unique)
if ($jniNames.Count -eq 0) { throw 'No Java_* JNI entry points were found in native/raven-upscaler/src/lib.rs.' }

$entries = [ordered]@{}
$failures = New-Object System.Collections.Generic.List[string]
foreach ($abi in $abis) {
    $relative = "$jniRoot/$abi/libraven_upscaler.so"
    $binary = Join-Path $root $relative
    if (-not (Test-Path -LiteralPath $binary)) {
        $failures.Add("Missing native library: $relative")
        continue
    }
    $info = Get-Item -LiteralPath $binary
    if ($info.Length -eq 0) { $failures.Add("Empty native library: $relative") ; continue }
    $bytes = [System.IO.File]::ReadAllBytes($binary)
    if ($bytes.Length -lt 4 -or $bytes[0] -ne 0x7F -or $bytes[1] -ne 0x45 -or $bytes[2] -ne 0x4C -or $bytes[3] -ne 0x46) {
        $failures.Add("Not an ELF shared object: $relative")
        continue
    }
    $ascii = [System.Text.Encoding]::GetEncoding(28591).GetString($bytes)
    foreach ($name in $jniNames) {
        if (-not $ascii.Contains($name)) { $failures.Add("$relative does not export $name") }
    }
    $entries[$relative] = (Get-FileHash -LiteralPath $binary -Algorithm SHA256).Hash
}

$runfile = "source  $sourceHash"
if ($UpdateManifest) {
    $lines = @($entries.GetEnumerator() | ForEach-Object { '{0}  {1}' -f $_.Value, $_.Key }) + $runfile
    [System.IO.File]::WriteAllText($manifestPath, ($lines -join "`n") + "`n", [System.Text.UTF8Encoding]::new($false))
    Write-Host "Manifest updated: $(Get-RelativeUnixPath $manifestPath)" -ForegroundColor Green
    exit 0
}

if (-not (Test-Path -LiteralPath $manifestPath)) {
    Write-Host 'Native upscaler manifest is missing. Rebuild with scripts/build-rust-upscaler.ps1 and run -UpdateManifest.' -ForegroundColor Red
    exit 1
}

$expected = @{}
$expectedSource = $null
foreach ($line in Get-Content -Encoding UTF8 -LiteralPath $manifestPath) {
    if ([string]::IsNullOrWhiteSpace($line)) { continue }
    if ($line -match '^source\s+([0-9A-Fa-f]{64})$') { $expectedSource = $Matches[1].ToUpperInvariant(); continue }
    if ($line -match '^([0-9A-Fa-f]{64})\s+(.+)$') { $expected[$Matches[2].Trim()] = $Matches[1].ToUpperInvariant() }
}

foreach ($entry in $entries.GetEnumerator()) {
    if (-not $expected.ContainsKey($entry.Key)) { $failures.Add("Manifest has no hash for $($entry.Key)") }
    elseif ($expected[$entry.Key] -ne $entry.Value) { $failures.Add("$($entry.Key) hash differs from native/raven-upscaler/prebuilt.sha256 (stale or unrecorded rebuild)") }
}
if ($null -eq $expectedSource) { $failures.Add('Manifest has no source hash line.') }
elseif ($expectedSource -ne $sourceHash) { $failures.Add('Rust sources changed after the last recorded build; rebuild the .so files and refresh the manifest.') }

Write-Host "Native upscaler: $($entries.Count) ABI binary/binaries, JNI entry point(s): $($jniNames -join ', ')"
if ($failures.Count -gt 0) {
    Write-Host ''
    Write-Host "Native upscaler verification failed ($($failures.Count) item(s)):" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host "  [FAIL] $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'Native upscaler binaries match the recorded Rust sources and exported JNI symbols.' -ForegroundColor Green
