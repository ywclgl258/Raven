param(
    [switch]$Debug,
    [switch]$Android
)

$ErrorActionPreference = "Stop"

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$rustDir = Join-Path $repoRoot "rust"
$manifestPath = Join-Path $rustDir "Cargo.toml"
$pluginManifestPath = Join-Path $rustDir "plugins\sample-echo\Cargo.toml"

$profile = if ($Debug) { "debug" } else { "release" }
[string[]]$profileFlag = if ($Debug) { @() } else { @("--release") }

$wasmOutDir = Join-Path $repoRoot "shared\core-bridge\build\generated\wasm"
$desktopNativeDir = Join-Path $repoRoot "shared\core-bridge\build\native\desktop\win32-x86-64"
$uniffiOutDir = Join-Path $repoRoot "shared\core-bridge\build\generated\uniffi\kotlin"
$androidJniDir = Join-Path $repoRoot "shared\core-bridge\build\native\android\jniLibs"

New-Item -ItemType Directory -Force -Path $wasmOutDir, $desktopNativeDir, $uniffiOutDir | Out-Null

Write-Host "==> Building WASM plugin: sample-echo ($profile)..." -ForegroundColor Cyan
& cargo build --manifest-path $pluginManifestPath --target wasm32-wasip2 @profileFlag
if ($LASTEXITCODE -ne 0) { throw "Failed to build sample-echo WASM component" }

$wasmSrc = Join-Path $rustDir "plugins\sample-echo\target\wasm32-wasip2\$profile\sample_echo.wasm"
$wasmDst = Join-Path $wasmOutDir "sample_echo.wasm"
Copy-Item -Force $wasmSrc $wasmDst
$wasmSizeKb = [Math]::Round((Get-Item $wasmDst).Length / 1KB, 2)
Write-Host "    Copied sample_echo.wasm ($wasmSizeKb KB)" -ForegroundColor Green

Write-Host "==> Building Rust core library for Windows x64 ($profile)..." -ForegroundColor Cyan
& cargo build --manifest-path $manifestPath -p raven-ffi @profileFlag
if ($LASTEXITCODE -ne 0) { throw "Failed to build raven-ffi for Windows x64" }

$dllSrc = Join-Path $rustDir "target\$profile\raven_core.dll"
$dllDst = Join-Path $desktopNativeDir "raven_core.dll"
Copy-Item -Force $dllSrc $dllDst
$dllSizeMb = [Math]::Round((Get-Item $dllDst).Length / 1MB, 2)
Write-Host "    Copied raven_core.dll ($dllSizeMb MB)" -ForegroundColor Green

Write-Host "==> Generating UniFFI Kotlin bindings..." -ForegroundColor Cyan
Push-Location $rustDir
try {
    & cargo run --manifest-path $manifestPath -p uniffi-bindgen -- generate `
        --library $dllSrc `
        --language kotlin `
        --no-format `
        --out-dir $uniffiOutDir
    if ($LASTEXITCODE -ne 0) { throw "Failed to generate UniFFI Kotlin bindings" }
} finally {
    Pop-Location
}

if ($Android) {
    $sdkDir = $null
    $localProps = Join-Path $repoRoot "local.properties"
    if (Test-Path $localProps) {
        $sdkLine = Get-Content $localProps | Where-Object { $_ -match "^sdk\.dir=" } | Select-Object -First 1
        if ($sdkLine) {
            $sdkDir = ($sdkLine -replace "^sdk\.dir=", "").Replace("\:", ":").Replace("\\", "\").Trim()
        }
    }
    if (-not $sdkDir -or -not (Test-Path $sdkDir)) {
        $sdkDir = "D:\androidsdk"
    }

    $ndkRoot = Join-Path $sdkDir "ndk"
    $preferredNdk = Join-Path $ndkRoot "27.3.13750724"
    if (Test-Path $preferredNdk) {
        $env:ANDROID_NDK_HOME = $preferredNdk
    } elseif (Test-Path $ndkRoot) {
        $latestNdk = Get-ChildItem $ndkRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
        if (-not $latestNdk) { throw "No NDK found under $ndkRoot" }
        $env:ANDROID_NDK_HOME = $latestNdk.FullName
    } else {
        throw "Android NDK directory not found under $sdkDir"
    }

    Write-Host "==> Building Rust core for Android ABIs using NDK: $env:ANDROID_NDK_HOME" -ForegroundColor Cyan
    New-Item -ItemType Directory -Force -Path $androidJniDir | Out-Null
    Push-Location $rustDir
    try {
        & cargo ndk `
            -t arm64-v8a `
            -t armeabi-v7a `
            -t x86_64 `
            -o $androidJniDir `
            build -p raven-ffi @profileFlag
        if ($LASTEXITCODE -ne 0) { throw "Failed to build raven-ffi for Android ABIs" }
    } finally {
        Pop-Location
    }
    Write-Host "    Android .so libraries written to $androidJniDir" -ForegroundColor Green
}

Write-Host "==> Rust core build complete." -ForegroundColor Green
