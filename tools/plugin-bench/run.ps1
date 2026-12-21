# Run one previously built DEX and ARM64 library in a disposable shell process.
param([string]$Jar = "$PSScriptRoot/build/bench.jar", [ValidateRange(1, 100)][int]$Runs = 3)

$ErrorActionPreference = 'Stop'
function Invoke-BenchAdb {
    & adb @args
    if ($LASTEXITCODE -ne 0) { throw "adb failed ($LASTEXITCODE)" }
}

$apk = "$PSScriptRoot/../../app/build/outputs/apk/debug/app-debug.apk"
$so = "$PSScriptRoot/build/libraven_parsers.so"
$base = "$PSScriptRoot/build/debug-base.dex"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($apk)
try {
    $entry = $zip.GetEntry('lib/arm64-v8a/libraven_parsers.so')
    if (!$entry) { throw 'Rebuild the Debug APK with -Praven.rustPlugins=true' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $so, $true)
    $dex = $zip.GetEntry('assets/rust-sites/classes.dex')
    $pin = $zip.GetEntry('assets/rust-sites/sha256.txt')
    if (!$dex -or !$pin) { throw 'Debug APK missing the matching site base' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($dex, $base, $true)
    $reader = [IO.StreamReader]::new($pin.Open())
    try { $expected = $reader.ReadToEnd().Trim() } finally { $reader.Dispose() }
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $base).Hash -ne $expected) {
        throw 'Debug site base digest mismatch'
    }
} finally {
    $zip.Dispose()
}
if ((Invoke-BenchAdb shell getprop ro.product.cpu.abi).Trim() -ne 'arm64-v8a') {
    throw 'Select an ARM64 device via ANDROID_SERIAL.'
}
$dir = '/data/local/tmp/raven-bench-' + [guid]::NewGuid().ToString('N')
Invoke-BenchAdb shell mkdir -m 700 $dir
try {
    Invoke-BenchAdb push $Jar "$dir/bench.jar" | Out-Null
    Invoke-BenchAdb shell chmod 400 "$dir/bench.jar"
    $launch = "CLASSPATH=$dir/bench.jar app_process -Djava.library.path=$dir /system/bin bench.ParserBench"
    if ((Invoke-BenchAdb shell "$launch fallback") -notcontains 'fallback-ok') { throw 'Fallback check failed' }
    Invoke-BenchAdb push $so "$dir/libraven_parsers.so" | Out-Null
    Invoke-BenchAdb shell chmod 400 "$dir/libraven_parsers.so"
    Invoke-BenchAdb push $apk "$dir/host.apk" | Out-Null
    Invoke-BenchAdb push $base "$dir/base.dex" | Out-Null
    Invoke-BenchAdb shell chmod 400 "$dir/host.apk" "$dir/base.dex"
    $smoke = Invoke-BenchAdb shell "CLASSPATH=$dir/bench.jar app_process /system/bin bench.HostSmokeKt $dir"
    if ($smoke -notcontains 'host-ok') { throw 'APK and site DEX integration check failed' }
    Write-Host 'Host APK, active registry and five plugin modules passed'
    $samples = @{}
    for ($run = 1; $run -le $Runs; $run++) {
        $lines = Invoke-BenchAdb shell $launch
        $rows = @($lines | Where-Object { $_ -match '^[a-z]+-[0-9]+,[0-9]+,(kotlin|rust-jni),' })
        if ($lines -notcontains 'bench-ok' -or !$rows.Count) { throw 'Incomplete benchmark output' }
        foreach ($pair in ($rows | Group-Object { $_.Split(',')[0] })) {
            if ($pair.Count -ne 2 -or ($pair.Group -match ',kotlin,').Count -ne 1) {
                throw "Missing comparison for $($pair.Name)"
            }
        }
        $csv = [IO.Path]::ChangeExtension($Jar, "$run.csv")
        $rows | Set-Content -LiteralPath $csv -Encoding ascii
        foreach ($row in $rows) {
            $case, $bytes, $language, $ns = $row.Split(',')
            $sorted = @($ns | ForEach-Object { [long]$_ } | Sort-Object)
            if ($sorted.Count -ne 60) { throw "Incomplete samples for $case" }
            $key = "$case,$language"
            if (!$samples.ContainsKey($key)) { $samples[$key] = @() }
            $samples[$key] += $sorted
            $p50 = $sorted[[math]::Ceiling($sorted.Count * 0.50) - 1]
            $p95 = $sorted[[math]::Ceiling($sorted.Count * 0.95) - 1]
            '{0} {1,-15} {2,-8} p50={3,8:F3} p95={4,8:F3} ms' -f $run, $case, $language, ($p50/1e6), ($p95/1e6)
        }
    }
    $summary = foreach ($key in $samples.Keys | Sort-Object) {
        $case, $language = $key.Split(',')
        $values = @($samples[$key] | Sort-Object)
        if ($values.Count -ne $Runs * 60) { throw "Incomplete runs for $key" }
        [PSCustomObject]@{
            case = $case
            impl = $language
            samples = $values.Count
            p50ms = $values[[math]::Ceiling($values.Count * 0.50) - 1] / 1e6
            p95ms = $values[[math]::Ceiling($values.Count * 0.95) - 1] / 1e6
        }
    }
    $summary | ConvertTo-Csv | Set-Content -Encoding ascii -LiteralPath ([IO.Path]::ChangeExtension($Jar, 'summary.csv'))
} finally {
    Invoke-BenchAdb shell rm -f "$dir/bench.jar" "$dir/libraven_parsers.so" "$dir/host.apk" "$dir/base.dex"
    Invoke-BenchAdb shell rmdir $dir
}
