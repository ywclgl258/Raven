# Audits the release APK size budget and the per-dex method-reference headroom.
#
# Usage:
#   pwsh -File .\scripts\audit-apk-size.ps1
#       Audits app/build/outputs/apk/release/app-release.apk: APK byte budget + dex headroom.
#   pwsh -File .\scripts\audit-apk-size.ps1 -DexDirectory <dir>
#       Audits the raw classes*.dex files in <dir> (R8 output) for method headroom only.
#
# CI:
#   - .github/workflows/release-verify.yml runs the APK variant right after :app:assembleRelease.
#   - .github/workflows/ci.yml runs the dex variant on the R8 output of every code-touching PR.
# A missing input is a failure, never a silent pass.
param(
    [string]$ApkPath = 'app/build/outputs/apk/release/app-release.apk',
    [string]$DexDirectory = ''
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root

$failures = New-Object System.Collections.Generic.List[string]

# --- Budgets -------------------------------------------------------------------
$maxApkBytes = 9500000
$maxMethodIds = 64000
$dexMethodIdLimit = 65536

function Resolve-RepoPath([string] $path) {
    if ([System.IO.Path]::IsPathRooted($path)) { return $path }
    return (Join-Path $root $path)
}

function Read-DexHeader([System.IO.Stream] $stream, [string] $label) {
    $buffer = New-Object byte[] 112
    $read = 0
    while ($read -lt $buffer.Length) {
        $n = $stream.Read($buffer, $read, $buffer.Length - $read)
        if ($n -le 0) { break }
        $read += $n
    }
    if ($read -lt 112) {
        $failures.Add("$label is too small to be a valid dex file.")
        return $null
    }
    # DEX header: method_ids_size is a uint32 at offset 88, class_defs_size at 96.
    return [PSCustomObject]@{
        MethodIds = [System.BitConverter]::ToUInt32($buffer, 88)
        ClassDefs = [System.BitConverter]::ToUInt32($buffer, 96)
    }
}

function Test-DexHeadroom([string] $label, $header) {
    if ($null -eq $header) { return }
    $percent = [Math]::Round(100.0 * $header.MethodIds / $dexMethodIdLimit, 1)
    Write-Host ("  {0}: method_ids={1} ({2}% of {3}), class_defs={4}" -f $label, $header.MethodIds, $percent, $dexMethodIdLimit, $header.ClassDefs)
    if ($header.MethodIds -gt $dexMethodIdLimit) {
        $failures.Add("$label has $($header.MethodIds) method_ids, above the DEX format limit $dexMethodIdLimit.")
        return
    }
    if ($header.MethodIds -le $maxMethodIds) { return }
    if ($label -eq 'classes.dex') {
        $failures.Add("Primary dex $label has $($header.MethodIds) method_ids, above the $maxMethodIds budget (limit $dexMethodIdLimit).")
    } else {
        Write-Host ("  [WARN] {0} has {1} method_ids, above the {2} budget (limit {3}); minSdk 24 supports native multi-dex, R8 will split the next dex on demand. Not blocking." -f $label, $header.MethodIds, $maxMethodIds, $dexMethodIdLimit) -ForegroundColor Yellow
    }
}

if ($DexDirectory -ne '') {
    $dexDir = Resolve-RepoPath $DexDirectory
    if (-not (Test-Path -LiteralPath $dexDir -PathType Container)) {
        Write-Host "APK size audit failed: dex directory not found at $dexDir." -ForegroundColor Red
        exit 1
    }
    $dexFiles = @(Get-ChildItem -LiteralPath $dexDir -Filter 'classes*.dex' -File)
    if ($dexFiles.Count -eq 0) {
        Write-Host "APK size audit failed: no classes*.dex files in $dexDir." -ForegroundColor Red
        exit 1
    }
    Write-Host "Dex headroom audit ($dexDir):"
    foreach ($dexFile in $dexFiles) {
        $stream = [System.IO.File]::OpenRead($dexFile.FullName)
        try {
            Test-DexHeadroom $dexFile.Name (Read-DexHeader $stream $dexFile.Name)
        } finally {
            $stream.Dispose()
        }
    }
} else {
    $apk = Resolve-RepoPath $ApkPath
    if (-not (Test-Path -LiteralPath $apk)) {
        Write-Host "APK size audit failed: release APK not found at $apk. Build it with :app:assembleRelease first." -ForegroundColor Red
        exit 1
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $dexEntries = @($zip.Entries | Where-Object { $_.FullName -like 'classes*.dex' })
        if ($dexEntries.Count -eq 0) {
            $failures.Add('No classes*.dex entries found in the release APK.')
        }
        foreach ($entry in $dexEntries) {
            $stream = $entry.Open()
            try {
                Test-DexHeadroom $entry.FullName (Read-DexHeader $stream $entry.FullName)
            } finally {
                $stream.Dispose()
            }
        }
    } finally {
        $zip.Dispose()
    }
    $apkBytes = (Get-Item -LiteralPath $apk).Length
    Write-Host ("Release APK: {0} bytes ({1:N2} MB), budget {2} bytes ({3:N2} MB)." -f $apkBytes, ($apkBytes / 1MB), $maxApkBytes, ($maxApkBytes / 1MB))
    if ($apkBytes -gt $maxApkBytes) {
        $failures.Add("Release APK is $apkBytes bytes, above the $maxApkBytes byte budget.")
    }
}

if ($failures.Count -gt 0) {
    Write-Host ''
    Write-Host "APK size audit failed ($($failures.Count) item(s)):" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host "  [FAIL] $_" -ForegroundColor Red }
    exit 1
}

Write-Host 'APK size audit passed.'
