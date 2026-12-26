# Raven source redlines. Compatible with Windows PowerShell 5.1 and PowerShell 7+.
# -UpdateBaseline records existing occurrences of the UI and error-handling rules.
param([switch]$UpdateBaseline)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$rootPrefix = $root.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
$baselinePath = Join-Path $root 'config/redlines-baseline.json'

function Get-RelativeUnixPath([string]$fullPath) {
    if ($fullPath.StartsWith($rootPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        return $fullPath.Substring($rootPrefix.Length).Replace('\', '/')
    }
    $baseUri = [System.Uri]$rootPrefix
    $targetUri = [System.Uri]$fullPath
    return [System.Uri]::UnescapeDataString($baseUri.MakeRelativeUri($targetUri).ToString()).Replace('\', '/')
}

# Mask comments and literals while preserving line numbers and offsets. Kotlin block comments nest.
$rawString = '"""[\s\S]*?"""(?!")'
$string = '"(?:\\[^\r\n]|[^"\\\r\n])*"'
$character = "'(?:\\[^\r\n]|[^'\\\r\n])'"
$comment = '//[^\r\n]*|/\*(?:(?>[^*/]+|/(?!\*)|\*(?!/))|/\*(?<Depth>)|\*/(?<-Depth>))*(?(Depth)(?!))\*/'
$tokens = [regex]"$rawString|$string|$character|(?<comment>$comment)"
$mask = [System.Text.RegularExpressions.MatchEvaluator]{ param($match) $match.Value -replace '[^\r\n]', ' ' }
$maskComment = [System.Text.RegularExpressions.MatchEvaluator]{
    param($match)
    if ($match.Groups['comment'].Success) { return $mask.Invoke($match) }
    return $match.Value
}

$settings = Get-Content -Raw -LiteralPath (Join-Path $root 'settings.gradle.kts')
$mainSourceRoots = @('src/main', 'src/commonMain', 'src/androidMain', 'src/desktopMain', 'src/jvmSharedMain', 'src/v2')
$files = @(foreach ($module in [regex]::Matches($settings, '"(:[^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique) {
    $modulePath = $module.TrimStart(':').Replace(':', '/')
    foreach ($relSource in $mainSourceRoots) {
        $source = Join-Path $root "$modulePath/$relSource"
        if (!(Test-Path -LiteralPath $source -PathType Container)) { continue }
        foreach ($file in Get-ChildItem -LiteralPath $source -Recurse -File -Filter '*.kt') {
            $text = [System.IO.File]::ReadAllText($file.FullName)
            [pscustomobject]@{
                Path = Get-RelativeUnixPath $file.FullName
                Module = $module
                Code = $tokens.Replace($text, $mask)
                WithLiterals = $tokens.Replace($text, $maskComment)
            }
        }
    }
})

function Find-CallMatches($file, [string]$rule, [string]$names, [string]$arguments = '') {
    $aliases = [regex]::Matches($file.Code, "(?m)^\s*import\s+[\w.]+\.(?:$names)\s+as\s+(\w+)") |
        ForEach-Object { [regex]::Escape($_.Groups[1].Value) }
    $callNames = (@($names) + @($aliases)) -join '|'
    foreach ($match in [regex]::Matches($file.Code, "\b(?:$callNames)\s*\($arguments")) {
        $line = [regex]::Matches($file.Code.Substring(0, $match.Index), '\n').Count + 1
        [pscustomobject]@{ Rule = $rule; Path = $file.Path; Line = $line }
    }
}

function Find-Calls($file, [string]$rule, [string]$names, [string]$arguments = '') {
    foreach ($hit in (Find-CallMatches $file $rule $names $arguments)) {
        "$($hit.Rule): $($hit.Path):$($hit.Line)"
    }
}

function Write-Finding($file, [string]$rule, [int]$offset) {
    $line = [regex]::Matches($file.Code.Substring(0, $offset), '\n').Count + 1
    "${rule}: $($file.Path):$line"
}

# \\ in a Kotlin quoted string becomes \ in the regex. Mask interpolation because its
# runtime value is unavailable. Raw triple-quoted strings have no Kotlin escapes.
# Detect catch blocks that neither log, rethrow, nor surface an error state.
function Find-SilentCatchBlocks($file) {
    $results = @()
    foreach ($match in [regex]::Matches($file.Code, '\bcatch\s*\([^)]*\)\s*\{')) {
        $openIndex = $match.Index + $match.Length - 1
        $depth = 0
        $closeIndex = -1
        for ($i = $openIndex; $i -lt $file.Code.Length; $i++) {
            $ch = $file.Code[$i]
            if ($ch -eq '{') { $depth++ }
            elseif ($ch -eq '}') {
                $depth--
                if ($depth -eq 0) { $closeIndex = $i; break }
            }
        }
        if ($closeIndex -lt 0) { continue }
        $body = $file.Code.Substring($openIndex + 1, $closeIndex - $openIndex - 1).Trim()
        $line = [regex]::Matches($file.Code.Substring(0, $match.Index), '\n').Count + 1
        if ($body.Length -eq 0) {
            $results += [pscustomobject]@{ Rule = 'silent-catch'; Path = $file.Path; Line = $line }
        } elseif ($body -match '^(?:return\s+)?(?:null|false|true|0|Unit|emptyList\(\)|listOf\(\))\s*;?$') {
            $results += [pscustomobject]@{ Rule = 'silent-catch-constant'; Path = $file.Path; Line = $line }
        }
    }
    return $results
}

# Kotlin non-null assertions crash on a null receiver instead of surfacing a diagnosable error.
function Find-NonNullAssertions($file) {
    $results = @()
    foreach ($match in [regex]::Matches($file.Code, '!!')) {
        $line = [regex]::Matches($file.Code.Substring(0, $match.Index), '\n').Count + 1
        $results += [pscustomobject]@{ Rule = 'non-null-assertion'; Path = $file.Path; Line = $line }
    }
    return $results
}

function Convert-RegexLiteral([string]$value) {
    if ($value.StartsWith('"""')) {
        return $value.Substring(3, $value.Length - 6) -creplace '\$(?:\{[^}]*\}|\w+)', 'X'
    }
    $body = $value.Substring(1, $value.Length - 2)
    return [regex]::Replace($body, '\\u([0-9A-Fa-f]{4})|\\(.)|\$(?:\{[^}]*\}|\w+)', {
        param($match)
        if ($match.Groups[1].Success) { return [string][char][Convert]::ToInt32($match.Groups[1].Value, 16) }
        if ($match.Groups[2].Success) { return $match.Groups[2].Value }
        return 'X'
    })
}

# Consume escapes, quoted runs, quantifiers, and Unicode property groups first.
# An unmatched ] or } would be a literal and must be escaped for Android ICU.
function Find-UnescapedRegexClosers([string]$pattern) {
    $classDepth = 0
    $syntax = '\\Q(?s:.*?)(?:\\E|\z)|\\[pPNx]\{[^}]+\}|\\.|\{[0-9]+(?:,[0-9]*)?\}|[\[\]}]'
    foreach ($part in [regex]::Matches($pattern, $syntax)) {
        switch -CaseSensitive ($part.Value) {
            '[' { $classDepth++ }
            ']' { if ($classDepth -eq 0) { ']' } else { $classDepth-- } }
            '}' { '}' }
        }
    }
}

$callPattern = [regex]"\bRegex\s*\(\s*(?:pattern\s*=\s*)?(?:(?<literal>$rawString|$string)|(?<constant>[A-Za-z_]\w*)\s*(?=[,)]))"
$constantPattern = [regex]"(?m)\bconst\s+val\s+(?<name>[A-Za-z_]\w*)\s*(?::\s*String\s*)?=\s*(?<literal>$rawString|$string)(?=[ \t]*(?:\r?$|[;}]))"
$arguments = '\((?>[^()]|\((?<paren>)|\)(?<-paren>))*(?(paren)(?!))\)'
$deprecatedPattern = [regex]'@(?:kotlin\.)?Deprecated\b(?:\s*\((?:[^()]|\((?<Paren>)|\)(?<-Paren>))*(?(Paren)(?!))\))?\s*(?:(?:@\w+|\b\w+)\s+)*?(?:(?:fun\s+(?:<[^>]+>\s*)?(?:[\w.<>?]+\.)?|(?:class|interface|object|typealias|val|var)\s+)(?<name>\w+))'
# Live site ids and hosts are derived from SiteManifest.kt so this list cannot drift from the codebase.
$siteManifestPath = Join-Path $root 'core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt'
$siteManifestEntries = @()
if (Test-Path -LiteralPath $siteManifestPath) {
    $siteManifestSource = Get-Content -Raw -Encoding UTF8 -LiteralPath $siteManifestPath
    $manifestRow = 'entry\(\s*SiteId\.([A-Z][A-Z_0-9]*)\s*,\s*SiteGroup\.[A-Z_]+\s*((?:,\s*"[^"]*")*)\s*\)'
    foreach ($row in [regex]::Matches($siteManifestSource, $manifestRow)) {
        $hosts = @([regex]::Matches($row.Groups[2].Value, '"([^"]*)"') | ForEach-Object { $_.Groups[1].Value })
        $siteManifestEntries += [pscustomobject]@{ Id = $row.Groups[1].Value; Hosts = $hosts }
    }
}
if ($siteManifestEntries.Count -eq 0) {
    throw "SiteManifest.kt yielded no site rows; the site allowlist redlines cannot be derived."
}

$liveSiteIdNames = ($siteManifestEntries | ForEach-Object { [regex]::Escape($_.Id) }) -join '|'
$liveSiteIdPattern = [regex]("\bSiteId\s*\.\s*(?:" + $liveSiteIdNames + ")\b")

# Domain fragments: base domains keep every subdomain of a site; fully qualified hosts stay exact.
$hostFragments = foreach ($entry in $siteManifestEntries) {
    foreach ($fullHost in $entry.Hosts) {
        $bare = $fullHost -replace '^www\.', ''
        $labels = $bare.Split('.')
        if ($labels.Count -le 2) { [regex]::Escape($bare) + '(?![\w.-])' }
        else { [regex]::Escape($fullHost) }
    }
}
$liveSiteDomainLiteralPattern = [regex]('(?i)(?:' + (($hostFragments | Sort-Object -Unique) -join '|') + ')')
$okHttpPoolAllowlist = @(
    'core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt'
)

function Get-RegexConstants($file) {
    $constants = [System.Collections.Generic.Dictionary[string,string]]::new([System.StringComparer]::Ordinal)
    foreach ($match in $constantPattern.Matches($file.WithLiterals)) {
        if ($file.Code[$match.Index] -ne 'c') { continue }
        $name = $match.Groups['name'].Value
        $constants[$name] = if ($constants.ContainsKey($name)) { '' } else { $match.Groups['literal'].Value }
    }
    return ,$constants
}

$ravenButtonCallPattern = [regex]"\bRaven(?:Primary|Secondary|Text|Danger|Icon)Button\s*$arguments"
$smallSizeArgPattern = [regex]'\.(?:size|height)\s*\(\s*(?<dp>\d+(?:\.\d+)?)\s*\.dp\s*\)'

function Find-UndersizedRavenButtons($file) {
    foreach ($match in $ravenButtonCallPattern.Matches($file.Code)) {
        foreach ($sizeMatch in $smallSizeArgPattern.Matches($match.Value)) {
            if ([double]$sizeMatch.Groups['dp'].Value -lt 48.0) {
                $offset = $match.Index + $sizeMatch.Index
                $line = [regex]::Matches($file.Code.Substring(0, $offset), '\n').Count + 1
                [pscustomobject]@{ Rule = 'undersized-raven-button'; Path = $file.Path; Line = $line }
            }
        }
    }
}

$cappedHits = [System.Collections.Generic.List[object]]::new()
$warningHits = [System.Collections.Generic.List[object]]::new()

$findings = @(foreach ($file in $files) {
    if ($file.Module -eq ':app' -or $file.Module -eq ':core:designsystem' -or $file.Module -eq ':core:media' -or $file.Module.StartsWith(':feature:')) {
        foreach ($match in [regex]::Matches($file.WithLiterals, '(?i)(?:0x(?:FF)?FF8DB4\b|#(?:FF)?FF8DB4\b)')) {
            Write-Finding $file 'legacy-design-hex' $match.Index
        }
    }
    if ($file.Module.StartsWith(':feature:') -or $file.Module -eq ':app') {
        Find-Calls $file 'hardcoded-color' 'Color' '\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]'
        Find-Calls $file 'bare-alert-dialog' 'AlertDialog'
        Find-Calls $file 'bare-m3-button' 'Button|OutlinedButton|TextButton'
        foreach ($hit in (Find-CallMatches $file 'bare-m3-interactive' 'IconButton|FilledTonalButton|ElevatedButton|FloatingActionButton|FilterChip')) {
            $cappedHits.Add($hit)
        }
        foreach ($hit in (Find-CallMatches $file 'bare-m3-surface' 'ModalBottomSheet|LinearProgressIndicator')) {
            $cappedHits.Add($hit)
        }
        foreach ($hit in (Find-CallMatches $file 'bare-snackbar-host' 'SnackbarHost')) {
            $cappedHits.Add($hit)
        }
        foreach ($match in [regex]::Matches($file.Code, '\bRavenColors\s*\.')) {
            $line = [regex]::Matches($file.Code.Substring(0, $match.Index), '\n').Count + 1
            $cappedHits.Add([pscustomobject]@{ Rule = 'static-raven-colors'; Path = $file.Path; Line = $line })
        }
        foreach ($hit in (Find-UndersizedRavenButtons $file)) {
            $cappedHits.Add($hit)
        }
    }
    if ($file.Module -eq ':app' -or (($file.Module.StartsWith(':shared:') -or $file.Module.StartsWith(':apps:')) -and $file.Module -ne ':shared:core-bridge')) {
        foreach ($match in [regex]::Matches($file.Code, '(?m)^\s*import\s+uniffi\.')) {
            Write-Finding $file 'uniffi-leak' $match.Index
        }
    }
    if ($file.Module.StartsWith(':shared:') -or $file.Module.StartsWith(':apps:')) {
        foreach ($match in [regex]::Matches($file.WithLiterals, '(?i)(?:0x(?:FF)?(?:FF8DB4)\b|#(?:FF)?(?:FF8DB4)\b)')) {
            Write-Finding $file 'legacy-design-hex' $match.Index
        }
        foreach ($match in [regex]::Matches($file.Code, '\bandroidx\s*\.\s*compose\s*\.\s*material\s*\.\s*icons\b')) {
            Write-Finding $file 'material-icons-forbidden' $match.Index
        }
        if ($file.Module -eq ':shared:designsystem') {
            if ($file.Path -notmatch '/theme/') {
                Find-Calls $file 'hardcoded-color' 'Color' '\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]'
            }
        } else {
            Find-Calls $file 'hardcoded-color' 'Color' '\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]'
            Find-Calls $file 'bare-alert-dialog' 'AlertDialog'
            Find-Calls $file 'bare-m3-button' 'Button|OutlinedButton|TextButton'
            Find-Calls $file 'bare-m3-textfield' 'OutlinedTextField|TextField'
            foreach ($match in [regex]::Matches($file.Code, '\b(?:RavenColors|RavenLightColors)\s*\.')) {
                Write-Finding $file 'static-raven-colors' $match.Index
            }
            foreach ($match in [regex]::Matches($file.Code, '\bSurface\s*\([^)]*\bcolor\s*=\s*[^,)]*\bbrand\b')) {
                Write-Finding $file 'brand-surface-background' $match.Index
            }
        }
    }
    foreach ($hit in (Find-SilentCatchBlocks $file)) {
        if ($hit.Rule -eq 'silent-catch') { $cappedHits.Add($hit) } else { $warningHits.Add($hit) }
    }
    foreach ($hit in (Find-NonNullAssertions $file)) {
        $cappedHits.Add($hit)
    }
    foreach ($match in [regex]::Matches($file.Code, '\bThread\s*\.\s*sleep\s*\(')) {
        Write-Finding $file 'thread-sleep' $match.Index
    }
    if (!$file.Module.StartsWith(':tools:') -and ($file.Path -cnotin $okHttpPoolAllowlist)) {
        Find-Calls $file 'okhttp-client-new' 'OkHttpClient' '\s*\)'
        foreach ($match in [regex]::Matches($file.Code, '\bOkHttpClient\s*\.\s*Builder\s*\(')) {
            Write-Finding $file 'okhttp-client-new' $match.Index
        }
    }
    if (!$file.Module.StartsWith(':sites:')) {
        foreach ($match in [regex]::Matches($file.Code, '\bwhen\s*\(\s*(?:[\w]+\s*\??\.\s*)*(?:siteId|site\s*\.\s*id)\s*\)')) {
            Write-Finding $file 'cross-module-when-site-id' $match.Index
        }
    }
    if ($file.Module -eq ':core:network') {
        foreach ($match in $liveSiteIdPattern.Matches($file.Code)) {
            Write-Finding $file 'core-network-hardcoded-site' $match.Index
        }
        foreach ($match in $liveSiteDomainLiteralPattern.Matches($file.WithLiterals)) {
            Write-Finding $file 'core-network-hardcoded-site-domain' $match.Index
        }
    }
    foreach ($match in $deprecatedPattern.Matches($file.Code)) {
        # Lexical reference check similar to a whole-source search. Proper scope and overload
        # resolution still belong to the compiler/IDE.
        $name = [regex]::Escape($match.Groups['name'].Value)
        $referenceCount = 0
        foreach ($candidate in $files) {
            $referenceCount += [regex]::Matches($candidate.Code, "\b$name\b").Count
            if ($referenceCount -gt 1) { break }
        }
        if ($referenceCount -le 1) { Write-Finding $file 'deprecated-unreferenced' $match.Index }
    }
    $constants = Get-RegexConstants $file
    foreach ($match in $callPattern.Matches($file.WithLiterals)) {
        if ($file.Code[$match.Index] -ne 'R') { continue }
        $literal = $match.Groups['literal'].Value
        if (!$literal) {
            $name = $match.Groups['constant'].Value
            if (!$constants.ContainsKey($name)) { continue }
            $literal = $constants[$name]
            if (!$literal) { continue }
        }
        $pattern = Convert-RegexLiteral $literal
        $problems = @(Find-UnescapedRegexClosers $pattern)
        if ($problems.Count -gt 0) {
            Write-Finding $file "regex-unescaped-bracket ($($problems -join ', '))" $match.Index
        }
    }
})

$resRoots = @(
    (Join-Path $root 'app/src/main/res'),
    (Join-Path $root 'core/designsystem/src/main/res')
)
$featureDir = Join-Path $root 'feature'
if (Test-Path -LiteralPath $featureDir -PathType Container) {
    foreach ($sub in Get-ChildItem -LiteralPath $featureDir -Directory) {
        $candidate = Join-Path $sub.FullName 'src/main/res'
        if (Test-Path -LiteralPath $candidate -PathType Container) { $resRoots += $candidate }
    }
}
foreach ($resRoot in $resRoots) {
    if (!(Test-Path -LiteralPath $resRoot -PathType Container)) { continue }
    foreach ($xml in Get-ChildItem -LiteralPath $resRoot -Recurse -File -Filter '*.xml') {
        $relXml = Get-RelativeUnixPath $xml.FullName
        $lines = [System.IO.File]::ReadAllLines($xml.FullName)
        for ($i = 0; $i -lt $lines.Count; $i++) {
            if ($lines[$i] -match '(?i)#(?:FF)?FF8DB4\b') {
                $findings += "legacy-design-hex: ${relXml}:$($i + 1)"
            }
        }
    }
}

# Rust production source redlines (crates + 40 WASM plugins; excludes #[cfg(test)] sections & target/).
$rustRoots = @((Join-Path $root 'rust/crates'), (Join-Path $root 'rust/plugins')) | Where-Object { Test-Path -LiteralPath $_ -PathType Container }
$rustFindings = @(foreach ($rustRoot in $rustRoots) {
    $isPluginRoot = $rustRoot.Replace('\', '/').EndsWith('/rust/plugins')
    foreach ($rsFile in Get-ChildItem -LiteralPath $rustRoot -Recurse -File -Filter '*.rs') {
        $relRs = Get-RelativeUnixPath $rsFile.FullName
        if ($relRs -notmatch '/src/' -or $relRs -match '/target/') { continue }
        $lines = [System.IO.File]::ReadAllLines($rsFile.FullName)
        $inTestModule = $false
        $inBlockComment = $false
        for ($i = 0; $i -lt $lines.Count; $i++) {
            $raw = $lines[$i]
            $trimmed = $raw.Trim()
            if ($trimmed -match '^#\[cfg\(test\)\]') { $inTestModule = $true; continue }
            if ($inTestModule) { continue }
            if ($inBlockComment) {
                if ($trimmed.Contains('*/')) { $inBlockComment = $false }
                continue
            }
            if ($trimmed.StartsWith('/*')) {
                if (-not $trimmed.Contains('*/')) { $inBlockComment = $true }
                continue
            }
            if ($trimmed.StartsWith('//')) { continue }
            $codePart = $raw -replace '//.*$', ''
            $lineNo = $i + 1
            if ($codePart -match '\.unwrap\s*\(') { "rust-unwrap-in-prod: ${relRs}:${lineNo}" }
            if ($codePart -match '\bstd::thread::sleep\b') { "rust-thread-sleep: ${relRs}:${lineNo}" }
            if ($codePart -match '(?i)#(?:FF)?(?:FF8DB4)\b') { "rust-legacy-design-hex: ${relRs}:${lineNo}" }
            if ($isPluginRoot -and ($codePart -match '\b(?:std::net|reqwest)::')) { "rust-wasm-direct-net: ${relRs}:${lineNo}" }
        }
    }
})
$findings = @($findings + $rustFindings)
$cappedGroups = @($cappedHits | Group-Object { "rule:$($_.Rule)::$($_.Path)" })

if ($UpdateBaseline) {
    $rows = @($cappedGroups | Sort-Object Name | ForEach-Object {
        '  ' + (ConvertTo-Json -Compress -InputObject ([ordered]@{ id = $_.Name; count = $_.Count }))
    })
    $json = "[`n" + ($rows -join ",`n") + "`n]`n"
    [System.IO.File]::WriteAllText($baselinePath, $json, [System.Text.UTF8Encoding]::new($false))
}

$ruleBaseline = [System.Collections.Generic.Dictionary[string,int]]::new([System.StringComparer]::Ordinal)
foreach ($entry in (Get-Content -Raw -Encoding UTF8 -LiteralPath $baselinePath | ConvertFrom-Json)) {
    $ruleBaseline.Add($entry.id, [int]$entry.count)
}
foreach ($group in $cappedGroups) {
    $ceiling = if ($ruleBaseline.ContainsKey($group.Name)) { $ruleBaseline[$group.Name] } else { 0 }
    if ($group.Count -gt $ceiling) {
        $lines = ($group.Group | Sort-Object Line | ForEach-Object { $_.Line }) -join ','
        $first = $group.Group[0]
        $findings += "$($first.Rule): $($first.Path):$lines has $($group.Count) occurrences (ceiling $ceiling)"
    }
}

if ($warningHits.Count -gt 0) {
    $warningHits | Group-Object { "$($_.Rule)::$($_.Path)" } | Sort-Object Name | ForEach-Object {
        Write-Host ("WARN " + $_.Name + " has " + $_.Count + " occurrence(s)")
    }
}

if ($findings.Count -gt 0) {
    $findings | Sort-Object | ForEach-Object { [Console]::Error.WriteLine($_) }
    exit 1
}
Write-Host 'Raven static redlines passed.'
