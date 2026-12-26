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

    Invoke-Step "Rust Unit & WASM Tests" {
        & cargo test --manifest-path rust/Cargo.toml
        if ($LASTEXITCODE -ne 0) { throw "cargo test failed with exit code $LASTEXITCODE" }
    }

    if (Get-Command python -ErrorAction SilentlyContinue) {
        Invoke-Step "Windows Update Server Tests" {
            & python -m unittest discover -s deploy/update-server/tests -p "test_publish_windows.py" -v
            if ($LASTEXITCODE -ne 0) { throw "test_publish_windows.py failed with exit code $LASTEXITCODE" }
        }
    }

    Invoke-Step "KMP/CMP Compile & Contract/Bridge Tests" {
        & .\gradlew.bat "-Praven.v2=true" `
            :shared:designsystem:desktopTest `
            :shared:designsystem:compileKotlinDesktop `
            :shared:designsystem:compileAndroidMain `
            :shared:core-bridge:desktopTest `
            :shared:core-bridge:compileKotlinDesktop `
            :shared:core-bridge:compileAndroidMain `
            :shared:feature-browse:desktopTest `
            :shared:feature-browse:compileKotlinDesktop `
            :shared:feature-browse:compileAndroidMain `
            :shared:feature-reader:desktopTest `
            :shared:feature-reader:compileKotlinDesktop `
            :shared:feature-reader:compileAndroidMain `
            :shared:feature-library:desktopTest `
            :shared:feature-library:compileKotlinDesktop `
            :shared:feature-library:compileAndroidMain `
            :shared:feature-player:desktopTest `
            :shared:feature-player:compileKotlinDesktop `
            :shared:feature-player:compileAndroidMain `
            :shared:feature-settings:desktopTest `
            :shared:feature-settings:compileKotlinDesktop `
            :shared:feature-settings:compileAndroidMain `
            :shared:ui-shell:compileKotlinDesktop `
            :shared:ui-shell:compileAndroidMain `
            :apps:windowsApp:compileKotlin `
            :apps:windowsApp:test `
            --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Gradle v2 check failed with exit code $LASTEXITCODE" }
    }

    if ($Full) {
        Invoke-Step "Android v2 Bridge, App Compile & Baseline Profile" {
            & .\gradlew.bat "-Praven.v2=true" `
                :core:media:testDebugUnitTest --tests "com.raven.app.core.media.playback.LegacyMedia3OfflineBridgeTest" `
                :app:compileDebugKotlin `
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
    $artifactPaths = @(
        "shared/core-bridge/build/generated/wasm/sample_echo.wasm",
        "shared/core-bridge/build/native/desktop/win32-x86-64/raven_core.dll",
        "shared/core-bridge/build/native/android/jniLibs/arm64-v8a/libraven_core.so",
        "shared/core-bridge/build/native/android/jniLibs/armeabi-v7a/libraven_core.so",
        "shared/core-bridge/build/native/android/jniLibs/x86_64/libraven_core.so"
    )
    $rows = foreach ($rel in $artifactPaths) {
        $fullPath = Join-Path $repoRoot $rel
        if (Test-Path $fullPath) {
            $item = Get-Item $fullPath
            [pscustomobject]@{
                Artifact = $rel
                SizeMB   = [Math]::Round($item.Length / 1MB, 2)
                SizeKB   = [Math]::Round($item.Length / 1KB, 2)
            }
        }
    }
    if ($rows) { $rows | Format-Table -AutoSize }
} finally {
    Pop-Location
}
