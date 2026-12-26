# Raven v2 Windows x64 packaging script (portable ZIP and/or MSI).
param(
    [switch]$SkipRustBuild,
    [string]$MpvDll,
    [ValidateSet("Zip", "Msi", "All")]
    [string]$Format = "Zip",
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$dllPath = Join-Path $repoRoot "shared/core-bridge/build/native/desktop/win32-x86-64/raven_core.dll"

Push-Location $repoRoot
try {
    if (-not $SkipRustBuild -and -not $DryRun) {
        & (Join-Path $PSScriptRoot "build-rust-core.ps1")
        if ($LASTEXITCODE -ne 0) { throw "build-rust-core.ps1 failed ($LASTEXITCODE)" }
    }

    if (-not (Test-Path $dllPath)) {
        if ($DryRun) {
            Write-Host "[DRY-RUN] raven_core.dll not yet built at $dllPath" -ForegroundColor Yellow
        } else {
            throw "Missing raven_core.dll at $dllPath (run build-rust-core.ps1 first)"
        }
    } else {
        $sizeMb = [Math]::Round((Get-Item $dllPath).Length / 1MB, 2)
        Write-Host "Found raven_core.dll ($sizeMb MB)" -ForegroundColor Green
    }

    $gradleArgs = @("-Praven.v2=true", ":apps:windowsApp:stageDesktopNativeResources")
    if ($MpvDll) {
        if (-not (Test-Path $MpvDll)) { throw "Specified -MpvDll not found: $MpvDll" }
        $gradleArgs += "-Praven.mpvDll=$MpvDll"
        Write-Host "Will bundle mpv-2.dll from $MpvDll" -ForegroundColor Green
    } else {
        Write-Host "mpv-2.dll not supplied (runtime will use PATH or HeadlessMpvBackend fallback)" -ForegroundColor Yellow
    }

    if ($Format -eq "Zip" -or $Format -eq "All") {
        $gradleArgs += ":apps:windowsApp:packagePortableZip"
    }
    if ($Format -eq "Msi" -or $Format -eq "All") {
        $gradleArgs += ":apps:windowsApp:packageMsi"
    }
    $gradleArgs += "--no-daemon"

    if ($DryRun) {
        Write-Host "[DRY-RUN] Would run: .\gradlew.bat $($gradleArgs -join ' ')" -ForegroundColor Cyan
        exit 0
    }

    & .\gradlew.bat @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "Gradle Windows packaging failed ($LASTEXITCODE)" }

    $outputs = @(
        "apps/windowsApp/build/compose/binaries/main/zip/Raven-windows-x64-portable.zip",
        "apps/windowsApp/build/compose/binaries/main/msi"
    )
    foreach ($rel in $outputs) {
        $full = Join-Path $repoRoot $rel
        if (Test-Path $full -PathType Leaf) {
            $hash = (Get-FileHash -Algorithm SHA256 $full).Hash.ToLower()
            $sizeMb = [Math]::Round((Get-Item $full).Length / 1MB, 2)
            Write-Host "Artifact: $rel ($sizeMb MB) sha256=$hash" -ForegroundColor Green
        } elseif (Test-Path $full -PathType Container) {
            Get-ChildItem $full -Filter "*.msi" | ForEach-Object {
                $hash = (Get-FileHash -Algorithm SHA256 $_.FullName).Hash.ToLower()
                $sizeMb = [Math]::Round($_.Length / 1MB, 2)
                Write-Host "Artifact: $($_.Name) ($sizeMb MB) sha256=$hash" -ForegroundColor Green
            }
        }
    }
} finally {
    Pop-Location
}
