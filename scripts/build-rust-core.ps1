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
$androidJniDir = Join-Path $repoRoot "shared\core-bridge\build\native\androidCore\jniLibs"

New-Item -ItemType Directory -Force -Path $wasmOutDir, $desktopNativeDir, $uniffiOutDir | Out-Null

# Match staged plugins and the host's size limit even when building a debug host.
Write-Host "==> Building WASM test fixture: sample-echo (release)..." -ForegroundColor Cyan
& cargo build --locked --manifest-path $pluginManifestPath --target wasm32-wasip2 --release
if ($LASTEXITCODE -ne 0) { throw "Failed to build sample-echo WASM component" }

$wasmSrc = Join-Path $rustDir "plugins\sample-echo\target\wasm32-wasip2\release\sample_echo.wasm"
$wasmDst = Join-Path $wasmOutDir "sample_echo.wasm"
Copy-Item -Force $wasmSrc $wasmDst
$wasmSizeKb = [Math]::Round((Get-Item $wasmDst).Length / 1KB, 2)
Write-Host "    Copied sample_echo.wasm ($wasmSizeKb KB)" -ForegroundColor Green

Write-Host "==> Building Rust core library for Windows x64 ($profile)..." -ForegroundColor Cyan
& cargo build --locked --manifest-path $manifestPath -p raven-ffi @profileFlag
if ($LASTEXITCODE -ne 0) { throw "Failed to build raven-ffi for Windows x64" }

$dllSrc = Join-Path $rustDir "target\$profile\raven_core.dll"
$dllDst = Join-Path $desktopNativeDir "raven_core.dll"
Copy-Item -Force $dllSrc $dllDst
$dllSizeMb = [Math]::Round((Get-Item $dllDst).Length / 1MB, 2)
Write-Host "    Copied raven_core.dll ($dllSizeMb MB)" -ForegroundColor Green

Write-Host "==> Generating UniFFI Kotlin bindings..." -ForegroundColor Cyan
Push-Location $rustDir
try {
    & cargo run --locked --manifest-path $manifestPath -p uniffi-bindgen -- generate `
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
    $sdkDir = @($sdkDir, $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT) |
        Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Container) } |
        Select-Object -First 1
    if (-not $sdkDir) { throw "Set sdk.dir in local.properties or ANDROID_HOME to the Android SDK." }
    $versions = Get-Content -Raw -LiteralPath (Join-Path $repoRoot "gradle/libs.versions.toml")
    if ($versions -cnotmatch '(?m)^\s*rustNdk\s*=\s*"([0-9.]+)"') { throw "Missing rustNdk version" }
    $ndk = Join-Path $sdkDir "ndk/$($Matches[1])"
    if (-not (Test-Path -LiteralPath (Join-Path $ndk "source.properties"))) { throw "Missing required NDK: $ndk" }
    $oldNdkHome = $env:ANDROID_NDK_HOME
    $oldNdkRoot = $env:ANDROID_NDK_ROOT

    Write-Host "==> Building Rust core for Android ABIs using NDK: $ndk" -ForegroundColor Cyan
    New-Item -ItemType Directory -Force -Path $androidJniDir | Out-Null
    Push-Location $rustDir
    try {
        $env:ANDROID_NDK_HOME = $ndk
        $env:ANDROID_NDK_ROOT = $ndk
        $cargoOutput = Join-Path (Split-Path -Parent $androidJniDir) "cargo"
        & cargo ndk `
            --platform 24 `
            -t arm64-v8a `
            -t armeabi-v7a `
            -t x86_64 `
            -o $cargoOutput `
            build --locked -p raven-ffi @profileFlag
        if ($LASTEXITCODE -ne 0) { throw "Failed to build raven-ffi for Android ABIs" }
        foreach ($abi in @("arm64-v8a", "armeabi-v7a", "x86_64")) {
            $destination = Join-Path $androidJniDir $abi
            New-Item -ItemType Directory -Path $destination -Force | Out-Null
            Copy-Item -LiteralPath (Join-Path $cargoOutput "$abi\libraven_core.so") -Destination $destination -Force
        }
    } finally {
        $env:ANDROID_NDK_HOME = $oldNdkHome
        $env:ANDROID_NDK_ROOT = $oldNdkRoot
        Pop-Location
    }
    Write-Host "    Android .so libraries written to $androidJniDir" -ForegroundColor Green
}

Write-Host "==> Rust core build complete." -ForegroundColor Green
