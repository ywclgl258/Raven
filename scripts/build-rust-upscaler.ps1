param(
    [string]$NdkHome = $env:ANDROID_NDK_HOME
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$env:PATH = "$env:USERPROFILE\.cargo\bin;$env:PATH"

if ([string]::IsNullOrWhiteSpace($NdkHome)) {
    $sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'D:\androidsdk' }
    $ndkRoot = Join-Path $sdkRoot 'ndk'
    if (Test-Path $ndkRoot) {
        $NdkHome = Get-ChildItem -Path $ndkRoot -Directory |
            Sort-Object Name -Descending |
            Select-Object -First 1 -ExpandProperty FullName
    }
}

if ([string]::IsNullOrWhiteSpace($NdkHome) -or !(Test-Path (Join-Path $NdkHome 'source.properties'))) {
    throw "Android NDK not found. Set ANDROID_NDK_HOME or install under D:\androidsdk\ndk."
}

$env:ANDROID_NDK_HOME = $NdkHome
$crateDir = Join-Path $root 'native\raven-upscaler'
$jniOut = Join-Path $root 'core\media\src\main\jniLibs'

Write-Host "Using NDK: $NdkHome"
Push-Location $crateDir
try {
    cargo ndk `
        -t arm64-v8a `
        -t armeabi-v7a `
        -t x86_64 `
        -o $jniOut `
        build --release
} finally {
    Pop-Location
}

if ($LASTEXITCODE -ne 0) {
    throw "cargo ndk build failed with exit code $LASTEXITCODE"
}

foreach ($abi in @('arm64-v8a', 'armeabi-v7a', 'x86_64')) {
    $so = Join-Path $jniOut "$abi\libraven_upscaler.so"
    if (!(Test-Path $so) -or ((Get-Item $so).Length -eq 0)) {
        throw "Missing or empty native library: $so"
    }
    Write-Host "Built $so ($([Math]::Round((Get-Item $so).Length / 1KB, 1)) KB)"
}
