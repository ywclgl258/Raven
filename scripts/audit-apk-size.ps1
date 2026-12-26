# Audits the release APK size budgets and DEX method-reference headroom.
#
# Usage:
#   pwsh -File .\scripts\audit-apk-size.ps1
#       Audits app/build/outputs/apk/release/app-release.apk: APK budgets + dex headroom.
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
# Total APK includes the full unsubsetted harmonyos_sans_sc.ttf required by its license.
$maxApkBytes = 32000000L
$maxNonFontApkBytes = 15500000L
$maxDexCompressedBytes = 8000000L
$maxTotalMethodIds = 75000L
$maxMethodIds = 64000L
$dexMethodIdLimit = 65536L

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
        MethodIds = [long][System.BitConverter]::ToUInt32($buffer, 88)
        ClassDefs = [long][System.BitConverter]::ToUInt32($buffer, 96)
    }
}

function Test-DexHeadroom([string] $label, $header) {
    if ($null -eq $header) { return 0L }
    $percent = [Math]::Round(100.0 * $header.MethodIds / $dexMethodIdLimit, 1)
    Write-Host ("  {0}: method_ids={1} ({2}% of {3}), class_defs={4}" -f $label, $header.MethodIds, $percent, $dexMethodIdLimit, $header.ClassDefs)
    if ($header.MethodIds -gt $dexMethodIdLimit) {
        $failures.Add("$label has $($header.MethodIds) method_ids, above the DEX format limit $dexMethodIdLimit.")
    } elseif ($header.MethodIds -gt $maxMethodIds) {
        if ($label -eq 'classes.dex') {
            $failures.Add("Primary dex $label has $($header.MethodIds) method_ids, above the $maxMethodIds budget (limit $dexMethodIdLimit).")
        } else {
            Write-Host ("  [WARN] {0} has {1} method_ids, above the {2} budget (limit {3}); minSdk 24 supports native multi-dex, R8 will split the next dex on demand. Not blocking." -f $label, $header.MethodIds, $maxMethodIds, $dexMethodIdLimit) -ForegroundColor Yellow
        }
    }
    return [long]$header.MethodIds
}

function Test-TotalMethodIds([long] $totalMethodIds, [int] $dexCount) {
    $percent = [Math]::Round(100.0 * $totalMethodIds / $maxTotalMethodIds, 1)
    Write-Host ("  Total DEX method_ids ({0} file(s)): {1} ({2}% of {3} budget)" -f $dexCount, $totalMethodIds, $percent, $maxTotalMethodIds)
    if ($totalMethodIds -gt $maxTotalMethodIds) {
        $failures.Add("Total DEX method_ids is $totalMethodIds across $dexCount file(s), above the $maxTotalMethodIds budget.")
    }
}

$totalMethodIds = 0L

