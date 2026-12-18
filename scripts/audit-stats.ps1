# Raven 源码静态基线统计（只读：不构建、不运行测试、不改文件）
# 用法：pwsh -File .\scripts\audit-stats.ps1
# CI 用法：pwsh -File .\scripts\audit-stats.ps1 -Verify
# 目的：README / docs 中的模块、表、路由、Key、测试数量必须与源码一致；改代码后先跑本脚本再改文档。

param(
    [switch]$Verify
)

$ErrorActionPreference = "Stop"
$root = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $root

function Get-KotlinSources([string]$Directory) {
    if (-not (Test-Path -LiteralPath $Directory -PathType Container)) { return }

    $entries = @(Get-ChildItem -LiteralPath $Directory -Force)
    if ('.git' -in $entries.Name) { return }
    foreach ($entry in $entries) {
        if ($entry.Attributes -band [System.IO.FileAttributes]::ReparsePoint) { continue }
        if (-not $entry.PSIsContainer) {
            if ($entry.Extension -eq '.kt') { $entry }
        } elseif ($entry.Name -ne 'build' -and -not $entry.Name.StartsWith('.')) {
            Get-KotlinSources $entry.FullName
        }
    }
}

function Get-GroupLines($Files) {
    $items = @($Files | Where-Object { $_ -ne $null })
    if ($items.Count -eq 0) { return 0 }
    ($items | ForEach-Object { [System.IO.File]::ReadAllLines($_.FullName).Count } |
        Measure-Object -Sum).Sum
}

$siteManifestPath = Join-Path $root 'core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt'

# Live sites and their hosts come from SiteManifest.kt, the single source of truth.
function Get-ManifestEntries {
    $source = Get-Content -Raw -Encoding UTF8 -LiteralPath $siteManifestPath
    $pattern = 'entry\(\s*SiteId\.([A-Z][A-Z_0-9]*)\s*,\s*SiteGroup\.([A-Z_]+)\s*((?:,\s*"[^"]*")*)\s*\)'
    foreach ($m in [regex]::Matches($source, $pattern)) {
        $hosts = @([regex]::Matches($m.Groups[3].Value, '"([^"]*)"') | ForEach-Object { $_.Groups[1].Value })
        [pscustomobject]@{
            Id    = $m.Groups[1].Value
            Group = $m.Groups[2].Value
            Host  = if ($hosts.Count -gt 0) { $hosts[0] } else { '' }
            Hosts = $hosts
        }
    }
}

function Get-MatchCount($Files, [string]$Pattern) {
    $items = @($Files | Where-Object { $_ -ne $null })
    if ($items.Count -eq 0) { return 0 }
    $sum = (($items | Select-String -Pattern $Pattern -AllMatches) |
        ForEach-Object { $_.Matches.Count } | Measure-Object -Sum).Sum
    if ($null -eq $sum) { return 0 }
    return [int]$sum
}

# 1. 模块与代码量（模块清单来自 settings.gradle.kts）
$settings = Get-Content -Raw -LiteralPath "settings.gradle.kts"
$modules = [regex]::Matches($settings, '"(:[^"]+)"') |
    ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique

$moduleSources = foreach ($module in $modules) {
    $relative = $module.TrimStart(":").Replace(":", "/")
    [pscustomobject]@{ Module = $module; Sources = @(Get-KotlinSources "$relative/src") }
}
$moduleRows = @($moduleSources | ForEach-Object {
    [pscustomobject]@{ Module = $_.Module; Files = $_.Sources.Count; Lines = Get-GroupLines $_.Sources }
})
$allKt = @($moduleSources | ForEach-Object { $_.Sources }) + @(Get-KotlinSources "build-logic/src/main")

# 2. 测试注解静态计数
$unitFiles = @($allKt | Where-Object { $_.FullName.Substring($root.Length) -match '[\\/]src[\\/]test(?:Debug)?[\\/]' })
$androidFiles = @($allKt | Where-Object { $_.FullName.Substring($root.Length) -match '[\\/]src[\\/]androidTest[\\/]' })
$unitTestCount = Get-MatchCount $unitFiles '@Test\b'
$androidTestCount = Get-MatchCount $androidFiles '@Test\b'

# 3. Room schema
$databaseSource = Get-Content -Raw -LiteralPath "core/database/src/main/kotlin/com/raven/app/core/database/RavenDatabase.kt"
$entities = ([regex]::Matches($databaseSource, '\w+Entity::class')).Count
$schemaVersion = [regex]::Match($databaseSource, 'SCHEMA_VERSION:\s*Int\s*=\s*(\d+)').Groups[1].Value
$migrationRegistry = [regex]::Match($databaseSource, '(?s)ALL_MIGRATIONS:\s*Array<Migration>\s*=\s*arrayOf\((.*?)\)').Groups[1].Value
$registeredMigrations = @([regex]::Matches($migrationRegistry, '\bMIGRATION_\d+_\d+\b') | ForEach-Object { $_.Value })
$migrations = $registeredMigrations.Count
$exportedSchemas = @(Get-ChildItem -Path "core/database/schemas/com.raven.app.core.database.RavenDatabase" -Filter *.json -File).Count

