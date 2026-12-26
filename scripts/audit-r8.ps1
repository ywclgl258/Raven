# Audits R8/ProGuard configuration and release shrinking assumptions.
# Usage:
#   pwsh -File .\scripts\audit-r8.ps1
#   pwsh -File .\scripts\audit-r8.ps1 -MergedConfiguration app/build/outputs/mapping/release/configuration.txt
# CI: fails the build when release minification is disabled or a keep rule is broad
# enough to make R8 shrinking cosmetic. Run after touching any *.pro or build type.
param(
    [string]$MergedConfiguration = ''
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root

$failures = New-Object System.Collections.Generic.List[string]

function Resolve-RepoPath([string] $path) {
    if ([System.IO.Path]::IsPathRooted($path)) { return $path }
    return (Join-Path $root $path)
}

$appBuild = Get-Content -Raw -Encoding UTF8 -LiteralPath 'app/build.gradle.kts'
foreach ($required in @('isMinifyEnabled = true', 'isShrinkResources = true')) {
    if (-not $appBuild.Contains($required)) {
        $failures.Add("app/build.gradle.kts must keep `"$required`" for the release build type.")
    }
}

# Keep rules that silently cancel shrinking, optimization or obfuscation.
$dangerousRules = [ordered]@{
    'disable-obfuscation'  = '(?m)^\s*-dontobfuscate\b'
    'disable-optimization' = '(?m)^\s*-dontoptimize\b'
    'disable-shrinking'    = '(?m)^\s*-dontshrink\b'
    'wildcard-keep'        = '(?m)^\s*-keep(?:classmembers|classeswithmembers)?\s+class\s+\*'
    'broad-raven-keep'     = '(?m)^\s*-keep(?:classmembers|classeswithmembers)?\s+(?:class|interface)\s+com\.raven[\w.]*\*'
    'broad-attributes'     = '(?m)^\s*-keepattributes\s+\*'
}

# Merged configuration also includes AGP default and third-party consumer rules, where
# constrained `class * extends/implements ...` rules are expected and must not false-fail.
# Explicit `tools/site-canary` host.pro class/interface entries do not use package wildcards.
$mergedDangerousRules = [ordered]@{
    'disable-obfuscation'  = '^\s*-dontobfuscate\b'
    'disable-optimization' = '^\s*-dontoptimize\b'
    'disable-shrinking'    = '^\s*-dontshrink\b'
    'broad-attributes'     = '^\s*-keepattributes\s+\*'
    'broad-raven-keep'     = '^\s*-keep(?:classmembers|classeswithmembers|names|classmembernames|classeswithmembernames)?(?:,[\w=,]+)?\s+(?:class|interface|enum)\s+com\.raven[\w.$]*\*'
}

$proguardFiles = @(Get-ChildItem -LiteralPath $root -Recurse -File -Filter '*.pro' |
    Where-Object {
        $_.FullName -notmatch '[\\/](build|\.gradle|\.git|target|reference)[\\/]' -and
        $_.FullName -notmatch '[\\/]\.[^\\/]+[\\/]'
    })
if ($proguardFiles.Count -eq 0) {
    $failures.Add('No ProGuard/R8 rule files were found; release shrinking would be unverified.')
}

$ruleCount = 0
foreach ($file in $proguardFiles) {
    $relative = $file.FullName.Substring($root.Length).TrimStart('\', '/').Replace('\', '/')
    $text = Get-Content -Raw -Encoding UTF8 -LiteralPath $file.FullName
    $ruleCount += [regex]::Matches($text, '(?m)^\s*-[a-z]').Count
    foreach ($entry in $dangerousRules.GetEnumerator()) {
        if ([regex]::IsMatch($text, $entry.Value)) {
            $failures.Add("$relative contains a $($entry.Key) rule (/$($entry.Value)/).")
        }
    }
}

Write-Host "R8 audit: $($proguardFiles.Count) rule file(s), $ruleCount rule line(s)."
$proguardFiles | ForEach-Object {
    $relative = $_.FullName.Substring($root.Length).TrimStart('\', '/').Replace('\', '/')
    Write-Host "  $relative"
}

if ($MergedConfiguration -ne '') {
    $mergedPath = Resolve-RepoPath $MergedConfiguration
    if (-not (Test-Path -LiteralPath $mergedPath -PathType Leaf)) {
        $failures.Add("Merged R8 configuration not found at $mergedPath.")
    } else {
        $mergedText = Get-Content -Raw -Encoding UTF8 -LiteralPath $mergedPath
        $mergedLines = $mergedText -split "`r?`n"
        $mergedRuleCount = 0
        $ravenKeepCount = 0
        $hostProRuleCount = 0
        $currentSection = '<unknown>'
        $mergedHits = New-Object System.Collections.Generic.List[string]

        for ($i = 0; $i -lt $mergedLines.Count; $i++) {
            $line = $mergedLines[$i]
            if ($line -match '^# The proguard configuration file for the following section is (.+)$') {
                $currentSection = $Matches[1].Trim()
                continue
            }
            if ($line -match '^\s*-[a-z]') {
                $mergedRuleCount += 1
                if ($currentSection -match '[\\/]host\.pro$') {
                    $hostProRuleCount += 1
                }
            }
            if ($line -match '^\s*-keep[a-z,]*\s+(?:class|interface|enum)\s+com\.raven\.') {
                $ravenKeepCount += 1
            }
            foreach ($entry in $mergedDangerousRules.GetEnumerator()) {
                if ([regex]::IsMatch($line, $entry.Value)) {
                    $mergedHits.Add("$($entry.Key) at line $($i + 1) [$currentSection]: $($line.Trim())")
                }
            }
        }

        Write-Host "Merged R8 config audit ($mergedPath): $mergedRuleCount rule line(s), $ravenKeepCount explicit com.raven keep rule(s), $hostProRuleCount host.pro rule line(s)."
        foreach ($hit in $mergedHits) {
            $failures.Add("Merged config contains $hit")
        }
    }
}

if ($failures.Count -gt 0) {
    Write-Host ''
    Write-Host "R8 audit failed ($($failures.Count) item(s)):" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host "  [FAIL] $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'R8 audit passed: release minify + resource shrinking stay enabled and no broad keep rules were found.' -ForegroundColor Green