if ($DexDirectory -ne '') {
    $dexDir = Resolve-RepoPath $DexDirectory
    if (-not (Test-Path -LiteralPath $dexDir -PathType Container)) {
        Write-Host "APK size audit failed: dex directory not found at $dexDir." -ForegroundColor Red
        exit 1
    }
    $dexFiles = @(Get-ChildItem -LiteralPath $dexDir -Filter 'classes*.dex' -File | Sort-Object Name)
    if ($dexFiles.Count -eq 0) {
        Write-Host "APK size audit failed: no classes*.dex files in $dexDir." -ForegroundColor Red
        exit 1
    }
    Write-Host "Dex headroom audit ($dexDir):"
    foreach ($dexFile in $dexFiles) {
        $stream = [System.IO.File]::OpenRead($dexFile.FullName)
        try {
            $totalMethodIds += Test-DexHeadroom $dexFile.Name (Read-DexHeader $stream $dexFile.Name)
        } finally {
            $stream.Dispose()
        }
    }
    Test-TotalMethodIds $totalMethodIds $dexFiles.Count
} else {
    $apk = Resolve-RepoPath $ApkPath
    if (-not (Test-Path -LiteralPath $apk)) {
        Write-Host "APK size audit failed: release APK not found at $apk. Build it with :app:assembleRelease first." -ForegroundColor Red
        exit 1
    }
    $ttfBytes = 0L
    $dexCompressedBytes = 0L
    $soBytes = 0L
    $otherBytes = 0L
    $dexCount = 0

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $dexEntries = @($zip.Entries | Where-Object { $_.FullName -like 'classes*.dex' } | Sort-Object FullName)
        $dexCount = $dexEntries.Count
        if ($dexCount -eq 0) {
            $failures.Add('No classes*.dex entries found in the release APK.')
        }
        Write-Host "Release APK audit ($apk):"
        foreach ($entry in $dexEntries) {
            $dexCompressedBytes += [long]$entry.CompressedLength
            $stream = $entry.Open()
            try {
                $totalMethodIds += Test-DexHeadroom $entry.FullName (Read-DexHeader $stream $entry.FullName)
            } finally {
                $stream.Dispose()
            }
        }
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -match '\.ttf$') {
                $ttfBytes += [long]$entry.CompressedLength
            } elseif ($entry.FullName -like 'classes*.dex') {
                # Already accumulated above.
            } elseif ($entry.FullName -match '^lib/.*\.so$') {
                $soBytes += [long]$entry.CompressedLength
            } else {
                $otherBytes += [long]$entry.CompressedLength
            }
        }
    } finally {
        $zip.Dispose()
    }

    if ($dexCount -gt 0) {
        Test-TotalMethodIds $totalMethodIds $dexCount
    }

    $apkBytes = [long](Get-Item -LiteralPath $apk).Length
    $nonFontBytes = $apkBytes - $ttfBytes
    $zipOverheadBytes = $apkBytes - ($ttfBytes + $dexCompressedBytes + $soBytes + $otherBytes)

    Write-Host "  APK breakdown (compressed bytes):"
    Write-Host ("    *.ttf:        {0,12:N0} B ({1:N2} MB)" -f $ttfBytes, ($ttfBytes / 1MB))
    Write-Host ("    classes*.dex: {0,12:N0} B ({1:N2} MB), budget {2:N0} B ({3:N2} MB)" -f $dexCompressedBytes, ($dexCompressedBytes / 1MB), $maxDexCompressedBytes, ($maxDexCompressedBytes / 1MB))
    Write-Host ("    lib/*.so:     {0,12:N0} B ({1:N2} MB)" -f $soBytes, ($soBytes / 1MB))
    Write-Host ("    other:        {0,12:N0} B ({1:N2} MB)" -f $otherBytes, ($otherBytes / 1MB))
    Write-Host ("    zip overhead: {0,12:N0} B ({1:N2} MB)" -f $zipOverheadBytes, ($zipOverheadBytes / 1MB))
    Write-Host ("  Release APK total: {0:N0} B ({1:N2} MB), budget {2:N0} B ({3:N2} MB)." -f $apkBytes, ($apkBytes / 1MB), $maxApkBytes, ($maxApkBytes / 1MB))
    Write-Host ("  Non-font payload:  {0:N0} B ({1:N2} MB), budget {2:N0} B ({3:N2} MB)." -f $nonFontBytes, ($nonFontBytes / 1MB), $maxNonFontApkBytes, ($maxNonFontApkBytes / 1MB))

    if ($dexCompressedBytes -gt $maxDexCompressedBytes) {
        $failures.Add("Total compressed DEX size is $dexCompressedBytes bytes, above the $maxDexCompressedBytes byte budget.")
    }
    if ($apkBytes -gt $maxApkBytes) {
        $failures.Add("Release APK is $apkBytes bytes, above the $maxApkBytes byte budget.")
    }
    if ($nonFontBytes -gt $maxNonFontApkBytes) {
        $failures.Add("Non-font APK payload (APK minus *.ttf) is $nonFontBytes bytes, above the $maxNonFontApkBytes byte budget.")
    }
}

if ($failures.Count -gt 0) {
    Write-Host ''
    Write-Host "APK size audit failed ($($failures.Count) item(s)):" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host "  [FAIL] $_" -ForegroundColor Red }
    exit 1
}

Write-Host 'APK size audit passed.'
