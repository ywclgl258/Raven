# Audits R8/ProGuard configuration and release shrinking assumptions.
# Usage: pwsh -File .\scripts\audit-r8.ps1
# CI: fails the build when release minification is disabled or a keep rule is broad
# enough to make R8 shrinking cosmetic. Run after touching any *.pro or build type.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root

$failures = New-Object System.Collections.Generic.List[string]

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

if ($failures.Count -gt 0) {
    Write-Host ''
    Write-Host "R8 audit failed ($($failures.Count) item(s)):" -ForegroundColor Red
    $failures | ForEach-Object { Write-Host "  [FAIL] $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'R8 audit passed: release minify + resource shrinking stay enabled and no broad keep rules were found.' -ForegroundColor Green