# 4. DataStore Key
$dataStoreSource = Get-Content -Raw -LiteralPath "core/database/src/main/kotlin/com/raven/app/core/database/datastore/SettingsKeys.kt"
$fixedKeys = ([regex]::Matches($dataStoreSource, 'const val KEY_[A-Z0-9_]+\s*:\s*String\s*=')).Count
$dynamicKeyFamilies = ([regex]::Matches($dataStoreSource, 'const val SITE_[A-Z0-9_]*_PREFIX\s*:\s*String\s*=')).Count

# 5. 路由
$routeSource = Get-Content -Raw -LiteralPath "core/model/src/main/kotlin/com/raven/app/core/model/RavenRoute.kt"
$routeTypes = ([regex]::Matches($routeSource, '(?m)^\s*data (object|class) \w+')).Count
$appMainPrefix = (Join-Path $root "app/src/main") + [System.IO.Path]::DirectorySeparatorChar
$appMainSources = $allKt | Where-Object { $_.FullName.StartsWith($appMainPrefix, [System.StringComparison]::OrdinalIgnoreCase) }
$navDestinations = Get-MatchCount $appMainSources '(?:composable|privateDestination)<RavenRoute\.'

# 6. 装配与站点
$mainFiles = $allKt | Where-Object { $_.FullName.Substring($root.Length) -match '[\\/]src[\\/]main[\\/]' }
$koinModules = Get-MatchCount $mainFiles 'val \w+Module\s*:\s*Module\s*=\s*module\s*\{'
$siteModuleFiles = @($mainFiles | Where-Object {
        $_.FullName.Substring($root.Length) -match '^[\\/]sites[\\/]' -and $_.Name -like '*SitesModule.kt'
    })
$plugins = Get-MatchCount $siteModuleFiles '(?m)^\s*single\s*\{[^}]*\}\s*bind\s+SitePlugin::class'
$siteModuleCounts = @{}
foreach ($file in $siteModuleFiles) {
    $siteModuleCounts[[System.IO.Path]::GetFileNameWithoutExtension($file.Name)] =
        Get-MatchCount @($file) '(?m)^\s*single\s*\{[^}]*\}\s*bind\s+SitePlugin::class'
}
$manifestEntries = @(Get-ManifestEntries)
$liveSites = $manifestEntries.Count
$repositories = @($allKt | Where-Object {
        $_.FullName.Substring($root.Length) -match '^[\\/]core[\\/]database[\\/]' -and $_.Name -like '*Repository.kt'
    }).Count

Write-Host "=== Raven 源码静态基线 ===" -ForegroundColor Cyan
$moduleRows | Sort-Object -Property Lines -Descending | Format-Table -AutoSize | Out-String | Write-Host

Write-Host "模块数              : $($moduleRows.Count)" -ForegroundColor Green
Write-Host "Kotlin 文件/行数    : $($allKt.Count) / $(Get-GroupLines $allKt)"
Write-Host "Koin 模块           : $koinModules"
Write-Host "站点插件            : $plugins"
Write-Host "SiteId.ALL_LIVE      : $liveSites"
Write-Host "Room 实体/DAO       : $entities"
Write-Host "Room Schema 版本    : v$schemaVersion（迁移 $migrations 段，导出 JSON $exportedSchemas 个）"
Write-Host "领域仓储            : $repositories"
Write-Host "DataStore KEY_* 固定偏好 : $fixedKeys 个，$dynamicKeyFamilies 类动态站点键"
Write-Host "路由类型/注册目的地 : $routeTypes / $navDestinations"
Write-Host "JVM @Test           : $unitTestCount（$($unitFiles.Count) 个文件）"
Write-Host "androidTest @Test   : $androidTestCount（$($androidFiles.Count) 个文件）"
Write-Host ""

# 7. 全仓超大文件巡检（含测试与夹具，> 1200 行建议拆分；生产有效行硬红线 350/450 见 scripts/check-redlines.ps1 与 docs/DESIGN_AND_UI_GUIDE.md）
$big = $allKt | ForEach-Object {
    [pscustomobject]@{ Lines = [System.IO.File]::ReadAllLines($_.FullName).Count; Path = $_.FullName.Replace($root + [System.IO.Path]::DirectorySeparatorChar, '') }
} | Where-Object { $_.Lines -gt 1200 } | Sort-Object Lines -Descending
if ($big) {
    Write-Host "超过 1200 行（建议拆分）: $($big.Count) 个" -ForegroundColor Red
    $big | ForEach-Object { Write-Host ("  {0,6} {1}" -f $_.Lines, $_.Path) }
} else {
    Write-Host "没有超过 1200 行的源文件。" -ForegroundColor Green
}
Write-Host ""
Write-Host "把以上数字与 README.md / docs/*.md 中的声明逐项核对。" -ForegroundColor Yellow

