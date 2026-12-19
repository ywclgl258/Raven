param(
    [switch]$BuildMissing
)

$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$siteModelsPath = Join-Path $repoRoot "core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt"
$siteManifestPath = Join-Path $repoRoot "core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt"
$outDir = Join-Path $repoRoot "shared/core-bridge/build/generated/wasm-plugins/v2-plugins"

function Get-CrateDirForSiteId([string]$siteId) {
    switch ($siteId) {
        "4khd" { return "fourkhd" }
        "4kup" { return "fourkup" }
        "javguru" { return "jav_guru" }
        default { return $siteId }
    }
}

$siteModelsSrc = Get-Content -Raw -Encoding UTF8 -LiteralPath $siteModelsPath
$enumToId = @{}
foreach ($m in [regex]::Matches($siteModelsSrc, 'val\s+([A-Z0-9_]+)\s*=\s*SiteId\(\s*"([^"]+)"\s*\)')) {
    $enumToId[$m.Groups[1].Value] = $m.Groups[2].Value
}

$manifestSrc = Get-Content -Raw -Encoding UTF8 -LiteralPath $siteManifestPath
$siteIds = [System.Collections.Generic.List[string]]::new()
foreach ($m in [regex]::Matches($manifestSrc, 'entry\(\s*SiteId\.([A-Z0-9_]+)\s*,\s*SiteGroup\.[A-Z_]+')) {
    $enumName = $m.Groups[1].Value
    if (-not $enumToId.ContainsKey($enumName)) {
        throw "SiteId.$enumName missing from SiteModels.kt"
    }
    $siteIds.Add($enumToId[$enumName])
}

if ($siteIds.Count -ne 40) {
    throw "Expected 40 live sites from SiteManifest.kt, found $($siteIds.Count)"
}

New-Item -ItemType Directory -Force -Path $outDir | Out-Null
Get-ChildItem -LiteralPath $outDir -Filter "*.wasm" -File | Remove-Item -Force

$shaLines = [System.Collections.Generic.List[string]]::new()
$totalBytes = [int64]0

foreach ($siteId in ($siteIds | Sort-Object)) {
    $crateName = Get-CrateDirForSiteId $siteId
    $fileName = "$crateName.wasm"
    $candidates = @(
        (Join-Path $repoRoot "rust/plugins/$crateName/target/wasm32-wasip2/release/$fileName"),
        (Join-Path $repoRoot "rust/target/wasm-wp42/wasm32-wasip2/release/$fileName"),
        (Join-Path $repoRoot "rust/target/wasm-wp43/wasm32-wasip2/release/$fileName"),
        (Join-Path $repoRoot "rust/target/wasm-wp44/wasm32-wasip2/release/$fileName"),
        (Join-Path $repoRoot "rust/target/wasm-canary/wasm32-wasip2/release/$fileName")
    )
    $src = $candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
    if (-not $src) {
        if (-not $BuildMissing) {
            throw "Missing built WASM plugin for '$siteId' ($crateName). Re-run with -BuildMissing."
        }
        $manifest = Join-Path $repoRoot "rust/plugins/$crateName/Cargo.toml"
        $targetDir = Join-Path $repoRoot "rust/target/wasm-canary"
        Write-Host "==> Building missing WASM plugin: $siteId ($crateName)..." -ForegroundColor Cyan
        & cargo build --manifest-path $manifest --target wasm32-wasip2 --release --target-dir $targetDir
        if ($LASTEXITCODE -ne 0) { throw "cargo build failed for plugin $crateName" }
        $src = Join-Path $targetDir "wasm32-wasip2/release/$fileName"
    }

    $dst = Join-Path $outDir "$siteId.wasm"
    Copy-Item -Force -LiteralPath $src -Destination $dst
    $len = (Get-Item -LiteralPath $dst).Length
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $dst).Hash.ToLowerInvariant()
    $totalBytes += $len
    $shaLines.Add("$hash  $siteId.wasm  $len")
}

$manifestOut = Join-Path $outDir "manifest.sha256"
[System.IO.File]::WriteAllLines($manifestOut, $shaLines, [System.Text.UTF8Encoding]::new($false))

$stagedCount = (Get-ChildItem -LiteralPath $outDir -Filter "*.wasm" -File).Count
if ($stagedCount -ne 40) {
    throw "Expected 40 staged .wasm files, found $stagedCount"
}
$totalMb = [Math]::Round($totalBytes / 1MB, 2)
Write-Host "Staged $stagedCount/40 WASM plugins into $outDir ($totalMb MB total)." -ForegroundColor Green
