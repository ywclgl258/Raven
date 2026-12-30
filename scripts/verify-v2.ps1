param(
    [switch]$Full,
    [switch]$SkipRustBuild,
    [switch]$DebugRust
)

$ErrorActionPreference = "Stop"

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$swTotal = [System.Diagnostics.Stopwatch]::StartNew()
$results = [System.Collections.Generic.List[object]]::new()

function Invoke-Step {
    param(
        [string]$Name,
        [scriptblock]$Action
    )
    Write-Host "`n=== [$Name] ===" -ForegroundColor Cyan
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    & $Action
    $sw.Stop()
    $secs = [Math]::Round($sw.Elapsed.TotalSeconds, 1)
    Write-Host "--- [$Name] PASS (${secs}s) ---" -ForegroundColor Green
    $results.Add([pscustomobject]@{ Step = $Name; Status = "PASS"; Seconds = $secs })
}

Push-Location $repoRoot
try {
    Invoke-Step "Static Redlines (check-redlines.ps1)" {
        $global:LASTEXITCODE = 0
        & (Join-Path $PSScriptRoot "check-redlines.ps1")
        if (-not $? -or $LASTEXITCODE -ne 0) { throw "check-redlines.ps1 failed (exit code: $LASTEXITCODE)" }
    }

    if (-not $SkipRustBuild) {
        Invoke-Step "Rust Build (build-rust-core.ps1)" {
            $buildScript = Join-Path $PSScriptRoot "build-rust-core.ps1"
            $params = @{}
            if ($Full) { $params["Android"] = $true }
            if ($DebugRust) { $params["Debug"] = $true }
            $global:LASTEXITCODE = 0
            & $buildScript @params
            if (-not $? -or $LASTEXITCODE -ne 0) { throw "build-rust-core.ps1 failed (exit code: $LASTEXITCODE)" }
        }
    }

    Invoke-Step "Stage live WASM plugins" {
        & (Join-Path $PSScriptRoot "stage-wasm-plugins.ps1") -BuildMissing
    }

    $artifactPaths = @(
        "shared/core-bridge/build/generated/wasm/sample_echo.wasm"
        "shared/core-bridge/build/generated/wasm-plugins/v2-plugins/manifest.sha256"
        "shared/core-bridge/build/generated/uniffi/kotlin/uniffi/raven_core/raven_core.kt"
        "shared/core-bridge/build/native/desktop/win32-x86-64/raven_core.dll"
        if ($Full) {
            foreach ($abi in "arm64-v8a", "armeabi-v7a", "x86_64") {
                "shared/core-bridge/build/native/androidCore/jniLibs/$abi/libraven_core.so"
            }
        }
    )
    foreach ($rel in $artifactPaths) {
        $file = Get-Item -LiteralPath (Join-Path $repoRoot $rel)
        if ($file.PSIsContainer -or $file.Length -eq 0) { throw "Invalid required v2 artifact: $rel" }
    }
    $bindings = "shared/core-bridge/build/generated/uniffi/kotlin/uniffi/raven_core/raven_core.kt"
    if (Select-String -LiteralPath $bindings -SimpleMatch "Reference.reachabilityFence(" -Quiet) {
        throw "UniFFI bindings require Android API 28. Regenerate with raven-ffi/uniffi.toml for minSdk 24."
    }

    Invoke-Step "Rust Unit & WASM Tests" {
        & cargo test --locked --manifest-path rust/Cargo.toml
        if ($LASTEXITCODE -ne 0) { throw "cargo test failed with exit code $LASTEXITCODE" }
    }

    Invoke-Step "Android Rust bridge and site manifest" {
        & .\gradlew.bat `
            :core:model:test --tests "com.raven.app.core.model.SiteManifestTest" `
            :shared:core-bridge:compileAndroidMain `
            --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Gradle v2 check failed with exit code $LASTEXITCODE" }
    }

    if ($Full) {
        Invoke-Step "Android v2 Bridge, App Compile & Baseline Profile" {
            & .\gradlew.bat `
                :core:media:testDebugUnitTest --tests "com.raven.app.core.media.playback.LegacyMedia3OfflineBridgeTest" `
                :app:compileDebugKotlin `
                :app:compileDebugAndroidTestKotlin `
                :app:testDebugUnitTest --tests "com.raven.app.v2.*" --tests "com.raven.app.AppDiGraphTest" `
                :feature:widget:compileDebugKotlin `
                :app:verifyBaselineProfile `
                --no-daemon
            if ($LASTEXITCODE -ne 0) { throw "Android v2 verification failed with exit code $LASTEXITCODE" }
        }
    }

    $swTotal.Stop()
    $totalSecs = [Math]::Round($swTotal.Elapsed.TotalSeconds, 1)
    Write-Host "`n=== SUMMARY (${totalSecs}s) ===" -ForegroundColor Cyan
    $results | Format-Table -AutoSize

    Write-Host "=== ARTIFACT SIZES ===" -ForegroundColor Cyan
    $rows = foreach ($rel in $artifactPaths) {
        $item = Get-Item -LiteralPath (Join-Path $repoRoot $rel)
        [pscustomobject]@{
            Artifact = $rel
            SizeMB   = [Math]::Round($item.Length / 1MB, 2)
            SizeKB   = [Math]::Round($item.Length / 1KB, 2)
        }
    }
    if ($rows) { $rows | Format-Table -AutoSize }
} finally {
    Pop-Location
}