if ($Verify) {
    $failures = New-Object System.Collections.Generic.List[string]
    $expectedMigrations = for ($from = 1; $from -lt [int]$schemaVersion; $from++) {
        "MIGRATION_${from}_$($from + 1)"
    }
    if (-not $schemaVersion -or ($registeredMigrations -join ',') -cne ($expectedMigrations -join ',')) {
        $failures.Add("RavenDatabase.ALL_MIGRATIONS must contain the ordered steps from v1 to v$schemaVersion")
    }

    function Assert-DocPattern([string]$Doc, [string]$Pattern, [string]$Label) {
        $docPath = Join-Path $root $Doc
        if (-not (Test-Path -LiteralPath $docPath)) {
            $failures.Add("$Label：缺少 $Doc")
            return
        }
        $docText = Get-Content -Raw -Encoding UTF8 -LiteralPath $docPath
        if (-not [regex]::IsMatch($docText, $Pattern)) {
            $failures.Add("$Label：$Doc 未匹配 /$Pattern/")
        }
    }

    $releaseProperties = ConvertFrom-StringData (Get-Content -Raw -LiteralPath "release.properties")
    $versionName = $releaseProperties.versionName.Trim()
    $versionCode = $releaseProperties.versionCode.Trim()
    $escapedVersionName = [regex]::Escape($versionName)
    $redlineBaselineCount = @((Get-Content -Raw -Encoding UTF8 -LiteralPath "config/redlines-baseline.json" | ConvertFrom-Json)).Count

    $versionFields = '`{0}`[^\r\n]*`versionCode\s*=\s*{1}`' -f $escapedVersionName, [regex]::Escape($versionCode)
    Assert-DocPattern "AGENTS.md" "当前源码为[^\r\n]*$versionFields" "AGENTS.md 版本元数据"
    Assert-DocPattern "README.md" "当前版本[^\r\n]*$versionFields" "README.md 版本元数据"
    if ($liveSites -eq 0 -or $liveSites -ne $plugins) {
        $failures.Add("SiteId.ALL_LIVE 有 $liveSites 个站点，站点插件清单有 $plugins 个")
    }
    Assert-DocPattern "README.md" "\b$($moduleRows.Count)\s*模块" "README.md 模块数"
    Assert-DocPattern "README.md" "(?m)^## 支持的\s*$liveSites\s*个在线站点" "README.md 站点数"
    Assert-DocPattern "README.md" "Room\s*$entities\s*表" "README.md 表数"
    Assert-DocPattern "README.md" "$navDestinations 个类型安全的 Compose 导航目的地" "README.md 导航目的地数"
    $galleryPluginCount = if ($siteModuleCounts.ContainsKey('GallerySitesModule')) { $siteModuleCounts['GallerySitesModule'] } else { -1 }
    Assert-DocPattern "README.md" "$galleryPluginCount 个写真和图集站点插件" "README.md 写真插件数"
    $videoPluginCount = if ($siteModuleCounts.ContainsKey('VideoSitesModule')) { $siteModuleCounts['VideoSitesModule'] } else { -1 }
    Assert-DocPattern "README.md" "$videoPluginCount 个视频站点插件" "README.md 视频插件数"
    $comicPluginCount = if ($siteModuleCounts.ContainsKey('ComicSitesModule')) { $siteModuleCounts['ComicSitesModule'] } else { -1 }
    Assert-DocPattern "README.md" "$comicPluginCount 个漫画站点插件" "README.md 漫画插件数"
    $audioPluginCount = if ($siteModuleCounts.ContainsKey('AudioSitesModule')) { $siteModuleCounts['AudioSitesModule'] } else { -1 }
    Assert-DocPattern "README.md" "$audioPluginCount 个音声站点插件" "README.md 音声插件数"
    $novelPluginCount = if ($siteModuleCounts.ContainsKey('NovelSitesModule')) { $siteModuleCounts['NovelSitesModule'] } else { -1 }
    Assert-DocPattern "README.md" "$novelPluginCount 个轻小说站点插件" "README.md 小说插件数"
    $unitDocCount = $unitTestCount.ToString('N0', [Globalization.CultureInfo]::InvariantCulture)
    foreach ($doc in @('README.md', 'docs/ONBOARDING.md')) {
        Assert-DocPattern $doc "\b$unitDocCount 处 JVM ``@Test``(?:\*\*)?（$($unitFiles.Count) 个文件）" "JVM 测试统计应为 $unitDocCount 处注解、$($unitFiles.Count) 个文件"
        Assert-DocPattern $doc "\b$androidTestCount 处 ``androidTest`` ``@Test``(?:\*\*)?（$($androidFiles.Count) 个文件）" "Android 测试统计应为 $androidTestCount 处注解、$($androidFiles.Count) 个文件"
    }
    Assert-DocPattern "AGENTS.md" "\b$($moduleRows.Count)\s*模块" "AGENTS.md 模块数"
    Assert-DocPattern "docs/ARCHITECTURE.md" "\b$($moduleRows.Count)-Module" "ARCHITECTURE.md 模块数"
    Assert-DocPattern "docs/ARCHITECTURE.md" "\b$entities\s*Room\s+entities[^\r\n]*schema\s+v$schemaVersion\b" "ARCHITECTURE.md Room 基线"
    Assert-DocPattern "docs/ARCHITECTURE.md" "\b$repositories\s+repositories" "ARCHITECTURE.md 仓储数"
    Assert-DocPattern "docs/SITE_PLUGIN_GUIDE.md" "(?m)^## \d+\. 全部\s*$liveSites\s*个在线站点" "SITE_PLUGIN_GUIDE.md 站点数"
    Assert-DocPattern "docs/SITE_PLUGIN_GUIDE.md" "(?m)^# .*?$liveSites 站维护手册" "SITE_PLUGIN_GUIDE.md 标题站点数"
    Assert-DocPattern "docs/SITE_PLUGIN_GUIDE.md" "ALL_LIVE`` 包含\s*$liveSites\s*个原生站点" "SITE_PLUGIN_GUIDE.md ALL_LIVE 站点数"
    Assert-DocPattern "docs/SITE_CHANNELS.md" "(?m)^# $liveSites 个原生站点" "SITE_CHANNELS.md 标题站点数"
    Assert-DocPattern "README.md" "\|\s*$liveSites 站维护与新站接入" "README.md 插件指南索引站点数"
    Assert-DocPattern "README.md" "\|\s*$liveSites 站频道与能力速查" "README.md 频道索引站点数"
    Assert-DocPattern "AGENTS.md" "\b$liveSites 站插件架构" "AGENTS.md 插件指南站点数"
    Assert-DocPattern "docs/ONBOARDING.md" "redlines-baseline\.json.*当前\s*$redlineBaselineCount\s*条" "ONBOARDING.md 红线基线条目数"
    Assert-DocPattern "docs/DATA_MEDIA_SECURITY.md" "(?m)^### 1\.1 .*全部\s*$entities\s*张表" "DATA_MEDIA_SECURITY.md 表数"
    Assert-DocPattern "docs/DATA_MEDIA_SECURITY.md" "(?m)^### 1\.4 .*Schema\s+v$schemaVersion\b" "DATA_MEDIA_SECURITY.md Schema 版本"
    Assert-DocPattern "docs/DATA_MEDIA_SECURITY.md" "(?m)^### 1\.2 $repositories\s*个\s*Domain\s+Repository" "DATA_MEDIA_SECURITY.md 仓储数"
    $fixedKeyDocPattern = '\*\*{0}\*\* 个由 `KEY_\*` 常量命名的固定偏好字段和 \*\*{1}\*\* 类动态站点键' -f $fixedKeys, $dynamicKeyFamilies
    Assert-DocPattern "docs/DATA_MEDIA_SECURITY.md" $fixedKeyDocPattern "DATA_MEDIA_SECURITY.md DataStore 键数"
    Assert-DocPattern "docs/ONBOARDING.md" "\b$($moduleRows.Count)\s*模块" "ONBOARDING.md 模块数"
    Assert-DocPattern "docs/ONBOARDING.md" "\b$entities\s*表\s*/\s*Schema\s+v$schemaVersion\b" "ONBOARDING.md Room 基线"
    Assert-DocPattern "docs/ONBOARDING.md" "\b$liveSites\s*个在线站点" "ONBOARDING.md 站点数"
    Assert-DocPattern "docs/ONBOARDING.md" "$repositories\s*仓储" "ONBOARDING.md 仓储数"

    if ($failures.Count -gt 0) {
        Write-Host ""
        Write-Host "文档基线校验失败（$($failures.Count) 项）：" -ForegroundColor Red
        foreach ($failure in $failures) {
            Write-Host "  [FAIL] $failure" -ForegroundColor Red
        }
        exit 1
    }
    Write-Host "文档基线校验通过：模块 $($moduleRows.Count) · 表 $entities（Schema v$schemaVersion）· 站点 $plugins · 仓储 $repositories · 版本 $versionName/$versionCode" -ForegroundColor Green
}
