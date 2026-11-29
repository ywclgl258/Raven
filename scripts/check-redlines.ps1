# Raven §6.1 static source checks. Run with PowerShell 7.
# -UpdateBaseline refreshes the list of oversized files after existing debt is reduced.
param([switch]$UpdateBaseline)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$baselinePath = Join-Path $root 'config/redlines-baseline.json'
$lineLimit = 1000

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
            Path = [System.IO.Path]::GetRelativePath($root, $file.FullName).Replace('\', '/')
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
$findings = @(foreach ($file in $files) {
    if ($file.Module.StartsWith(':feature:')) {
        Find-Calls $file 'hardcoded-color' 'Color' '\s*(?:color\s*=\s*)?0[xX][0-9a-fA-F]'
        Find-Calls $file 'bare-alert-dialog' 'AlertDialog'
        Find-Calls $file 'bare-m3-button' 'Button|OutlinedButton|TextButton'
    }
    if ($file.Module -eq ':core:network' -or $file.Module.StartsWith(':sites:')) {
        foreach ($match in [regex]::Matches($file.Code, '\bThread\s*\.\s*sleep\s*\(')) {
            Write-Finding $file 'thread-sleep' $match.Index
        }
        Find-Calls $file 'okhttp-client-new' 'OkHttpClient' '\s*\)'
    }
    if (!$file.Module.StartsWith(':sites:')) {
        foreach ($match in [regex]::Matches($file.Code, '\bwhen\s*\(\s*(?:[\w]+\s*\??\.\s*)*(?:siteId|site\s*\.\s*id)\s*\)')) {
            Write-Finding $file 'cross-module-when-site-id' $match.Index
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
    ConvertTo-Json -InputObject @($oversized.Path) | Set-Content -LiteralPath $baselinePath -Encoding utf8
}
$baseline = @(Get-Content -Raw -LiteralPath $baselinePath | ConvertFrom-Json)
foreach ($file in $oversized) {
    $message = "oversized-file: $($file.Path) has $($file.LineCount) lines (must be under $lineLimit)"
    if ($file.Path -cin $baseline) { Write-Warning $message } else { $findings += $message }
}
if ($findings.Count -gt 0) {
    $findings | Sort-Object | ForEach-Object { [Console]::Error.WriteLine($_) }
    exit 1
}
Write-Host 'Raven static redlines passed.'
