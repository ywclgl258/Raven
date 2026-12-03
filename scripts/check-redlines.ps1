# Raven §6.1 static source checks. Compatible with both Windows PowerShell 5.1 and PowerShell 7+.
# -UpdateBaseline refreshes config/redlines-baseline.json to match current oversized (>=1000-line) files.
param([switch]$UpdateBaseline)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$rootPrefix = $root.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
$baselinePath = Join-Path $root 'config/redlines-baseline.json'
$lineLimit = 1000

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
$files = @(foreach ($module in [regex]::Matches($settings, '"(:[^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique) {
    $modulePath = $module.TrimStart(':').Replace(':', '/')
    $source = Join-Path $root "$modulePath/src/main"
    if (!(Test-Path -LiteralPath $source -PathType Container)) { continue }
    foreach ($file in Get-ChildItem -LiteralPath $source -Recurse -File -Filter '*.kt') {
        $text = [System.IO.File]::ReadAllText($file.FullName)
        [pscustomobject]@{
            Path = Get-RelativeUnixPath $file.FullName
            Module = $module
            Code = $tokens.Replace($text, $mask)
            WithLiterals = $tokens.Replace($text, $maskComment)
            LineCount = [regex]::Matches($text, '\n').Count + [int]($text.Length -gt 0 -and !$text.EndsWith("`n"))
        }
    }
})

function Find-Calls($file, [string]$rule, [string]$names, [string]$arguments = '') {
    $aliases = [regex]::Matches($file.Code, "(?m)^\s*import\s+[\w.]+\.(?:$names)\s+as\s+(\w+)") |
        ForEach-Object { [regex]::Escape($_.Groups[1].Value) }
    $callNames = (@($names) + @($aliases)) -join '|'
    foreach ($match in [regex]::Matches($file.Code, "\b(?:$callNames)\s*\($arguments")) {
        Write-Finding $file $rule $match.Index
    }
}

function Write-Finding($file, [string]$rule, [int]$offset) {
    $line = [regex]::Matches($file.Code.Substring(0, $offset), '\n').Count + 1
    "${rule}: $($file.Path):$line"
}

# \\ in a Kotlin quoted string becomes \ in the regex. Mask interpolation because its
# runtime value is unavailable. Raw triple-quoted strings have no Kotlin escapes.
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

$callPattern = [regex]"\bRegex\s*\(\s*(?:pattern\s*=\s*)?(?<literal>$rawString|$string)"
$deprecatedPattern = [regex]'@(?:kotlin\.)?Deprecated\b(?:\s*\((?:[^()]|\((?<Paren>)|\)(?<-Paren>))*(?(Paren)(?!))\))?\s*(?:(?:@\w+|\b\w+)\s+)*?(?:(?:fun\s+(?:<[^>]+>\s*)?(?:[\w.<>?]+\.)?|(?:class|interface|object|typealias|val|var)\s+)(?<name>\w+))'
$liveSiteIdPattern = [regex]'\bSiteId\s*\.\s*(?:R34V|HANIME1|IWARA|MISSAV|JABLE|ROUVIDEO|PORNHUB|EHENTAI|EXHENTAI|NHENTAI|HITOMI|WNACG|JMCOMIC|MANGACOPY|RELAMANHUA|MANWA2|BAOZIMH|GUAZIMANHUA|HIPMH|FOURKHD|EVERIA|FOURKUP|GALLERYEPIC|COSPLAYTELE|COSERSLOVE|ASMR100|HOHOJ|FOAMGIRL|XXCOSPLAY|LEAKGALLERY|JAVMENU|COSPIE|NUDEBIRD|ASMRPLEASURE)\b'
$liveSiteDomainLiteralPattern = [regex]'(?i)(?:rule34video\.com|hanime1\.me|iwara\.tv|missav\.(?:ws|ai|com|live)|jable\.(?:vip|tv)|rou\.video|pornhub\.com|e-hentai\.org|exhentai\.org|nhentai\.net|hitomi\.la|wnacg\.(?:com|org)|18comic\.|jmcomic|mangacopy\.|relamanhua\.|manwa2?\.|baozimh\.|guazimanhua\.|hipmh\.|4khd\.|everia\.club|4kup\.|galleryepic\.|cosplaytele\.|coserslove\.|asmr100\.|hohoj\.tv|foamgirl\.net|xxcosplay\.com|leakgallery\.com|javmenu\.com|cospie\.xyz|nudebird\.biz|asmrpleasure\.com)'
$okHttpPoolAllowlist = @(
    'core/network/src/main/kotlin/com/raven/app/core/network/RavenOkHttpPool.kt'
)

$findings = @(foreach ($file in $files) {
    if ($file.Module.StartsWith(':feature:') -or $file.Module -eq ':app') {
        Find-Calls $file 'hardcoded-color' 'Color' '\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]'
        Find-Calls $file 'bare-alert-dialog' 'AlertDialog'
        Find-Calls $file 'bare-m3-button' 'Button|OutlinedButton|TextButton'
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
    foreach ($match in $callPattern.Matches($file.WithLiterals)) {
        if ($file.Code[$match.Index] -ne 'R') { continue }
        $pattern = Convert-RegexLiteral $match.Groups['literal'].Value
        $problems = @(Find-UnescapedRegexClosers $pattern)
        if ($problems.Count -gt 0) {
            Write-Finding $file "regex-unescaped-bracket ($($problems -join ', '))" $match.Index
        }
    }
})

$oversized = @($files | Where-Object { $_.LineCount -ge $lineLimit } | Sort-Object Path)
if ($UpdateBaseline) {
    $oversizedPaths = @($oversized | ForEach-Object { $_.Path })
    $jsonOut = if ($oversizedPaths.Count -eq 0) {
        "[]"
    } else {
        ConvertTo-Json -InputObject $oversizedPaths
    }
    [System.IO.File]::WriteAllText($baselinePath, ($jsonOut + "`n"), [System.Text.UTF8Encoding]::new($false))
}
$baselineRaw = Get-Content -Raw -LiteralPath $baselinePath | ConvertFrom-Json
$baseline = @()
if ($null -ne $baselineRaw) {
    foreach ($entry in @($baselineRaw)) {
        if ($entry -is [System.Array]) {
            foreach ($nested in $entry) {
                if ($nested) { $baseline += [string]$nested }
            }
        } elseif ($entry) {
            $baseline += [string]$entry
        }
    }
}
$oversizedPathsNow = @($oversized | ForEach-Object { $_.Path })
foreach ($stale in $baseline) {
    if ($stale -cnotin $oversizedPathsNow) {
        $findings += "stale-baseline-entry: $stale is under $lineLimit lines (run with -UpdateBaseline to prune)"
    }
}
foreach ($file in $oversized) {
    $message = "oversized-file: $($file.Path) has $($file.LineCount) lines (must be under $lineLimit)"
    if ($file.Path -cin $baseline) { Write-Warning $message } else { $findings += $message }
}
if ($findings.Count -gt 0) {
    $findings | Sort-Object | ForEach-Object { [Console]::Error.WriteLine($_) }
    exit 1
}
Write-Host 'Raven static redlines passed.'
