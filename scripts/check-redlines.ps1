# Raven source redlines. Compatible with Windows PowerShell 5.1 and PowerShell 7+.
# Use -UpdateBaseline to record an intentional reduction or adoption of existing size debt.
param([switch]$UpdateBaseline)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$rootPrefix = $root.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
$baselinePath = Join-Path $root 'config/redlines-baseline.json'
$designSystemLineLimit = 350
$defaultFileLineLimit = 450
$composableLineLimit = 80
$functionParameterLimit = 10
$composableParameterLimit = 14
$constructorParameterLimit = 12
$dataTables = @(
    'core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/icon/RavenIcons.kt',
    'core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/motion/RavenMorphIcons.kt'
)

function Get-RelativeUnixPath([string]$fullPath) {
    if ($fullPath.StartsWith($rootPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        return $fullPath.Substring($rootPrefix.Length).Replace('\', '/')
    }
    $baseUri = [System.Uri]$rootPrefix
    $targetUri = [System.Uri]$fullPath
    return [System.Uri]::UnescapeDataString($baseUri.MakeRelativeUri($targetUri).ToString()).Replace('\', '/')
}

# Effective lines exclude blank lines and top-level package/import statements.
# Comments and KDoc are counted so documentation is not penalized.
function Measure-EffectiveLines([string]$text) {
    $count = 0
    foreach ($line in ($text -split '\r?\n')) {
        $trimmed = $line.Trim()
        if ($trimmed.Length -eq 0) { continue }
        if ($trimmed.StartsWith('package ') -or $trimmed.StartsWith('import ')) { continue }
        $count++
    }
    return $count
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
$mainSourceRoots = @('src/main', 'src/commonMain', 'src/androidMain', 'src/desktopMain', 'src/jvmSharedMain')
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
                LineCount = [regex]::Matches($text, '\n').Count + [int]($text.Length -gt 0 -and !$text.EndsWith("`n"))
                EffectiveLineCount = Measure-EffectiveLines $text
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
$composablePattern = [regex]"(?m)^[ \t]*@(?:androidx\.compose\.runtime\.)?Composable\b(?:\s+|@[\w.]+(?:[ \t]*$arguments)?)*?(?:(?:private|internal|public|protected|inline|operator|override|tailrec|suspend)\s+)*fun\s+[^\r\n({}=]*?(?<name>[A-Za-z_]\w*)\s*$arguments(?:\s*:[^\r\n={]*)?\s*(?:=[^\r\n{]*)?(?<brace>\{)"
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

function Find-OversizedComposables($file) {
    $declarations = $composablePattern.Matches($file.Code)
    if ($declarations.Count -eq 0) { return }
    $blocks = [System.Collections.Generic.Dictionary[int,int]]::new()
    $open = [System.Collections.Generic.Stack[int]]::new()
    foreach ($brace in [regex]::Matches($file.Code, '[{}]')) {
        if ($brace.Value -eq '{') { $open.Push($brace.Index) }
        elseif ($open.Count -gt 0) { $blocks.Add($open.Pop(), $brace.Index) }
    }
    $ordinals = [System.Collections.Generic.Dictionary[string,int]]::new([System.StringComparer]::Ordinal)
    foreach ($declaration in $declarations) {
        $name = $declaration.Groups['name'].Value
        if (!$ordinals.ContainsKey($name)) { $ordinals.Add($name, 0) }
        $ordinals[$name]++
        $braceIndex = $declaration.Groups['brace'].Index
        if (!$blocks.ContainsKey($braceIndex)) { continue }
        $start = $declaration.Index
        $length = [regex]::Matches($file.Code.Substring($start, $blocks[$braceIndex] - $start + 1), '\n').Count + 1
        if ($length -le $composableLineLimit) { continue }
        [pscustomobject]@{
            Id = "$($file.Path)::$name#$($ordinals[$name])"
            Location = "$($file.Path):$([regex]::Matches($file.Code.Substring(0, $start), '\n').Count + 1)"
            Lines = $length
            Limit = $composableLineLimit
        }
    }
}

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

$generics = '<(?>[^<>]|<(?<gen>)|>(?<-gen>))*(?(gen)(?!))>'
$funKeywordPattern = [regex]"\bfun\s+(?:$generics\s*)?(?:[\w.<>?*, \t]+\.\s*)?(?<name>[A-Za-z_`][\w`]*)\s*(?<open>\()"
$classKeywordPattern = [regex]"\bclass\s+(?<name>[A-Za-z_]\w*)(?:\s*$generics)?\s*(?:(?:(?:@[A-Za-z_][\w.:]*(?:[ \t]*$arguments)?|(?:public|private|protected|internal))\s+)*\bconstructor\s*)?(?<open>\()"
$secondaryCtorKeywordPattern = [regex]'\bconstructor\s*(?<open>\()'
$declModifierSet = [System.Collections.Generic.HashSet[string]]::new([string[]]@(
    'public','private','protected','internal','final','open','abstract','override',
    'inline','noinline','crossinline','tailrec','operator','infix','external',
    'suspend','actual','expect','sealed','data','value','inner','enum','annotation','fun'
), [System.StringComparer]::Ordinal)

function Get-DeclPrefix([string]$code, [int]$keywordIndex) {
    $pos = $keywordIndex - 1
    while ($pos -ge 0) {
        while ($pos -ge 0 -and [char]::IsWhiteSpace($code[$pos])) { $pos-- }
        if ($pos -lt 0) { break }
        $ch = $code[$pos]
        if ($ch -eq ')') {
            $depth = 0
            $j = $pos
            while ($j -ge 0) {
                if ($code[$j] -eq ')') { $depth++ }
                elseif ($code[$j] -eq '(') { $depth--; if ($depth -eq 0) { break } }
                $j--
            }
            if ($j -le 0) { break }
            $k = $j - 1
            while ($k -ge 0 -and ($code[$k] -eq ' ' -or $code[$k] -eq "`t")) { $k-- }
            while ($k -ge 0 -and ([char]::IsLetterOrDigit($code[$k]) -or $code[$k] -eq '_' -or $code[$k] -eq '.' -or $code[$k] -eq ':')) { $k-- }
            if ($k -ge 0 -and $code[$k] -eq '@') { $pos = $k - 1; continue }
            break
        }
        if ([char]::IsLetterOrDigit($ch) -or $ch -eq '_' -or $ch -eq '.' -or $ch -eq ':') {
            $end = $pos
            while ($pos -ge 0 -and ([char]::IsLetterOrDigit($code[$pos]) -or $code[$pos] -eq '_' -or $code[$pos] -eq '.' -or $code[$pos] -eq ':')) { $pos-- }
            if ($pos -ge 0 -and $code[$pos] -eq '@') { $pos--; continue }
            $word = $code.Substring($pos + 1, $end - $pos)
            if ($declModifierSet.Contains($word)) { continue }
            $pos = $end
            break
        }
        break
    }
    $start = $pos + 1
    if ($start -ge $keywordIndex) { return '' }
    return $code.Substring($start, $keywordIndex - $start)
}

function Find-MatchingParen([string]$code, [int]$openIdx) {
    $depth = 0
    for ($i = $openIdx; $i -lt $code.Length; $i++) {
        $ch = $code[$i]
        if ($ch -eq '(') { $depth++ }
        elseif ($ch -eq ')') {
            $depth--
            if ($depth -eq 0) { return $i }
        }
    }
    return -1
}

function Count-KotlinParameters([string]$paramText) {
    $trimmed = $paramText.Trim()
    if ($trimmed.Length -eq 0) { return 0 }
    $count = 0
    $hasContent = $false
    $paren = 0; $bracket = 0; $brace = 0; $angle = 0
    $inDefault = $false
    for ($i = 0; $i -lt $trimmed.Length; $i++) {
        $ch = $trimmed[$i]
        if ($ch -eq '-' -and ($i + 1) -lt $trimmed.Length -and $trimmed[$i + 1] -eq '>') {
            $hasContent = $true; $i++; continue
        }
        if ($ch -eq '(') { $paren++; $hasContent = $true }
        elseif ($ch -eq ')') { if ($paren -gt 0) { $paren-- }; $hasContent = $true }
        elseif ($ch -eq '[') { $bracket++; $hasContent = $true }
        elseif ($ch -eq ']') { if ($bracket -gt 0) { $bracket-- }; $hasContent = $true }
        elseif ($ch -eq '{') { $brace++; $hasContent = $true }
        elseif ($ch -eq '}') { if ($brace -gt 0) { $brace-- }; $hasContent = $true }
        elseif (-not $inDefault -and $ch -eq '<') { $angle++; $hasContent = $true }
        elseif (-not $inDefault -and $ch -eq '>') { if ($angle -gt 0) { $angle-- }; $hasContent = $true }
        elseif ($paren -eq 0 -and $bracket -eq 0 -and $brace -eq 0 -and $angle -eq 0) {
            if ($ch -eq '=') { $inDefault = $true; $hasContent = $true }
            elseif ($ch -eq ',') {
                if ($hasContent) { $count++ }
                $hasContent = $false
                $inDefault = $false
            } elseif (-not [char]::IsWhiteSpace($ch)) {
                $hasContent = $true
            }
        } elseif (-not [char]::IsWhiteSpace($ch)) {
            $hasContent = $true
        }
    }
    if ($hasContent) { $count++ }
    return $count
}

function Find-OversizedParameterLists($file) {
    $ordinals = [System.Collections.Generic.Dictionary[string,int]]::new([System.StringComparer]::Ordinal)
    $primaryCtorOpens = [System.Collections.Generic.HashSet[int]]::new()

    foreach ($m in $funKeywordPattern.Matches($file.Code)) {
        $name = $m.Groups['name'].Value
        if ($name -eq 'interface') { continue }
        $prevIdx = $m.Index - 1
        while ($prevIdx -ge 0 -and [char]::IsWhiteSpace($file.Code[$prevIdx])) { $prevIdx-- }
        if ($prevIdx -ge 0 -and $file.Code[$prevIdx] -eq '.') { continue }

        $openIdx = $m.Groups['open'].Index
        $closeIdx = Find-MatchingParen $file.Code $openIdx
        if ($closeIdx -lt 0) { continue }

        $prefix = Get-DeclPrefix $file.Code $m.Index
        $isComp = $prefix -match '@(?:androidx\.compose\.runtime\.)?Composable\b'
        $limit = if ($isComp) { $composableParameterLimit } else { $functionParameterLimit }
        $kind = if ($isComp) { 'composable' } else { 'fun' }
        $key = "${kind}::$name"
        if (!$ordinals.ContainsKey($key)) { $ordinals.Add($key, 0) }
        $ordinals[$key]++

        $pCount = Count-KotlinParameters $file.Code.Substring($openIdx + 1, $closeIdx - $openIdx - 1)
        if ($pCount -gt $limit) {
            $line = [regex]::Matches($file.Code.Substring(0, $m.Index), '\n').Count + 1
            [pscustomobject]@{
                Id = "params::$($file.Path)::$key#$($ordinals[$key])"
                Location = "$($file.Path):$line"
                Params = $pCount
                Limit = $limit
            }
        }
    }

    foreach ($m in $classKeywordPattern.Matches($file.Code)) {
        if ($m.Index -ge 2 -and $file.Code.Substring($m.Index - 2, 2) -eq '::') { continue }
        $openIdx = $m.Groups['open'].Index
        $null = $primaryCtorOpens.Add($openIdx)
        $prefix = Get-DeclPrefix $file.Code $m.Index
        if ($prefix -match '\b(?:data|annotation)\b') { continue }

        $closeIdx = Find-MatchingParen $file.Code $openIdx
        if ($closeIdx -lt 0) { continue }
        $name = $m.Groups['name'].Value
        $key = "ctor::$name"
        if (!$ordinals.ContainsKey($key)) { $ordinals.Add($key, 0) }
        $ordinals[$key]++

        $pCount = Count-KotlinParameters $file.Code.Substring($openIdx + 1, $closeIdx - $openIdx - 1)
        if ($pCount -gt $constructorParameterLimit) {
            $line = [regex]::Matches($file.Code.Substring(0, $m.Index), '\n').Count + 1
            [pscustomobject]@{
                Id = "params::$($file.Path)::$key#$($ordinals[$key])"
                Location = "$($file.Path):$line"
                Params = $pCount
                Limit = $constructorParameterLimit
            }
        }
    }

    foreach ($m in $secondaryCtorKeywordPattern.Matches($file.Code)) {
        $openIdx = $m.Groups['open'].Index
        if ($primaryCtorOpens.Contains($openIdx)) { continue }
        $closeIdx = Find-MatchingParen $file.Code $openIdx
        if ($closeIdx -lt 0) { continue }
        $key = 'ctor::secondary'
        if (!$ordinals.ContainsKey($key)) { $ordinals.Add($key, 0) }
        $ordinals[$key]++

        $pCount = Count-KotlinParameters $file.Code.Substring($openIdx + 1, $closeIdx - $openIdx - 1)
        if ($pCount -gt $constructorParameterLimit) {
            $line = [regex]::Matches($file.Code.Substring(0, $m.Index), '\n').Count + 1
            [pscustomobject]@{
                Id = "params::$($file.Path)::$key#$($ordinals[$key])"
                Location = "$($file.Path):$line"
                Params = $pCount
                Limit = $constructorParameterLimit
            }
        }
    }
}

$cappedHits = [System.Collections.Generic.List[object]]::new()
$warningHits = [System.Collections.Generic.List[object]]::new()

$findings = @(foreach ($file in $files) {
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
        foreach ($match in [regex]::Matches($file.WithLiterals, '(?i)(?:0x(?:FF)?(?:FF8DB4|09090B|FF4D58)\b|#(?:FF)?(?:FF8DB4|09090B|FF4D58)\b)')) {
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
            if ($codePart -match '(?i)#(?:FF)?(?:FF8DB4|09090B|FF4D58)\b') { "rust-legacy-design-hex: ${relRs}:${lineNo}" }
            if ($isPluginRoot -and ($codePart -match '\b(?:std::net|reqwest)::')) { "rust-wasm-direct-net: ${relRs}:${lineNo}" }
        }
    }
})
$findings = @($findings + $rustFindings)

$oversized = @(foreach ($file in $files) {
    if ($file.Path -cnotin $dataTables) {
        $limit = if ($file.Module -eq ':core:designsystem' -or $file.Module -eq ':shared:designsystem') { $designSystemLineLimit } else { $defaultFileLineLimit }
        if ($file.EffectiveLineCount -gt $limit) {
            [pscustomobject]@{ Id = $file.Path; Location = $file.Path; Lines = $file.EffectiveLineCount; Limit = $limit }
        }
    }
    Find-OversizedComposables $file
})
$oversizedParams = @(foreach ($file in $files) {
    Find-OversizedParameterLists $file
})
$cappedGroups = @($cappedHits | Group-Object { "rule:$($_.Rule)::$($_.Path)" })

if ($UpdateBaseline) {
    $rows = @(
        @($oversized | Sort-Object Id | ForEach-Object {
            '  ' + (ConvertTo-Json -Compress -InputObject ([ordered]@{ id = $_.Id; lines = $_.Lines }))
        }) +
        @($oversizedParams | Sort-Object Id | ForEach-Object {
            '  ' + (ConvertTo-Json -Compress -InputObject ([ordered]@{ id = $_.Id; params = $_.Params }))
        }) +
        @($cappedGroups | Sort-Object Name | ForEach-Object {
            '  ' + (ConvertTo-Json -Compress -InputObject ([ordered]@{ id = $_.Name; count = $_.Count }))
        })
    )
    $json = "[`n" + ($rows -join ",`n") + "`n]`n"
    [System.IO.File]::WriteAllText($baselinePath, $json, [System.Text.UTF8Encoding]::new($false))
}

$baseline = [System.Collections.Generic.Dictionary[string,int]]::new([System.StringComparer]::Ordinal)
$paramBaseline = [System.Collections.Generic.Dictionary[string,int]]::new([System.StringComparer]::Ordinal)
$ruleBaseline = [System.Collections.Generic.Dictionary[string,int]]::new([System.StringComparer]::Ordinal)
foreach ($entry in (Get-Content -Raw -Encoding UTF8 -LiteralPath $baselinePath | ConvertFrom-Json)) {
    if ($null -ne $entry.PSObject.Properties['count']) {
        $ruleBaseline.Add($entry.id, [int]$entry.count)
    } elseif ($null -ne $entry.PSObject.Properties['params']) {
        $paramBaseline.Add($entry.id, [int]$entry.params)
    } else {
        $baseline.Add($entry.id, [int]$entry.lines)
    }
}
foreach ($entry in $oversized) {
    $ceiling = if ($baseline.ContainsKey($entry.Id)) { $baseline[$entry.Id] } else { $entry.Limit }
    if ($entry.Lines -gt $ceiling) {
        $findings += "oversized-source: $($entry.Location) $($entry.Id) has $($entry.Lines) lines (limit $ceiling)"
    }
}
foreach ($entry in $oversizedParams) {
    $ceiling = if ($paramBaseline.ContainsKey($entry.Id)) { $paramBaseline[$entry.Id] } else { $entry.Limit }
    if ($entry.Params -gt $ceiling) {
        $findings += "oversized-parameter-list: $($entry.Location) $($entry.Id) has $($entry.Params) parameters (limit $ceiling)"
    }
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
