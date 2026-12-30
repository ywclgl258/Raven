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
$groups = [ordered]@{}
foreach ($m in [regex]::Matches($manifestSrc, '(?m)^\s*entry\(\s*SiteId\.([A-Z0-9_]+)\s*,\s*SiteGroup\.([A-Z_]+)')) {
    $enumName = $m.Groups[1].Value
    if (-not $enumToId.ContainsKey($enumName)) {
        throw "SiteId.$enumName missing from SiteModels.kt"
    }
    $id = $enumToId[$enumName]
    if ($id -cnotmatch '^[a-z0-9_]+$' -or $groups.Contains($id)) {
        throw "Invalid or duplicate site ID in SiteManifest.kt: $id"
    }
    $groups[$id] = $m.Groups[2].Value
}

$baseIndexPath = Join-Path $repoRoot "app/src/main/assets/site-base-index.json"
$baseIndex = Get-Content -Raw -Encoding UTF8 -LiteralPath $baseIndexPath | ConvertFrom-Json
$active = @($baseIndex.entries | Where-Object status -CEQ 'active' | Select-Object -ExpandProperty id)
if (!$groups.Count -or ($baseIndex.entries.id | Group-Object | Where-Object Count -gt 1) -or
    (Compare-Object -CaseSensitive -ReferenceObject $active -DifferenceObject @($groups.Keys))) {
    throw "SiteManifest.kt must match the unique active IDs of site-base-index.json"
}

$targetDir = Join-Path $repoRoot "rust/target/wasm-canary"
$sources = [ordered]@{}
$shaLines = [System.Collections.Generic.List[string]]::new()
$totalBytes = [int64]0

foreach ($siteId in $groups.Keys) {
    $crateName = Get-CrateDirForSiteId $siteId
    $fileName = "$crateName.wasm"
    $src = Join-Path $targetDir "wasm32-wasip2/release/$fileName"
    if ($BuildMissing) {
        # Let Cargo validate freshness, including shared-kit and WIT changes.
        $manifest = Join-Path $repoRoot "rust/plugins/$crateName/Cargo.toml"
        & cargo build --locked --manifest-path $manifest --target wasm32-wasip2 --release --target-dir $targetDir
        if ($LASTEXITCODE -ne 0) { throw "cargo build failed for plugin $crateName" }
    }
    if (-not (Test-Path -LiteralPath $src -PathType Leaf)) {
        throw "Missing WASM plugin '$siteId' at $src. Re-run with -BuildMissing."
    }
    $sources[$siteId] = $src
}

New-Item -ItemType Directory -Force -Path $outDir | Out-Null
foreach ($siteId in $groups.Keys) {
    $src = $sources[$siteId]
    $dst = Join-Path $outDir "$siteId.wasm"
    Copy-Item -Force -LiteralPath $src -Destination $dst
    $len = (Get-Item -LiteralPath $dst).Length
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $dst).Hash.ToLowerInvariant()
    $totalBytes += $len
    $shaLines.Add("$hash  $siteId.wasm  $len  $($groups[$siteId])")
}

$manifestOut = Join-Path $outDir "manifest.sha256"
[System.IO.File]::WriteAllLines($manifestOut, $shaLines, [System.Text.UTF8Encoding]::new($false))

$staged = @(Get-ChildItem -LiteralPath $outDir -Filter "*.wasm" -File | Select-Object -ExpandProperty BaseName)
if (Compare-Object -CaseSensitive -ReferenceObject @($groups.Keys) -DifferenceObject $staged) {
    throw "Unexpected WASM files in $outDir. Check stale or retired plugin files before staging."
}
$totalMb = [Math]::Round($totalBytes / 1MB, 2)
Write-Host "Staged $($staged.Count) WASM plugins into $outDir ($totalMb MB total)." -ForegroundColor Green
