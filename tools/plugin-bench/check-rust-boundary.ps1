# Rust boundary scanner for docs/superpowers/plans/2026-12-21-raven-rust-core.md (P0).
# Reports production Kotlin/Java that still decides or executes business work, verifies the
# coverage denominator (manifest vs ledger vs capability records) and checks an optional device report.
# Comments, literals, imports and package lines are masked before matching.
[CmdletBinding()]
param(
    [string]$Root = '',
    [string]$OutDir = '',
    [switch]$Strict,
    [switch]$SelfTest,
    [switch]$GenerateCapabilities,
    [string]$DeviceReport = '',
    [string]$Ledger = '',
    [string]$Capabilities = '',
    [string]$AllowList = ''
)

$ErrorActionPreference = 'Stop'
if (-not $Root) { $Root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path }
$Root = (Resolve-Path -LiteralPath $Root).Path
if (-not $Ledger) { $Ledger = Join-Path $Root 'docs/superpowers/plans/2026-12-21-raven-rust-sites.csv' }
if (-not $Capabilities) { $Capabilities = Join-Path $Root 'docs/superpowers/plans/2026-12-21-raven-rust-capabilities.csv' }
if (-not $AllowList) { $AllowList = Join-Path $PSScriptRoot 'rust-boundary-allowlist.json' }

$capabilityMap = [ordered]@{
    'feedSource' = '首页与频道'
    'videoSource' = '视频详情与播放'
    'gallerySource' = '图集与看图'
    'searchSource' = '搜索'
    'directorySource' = '目录'
    'seriesSource' = '连载目录与章节'
    'novelSource' = '小说正文与章节'
    'commentSource' = '评论'
    'accountWriter' = '账号写入'
    'accountFolders' = '账号收藏夹'
    'linkResolver' = '链接解析'
    'mediaTransportHook' = '媒体传输钩子'
    'imageUnscrambler' = '图片还原'
    'authProvider' = '登录与验证'
    'pacingPolicy' = '限流策略'
    'hostRouter' = '主机路由'
}
$universalCapabilities = @('限流', '旧缓存', '错误')
$authCapabilities = @('账号写入', '账号收藏夹', '登录与验证', '评论')
$cacheCapabilities = @('首页与频道', '搜索', '目录', '图集与看图', '视频详情与播放', '小说正文与章节', '连载目录与章节')

$rules = @(
    @{ Category = 'kotlin_preparse'; Phase = 'P5'
       Pattern = '\b(?:Jsoup\s*\.\s*(?:parse|parseBodyFragment|parseXmlFragment|connect)|Html\s*\.\s*fromHtml)\s*\('
       Modules = '.'
       Note = 'Kotlin/Java 自行解析站点 HTML' }
    @{ Category = 'java_network'; Phase = 'P3'
       Pattern = '\bnewCall\s*\(|\bOkHttpClient\s*\(|\bOkHttpClient\s*\.\s*Builder\s*\(|\bopenConnection\s*\(|\bopenStream\s*\(|\bHttpURLConnection\b|\bRetrofit\s*\.\s*Builder\b|\bloadUrl\s*\('
       Modules = '.'
       Note = 'JVM HTTP 客户端被构造或调用' }
    @{ Category = 'room_write'; Phase = 'P4'
       Pattern = '\bRoom\s*\.\s*(?:databaseBuilder|inMemoryDatabaseBuilder)\s*\(|\bexecSQL\s*\(|\bcompileStatement\s*\(|\brawQuery\s*\(|\bSupportSQLiteDatabase\b|\bSupportSQLiteStatement\b|\bopenHelper\s*\('
       Modules = '.'
       Note = 'Room/SQLite 连接、绑定或语句执行留在 JVM' }
    @{ Category = 'prefs_store'; Phase = 'P4'
       Pattern = '\bPreferenceDataStoreFactory\s*\.\s*create\b|\bpreferencesDataStore\s*\(|\bgetSharedPreferences\s*\(|\bgetDefaultSharedPreferences\s*\('
       Modules = '.'
       Note = 'DataStore/SharedPreferences 存储留在 JVM' }
    @{ Category = 'service_retry'; Phase = 'P6'
       Pattern = '\bWorkManager\s*\.\s*getInstance\b|\benqueueUniqueWork\s*\(|\benqueueUniquePeriodicWork\s*\(|\bpostDelayed\s*\(|\bAlarmManager\b|\bscheduleAtFixedRate\s*\(|\bsetExactAndAllowWhileIdle\s*\(|\bsetRepeating\s*\(|\bRetryPolicy\b|\bmaxRetries\b|\bretryDelay\w*\b|\bbackoffMs\b'
       Modules = '^:(core:media|feature:|app)'
       Note = '服务/Worker 自行调度或重试' }
    @{ Category = 'kotlin_fallback'; Phase = 'P9'
       Pattern = '\bRustParsers\s*\.\s*\w+\s*\('
       Modules = '.'
       LookaheadAfterCall = '?:'
       Note = 'Rust 结果为空时回退 Kotlin 实现' }
    @{ Category = 'kotlin_fallback'; Phase = 'P9'
       Pattern = '\bNaturalSortComparator\s*\.\s*kotlinOrder\s*\('
       Modules = '.'
       Note = '直接调用 Kotlin 对照实现' }
    @{ Category = 'native_load_fallback'; Phase = 'P9'
       Pattern = 'catch\s*\(\s*\w*\s*:\s*UnsatisfiedLinkError\b'
       Modules = '.'
       Note = '缺库时静默回退 Kotlin' }
)

function Get-TokenRegex {
    $rawString = '"""[\s\S]*?"""(?!")'
    $string = '"(?:\\[^\r\n]|[^"\\\r\n])*"'
    $character = "'(?:\\[^\r\n]|[^'\\\r\n])'"
    $comment = '//[^\r\n]*|/\*(?:(?>[^*/]+|/(?!\*)|\*(?!/))|/\*(?<Depth>)|\*/(?<-Depth>))*(?(Depth)(?!))\*/'
    return [regex]("$rawString|$string|$character|(?<comment>$comment)")
}

$tokenRegex = Get-TokenRegex
$maskEvaluator = [System.Text.RegularExpressions.MatchEvaluator]{
    param($m) $m.Value -replace '[^\r\n]', ' '
}

function ConvertTo-MaskedCode([string]$text) {
    $withoutHeader = [regex]::Replace(
        $text,
        '(?m)^[ \t]*(?:import|package)\s+[^\r\n]*',
        { param($m) $m.Value -replace '[^\r\n]', ' ' }
    )
    return $tokenRegex.Replace($withoutHeader, $maskEvaluator)
}

function Get-RelativeUnixPath([string]$fullPath, [string]$rootPath) {
    $prefix = $rootPath.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
    if ($fullPath.StartsWith($prefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        return $fullPath.Substring($prefix.Length).Replace('\', '/')
    }
    return $fullPath.Replace('\', '/')
}

function Get-ModuleList([string]$rootPath) {
    $settingsPath = Join-Path $rootPath 'settings.gradle.kts'
    if (!(Test-Path -LiteralPath $settingsPath)) { return @() }
    $settings = Get-Content -Raw -LiteralPath $settingsPath
    $names = [regex]::Matches($settings, '"(:[^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
    return @($names)
}

function Get-ProductionFiles([string]$rootPath, [string[]]$modules) {
    $result = @()
    foreach ($module in $modules) {
        $modulePath = $module.TrimStart(':').Replace(':', '/')
        $src = Join-Path $rootPath "$modulePath/src"
        if (!(Test-Path -LiteralPath $src -PathType Container)) { continue }
        foreach ($set in Get-ChildItem -LiteralPath $src -Directory) {
            if ($set.Name -match '(?i)test') { continue }
            $files = Get-ChildItem -LiteralPath $set.FullName -Recurse -File |
                Where-Object { $_.Extension -eq '.kt' -or $_.Extension -eq '.java' }
            foreach ($file in $files) {
                $result += [pscustomobject]@{
                    Module = $module
                    Path = Get-RelativeUnixPath $file.FullName $rootPath
                    FullName = $file.FullName
                }
            }
        }
    }
    return $result
}

function Get-EnclosingSymbol([string]$code, [int]$index) {
    $head = $code.Substring(0, $index)
    $found = [regex]::Matches($head, '\b(?:fun|class|object|interface|val|var)\s+([A-Za-z_][A-Za-z0-9_]*)')
    if ($found.Count -eq 0) { return '-' }
    return $found[$found.Count - 1].Groups[1].Value
}

function Get-LineNumber([string]$code, [int]$index) {
    return ([regex]::Matches($code.Substring(0, $index), "\n")).Count + 1
}

function Test-FallbackAfterCall([string]$code, [int]$matchStart, [int]$openParenIndex, [string]$marker) {
    # A Kotlin fallback is an elvis on the Rust call result: directly after the call in the
    # same statement, or through the variable it was assigned to. An elvis inside the call
    # arguments or its reader lambda is a decode default and is not reported.
    $open = [char]'('
    $close = [char]')'
    $lbrace = [char]'{'
    $rbrace = [char]'}'
    $depth = 0
    $i = $openParenIndex
    $len = $code.Length
    while ($i -lt $len) {
        $c = $code[$i]
        if ($c -eq $open) { $depth++ }
        elseif ($c -eq $close) {
            $depth--
            if ($depth -eq 0) { break }
        }
        $i++
    }
    if ($i -ge $len) { return $false }
    $i++
    while ($i -lt $len) {
        $c = $code[$i]
        if ($c -ne ' ' -and $c -ne "`t" -and $c -ne "`r" -and $c -ne "`n") { break }
        $i++
    }
    if ($i -lt $len -and $code[$i] -eq $lbrace) {
        $braceDepth = 0
        while ($i -lt $len) {
            $c = $code[$i]
            if ($c -eq $lbrace) { $braceDepth++ }
            elseif ($c -eq $rbrace) {
                $braceDepth--
                if ($braceDepth -eq 0) { break }
            }
            $i++
        }
        if ($i -ge $len) { return $false }
        $i++
    }
    $statementStart = [regex]::new('^(?:val|var|fun|return|if|for|while|when|try|class|object|interface|data|sealed|enum|companion|import|package|private|internal|public|protected|override|abstract|@|\})')
    $name = ''
    $lineStart = $code.LastIndexOf([char]10, [Math]::Max(0, $matchStart - 1))
    if ($lineStart -lt 0) { $lineStart = 0 } else { $lineStart++ }
    $assign = [regex]::Match($code.Substring($lineStart, $matchStart - $lineStart), '\b(?:val|var)\s+(\w+)\s*(?::[^=\r\n]+)?=\s*$')
    if ($assign.Success) { $name = $assign.Groups[1].Value }
    $segmentStart = $i
    $depth = 0
    # Native success path returns early: ...?.let { return it } then Kotlin continues below.
    $earlyReturn = [regex]::new('\?\.let\s*\{[^{}]*\breturn\b')
    # Direct form: the elvis is on the call result inside the same statement.
    while ($i -lt $len) {
        $c = $code[$i]
        if ($depth -eq 0 -and $marker.Length -eq 2 -and $c -eq $marker[0] -and ($i + 1) -lt $len -and $code[$i + 1] -eq $marker[1]) { return $true }
        if ($depth -eq 0 -and $c -eq [char]'?' -and ($i + 1) -lt $len -and $code[$i + 1] -eq [char]'.') {
            $early = $earlyReturn.Match($code, $i)
            if ($early.Success -and $early.Index -eq $i) { return $true }
        }
        if ($c -eq $open -or $c -eq $lbrace -or $c -eq [char]'[') { $depth++ }
        elseif ($c -eq $close -or $c -eq $rbrace -or $c -eq [char]']') {
            if ($depth -eq 0) { if ($c -eq $rbrace) { break } } else { $depth-- }
        } elseif ($depth -eq 0 -and $c -eq [char]';') { break }
        elseif ($depth -eq 0 -and $c -eq [char]10) {
            $j = $i + 1
            while ($j -lt $len -and ($code[$j] -eq ' ' -or $code[$j] -eq [char]9 -or $code[$j] -eq [char]13 -or $code[$j] -eq [char]10)) { $j++ }
            if ($j -ge $len) { break }
            if ($statementStart.IsMatch($code.Substring($j, [Math]::Min(48, $len - $j)))) { break }
        }
        $i++
    }
    if (-not $name) { return $false }
    # Assignment form: the receiving variable is elvis-checked within the next 400 chars.
    $nameRegex = [regex]::new('\b' + [regex]::Escape($name) + '\b')
    $limit = [Math]::Min($len, $segmentStart + 400)
    $k = $segmentStart
    $depth = 0
    while ($k -lt $limit) {
        $c = $code[$k]
        if ($depth -eq 0 -and $marker.Length -eq 2 -and $c -eq $marker[0] -and ($k + 1) -lt $len -and $code[$k + 1] -eq $marker[1]) {
            return $nameRegex.IsMatch($code.Substring($segmentStart, $k - $segmentStart))
        }
        if ($c -eq $open -or $c -eq $lbrace -or $c -eq [char]'[') { $depth++ }
        elseif ($c -eq $close -or $c -eq $rbrace -or $c -eq [char]']') { if ($depth -gt 0) { $depth-- } }
        $k++
    }
    return $false
}

function Get-AllowList([string]$path) {
    if (!(Test-Path -LiteralPath $path)) { return @() }
    $raw = Get-Content -Raw -LiteralPath $path | ConvertFrom-Json
    if ($null -eq $raw -or $null -eq $raw.allow) { return @() }
    return @($raw.allow)
}

function Test-Allowed([string]$relPath, [string]$category, [object[]]$allow) {
    foreach ($entry in $allow) {
        if ($entry.category -ne '*' -and $entry.category -ne $category) { continue }
        $pattern = [string]$entry.path
        if ($pattern.EndsWith('*')) {
            if ($relPath.StartsWith($pattern.TrimEnd('*'), [System.StringComparison]::OrdinalIgnoreCase)) { return $entry }
        } elseif ($relPath.Equals($pattern, [System.StringComparison]::OrdinalIgnoreCase)) {
            return $entry
        }
    }
    return $null
}

$operationMap = @{
    'kotlin_preparse' = '站点解析'
    'java_network' = '网络请求'
    'room_write' = '数据库执行'
    'prefs_store' = '偏好存储'
    'service_retry' = '任务调度与重试'
    'kotlin_fallback' = '隐式回退'
    'native_load_fallback' = '缺库回退'
}
$executorMap = @{
    'kotlin_preparse' = 'JVM 解析器'
    'java_network' = 'JVM HTTP 客户端'
    'room_write' = 'Room/SQLite'
    'prefs_store' = 'DataStore/SharedPreferences'
    'service_retry' = 'Android 调度组件'
    'kotlin_fallback' = 'Kotlin 业务实现'
    'native_load_fallback' = 'Kotlin 业务实现'
}

function Get-ProcessName([string]$relPath) {
    $name = [System.IO.Path]::GetFileName($relPath)
    if ($name -match 'Worker') { return 'worker' }
    if ($name -match 'Service') { return 'service' }
    if ($name -match 'Receiver') { return 'receiver' }
    if ($name -match 'Provider') { return 'provider' }
    if ($relPath -like 'sites/*') { return 'main+isolated' }
    if ($relPath -like 'app/*') { return 'app' }
    return 'main'
}

# Match the complete error-only handler. Additional calls, even inside the reason
# string, must remain visible to the fallback audit.
$unavailableHandler = [regex]::new(@'
(?x)\Gcatch\s*\(\s*(?<error>\w+)\s*:\s*UnsatisfiedLinkError\s*\)\s*\{
    \s*val\s+reason\s*=\s*"[^"$\r\n]*\$\{\k<error>\.message\}"
    \s*RavenLog\.w\(\s*TAG\s*,\s*reason\s*,\s*\k<error>\s*\)
    \s*AndroidV2RuntimeState\.Unavailable\(reason\)\.also\s*\{\s*_state\.value\s*=\s*it\s*\}
\s*\}
'@)

function Invoke-BoundaryScan([string]$rootPath, [object[]]$allow) {
    $modules = Get-ModuleList $rootPath
    $files = @(Get-ProductionFiles $rootPath $modules)
    $optional = @($modules | Where-Object { $_ -match '^:(shared|apps):' })
    $optionalFiles = @($files | Where-Object { $_.Module -in $optional -or $_.Path -match '/src/v2/' })
    $violations = @()
    $bridges = @()
    foreach ($file in $files) {
        $text = [System.IO.File]::ReadAllText($file.FullName)
        $code = ConvertTo-MaskedCode $text
        $process = Get-ProcessName $file.Path
        foreach ($rule in $rules) {
            if ($file.Module -notmatch $rule.Modules) { continue }
            foreach ($match in [regex]::Matches($code, $rule.Pattern)) {
                if ($rule.Category -eq 'native_load_fallback' -and $unavailableHandler.IsMatch($text, $match.Index)) {
                    continue
                }
                if ($rule.ContainsKey('Lookahead')) {
                    $span = [Math]::Min(400, $code.Length - $match.Index)
                    if ($span -le 0) { continue }
                    $window = $code.Substring($match.Index, $span)
                    if ($window -notmatch $rule.Lookahead) { continue }
                }
                if ($rule.ContainsKey('LookaheadAfterCall')) {
                    $openParen = $match.Index + $match.Length - 1
                    if (-not (Test-FallbackAfterCall $code $match.Index $openParen ([string]$rule.LookaheadAfterCall))) { continue }
                }
                $line = Get-LineNumber $code $match.Index
                $symbol = Get-EnclosingSymbol $code $match.Index
                $allowed = Test-Allowed $file.Path $rule.Category $allow
                if ($null -ne $allowed) {
                    $bridges += [pscustomobject][ordered]@{
                        Category = $rule.Category; Phase = [string]$allowed.phase; Module = $file.Module
                        Path = $file.Path; Line = $line; Symbol = $symbol; Process = $process
                        Input = [string]$allowed.input; Output = [string]$allowed.output
                        Platform = [string]$allowed.platform; Reason = [string]$allowed.reason
                        Test = [string]$allowed.test
                    }
                } else {
                    $violations += [pscustomobject][ordered]@{
                        Category = $rule.Category; Phase = $rule.Phase; Module = $file.Module
                        Path = $file.Path; Line = $line; Symbol = $symbol; Process = $process
                        Operation = $operationMap[$rule.Category]; Decider = 'Kotlin'
                        Executor = $executorMap[$rule.Category]; Target = $rule.Phase
                        Test = '未测'; Evidence = '待提供'; Note = $rule.Note
                    }
                }
            }
        }
    }
    return [pscustomobject]@{
        Modules = $modules
        OptionalModules = $optional
        OptionalFileCount = $optionalFiles.Count
        FileCount = $files.Count
        Violations = $violations
        Bridges = $bridges
    }
}

function Get-Field([object]$row, [string]$name) {
    $property = $row.PSObject.Properties[$name]
    if ($null -eq $property) { return '' }
    return [string]$property.Value
}

function Get-SiteModel([string]$rootPath) {
    $errors = @()
    $modelsPath = Join-Path $rootPath 'core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt'
    $manifestPath = Join-Path $rootPath 'core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt'
    $byName = @{}
    $live = @()
    $frozen = @()
    if (!(Test-Path -LiteralPath $modelsPath)) {
        return [pscustomobject]@{ ByName = $byName; Live = $live; Frozen = $frozen; Errors = @('缺少 SiteModels.kt，无法解析站点身份') }
    }
    if (!(Test-Path -LiteralPath $manifestPath)) {
        return [pscustomobject]@{ ByName = $byName; Live = $live; Frozen = $frozen; Errors = @('缺少 SiteManifest.kt，无法解析活跃清单') }
    }
    $text = Get-Content -Raw -LiteralPath $modelsPath
    foreach ($match in [regex]::Matches($text, '\bval\s+(\w+)\s*=\s*SiteId\("([^"]+)"\)')) {
        $byName[$match.Groups[1].Value] = $match.Groups[2].Value
    }
    $manifestText = Get-Content -Raw -LiteralPath $manifestPath
    foreach ($match in [regex]::Matches($manifestText, 'entry\(\s*SiteId\.(\w+)\s*,\s*SiteGroup\.(\w+)\s*,\s*"([^"]+)"')) {
        $name = $match.Groups[1].Value
        if (!$byName.ContainsKey($name)) {
            $errors += "清单条目 $name 在 SiteModels 中没有对应 SiteId"
            continue
        }
        $live += [pscustomobject]@{
            Id = $byName[$name]; Name = $name; Group = $match.Groups[2].Value; Host = $match.Groups[3].Value
        }
    }
    $frozenMatch = [regex]::Match($text, 'val\s+FROZEN\s*:\s*List<SiteId>\s*=\s*listOf\(([^)]*)\)')
    if ($frozenMatch.Success) {
        foreach ($nameMatch in [regex]::Matches($frozenMatch.Groups[1].Value, '(\w+)')) {
            $name = $nameMatch.Groups[1].Value
            if ($byName.ContainsKey($name)) { $frozen += $byName[$name] }
        }
    } else {
        $errors += 'SiteModels.kt 中找不到 FROZEN 名单'
    }
    return [pscustomobject]@{ ByName = $byName; Live = $live; Frozen = $frozen; Errors = $errors }
}

$script:SiteClassIndex = @{}

function Get-SiteClassIndex([string]$rootPath) {
    if ($script:SiteClassIndex.ContainsKey($rootPath)) { return $script:SiteClassIndex[$rootPath] }
    $index = @{}
    $sitesRoot = Join-Path $rootPath 'sites'
    if (Test-Path -LiteralPath $sitesRoot) {
        $files = Get-ChildItem -LiteralPath $sitesRoot -Recurse -File |
            Where-Object { $_.Extension -eq '.kt' -and $_.FullName -match 'src\\main\\' }
        foreach ($file in $files) {
            $text = [System.IO.File]::ReadAllText($file.FullName)
            foreach ($match in [regex]::Matches($text, '\b(?:class|object)\s+([A-Za-z_]\w*)')) {
                $name = $match.Groups[1].Value
                if (!$index.ContainsKey($name)) {
                    $index[$name] = [pscustomobject]@{ Path = $file.FullName; Text = $text }
                }
            }
        }
    }
    $script:SiteClassIndex[$rootPath] = $index
    return $index
}

function Get-ClassParts([string]$text, [string]$name) {
    $match = [regex]::Match($text, "\b(?:class|object)\s+$name\b")
    if (!$match.Success) { return $null }
    $start = $match.Index + $match.Length
    $i = $start
    $depth = 0
    $headerEnd = -1
    while ($i -lt $text.Length) {
        $ch = $text[$i]
        if ($ch -eq '(') { $depth++ }
        elseif ($ch -eq ')') { $depth-- }
        elseif ($ch -eq '{' -and $depth -le 0) { $headerEnd = $i; break }
        $i++
    }
    if ($headerEnd -lt 0) { return $null }
    $header = $text.Substring($start, $headerEnd - $start)
    $i = $headerEnd + 1
    $depth = 1
    $bodyStart = $i
    while ($i -lt $text.Length -and $depth -gt 0) {
        $ch = $text[$i]
        if ($ch -eq '{') { $depth++ } elseif ($ch -eq '}') { $depth-- }
        $i++
    }
    $body = if ($i -gt $bodyStart) { $text.Substring($bodyStart, $i - $bodyStart - 1) } else { '' }
    $afterConstructor = $header
    $paren = 0
    $seen = $false
    for ($k = 0; $k -lt $header.Length; $k++) {
        $ch = $header[$k]
        if ($ch -eq '(') { $paren++; $seen = $true }
        elseif ($ch -eq ')') { $paren-- }
        if ($seen -and $paren -eq 0) {
            $afterConstructor = $header.Substring($k + 1)
            break
        }
    }
    $supertype = ''
    $superMatch = [regex]::Match($afterConstructor, ':\s*([A-Za-z_]\w*)')
    if ($superMatch.Success) { $supertype = $superMatch.Groups[1].Value }
    $delegate = ''
    $byMatch = [regex]::Match($afterConstructor, '\bby\s+([A-Za-z_]\w*)')
    if ($byMatch.Success) { $delegate = $byMatch.Groups[1].Value }
    return [pscustomobject]@{ Header = $header; Body = $body; SuperType = $supertype; Delegate = $delegate }
}

function Get-PluginDeclaration([string]$rootPath, [string]$entryClass) {
    $index = Get-SiteClassIndex $rootPath
    if (!$index.ContainsKey($entryClass)) {
        return [pscustomobject]@{ Found = $false; Path = ''; Capabilities = @() }
    }
    $capabilities = @()
    $visited = @{}
    $queue = @($entryClass)
    while ($queue.Count -gt 0) {
        $name = [string]$queue[0]
        $queue = @($queue | Select-Object -Skip 1)
        if ($visited.ContainsKey($name)) { continue }
        $visited[$name] = $true
        if (!$index.ContainsKey($name)) { continue }
        $declaration = $index[$name]
        $parts = Get-ClassParts $declaration.Text $name
        if ($null -eq $parts) { continue }
        foreach ($match in [regex]::Matches($parts.Body, 'override\s+val\s+(\w+)')) {
            $capabilities += $match.Groups[1].Value
        }
        foreach ($match in [regex]::Matches($parts.Header, 'override\s+val\s+(\w+)')) {
            $capabilities += $match.Groups[1].Value
        }
        if ($parts.SuperType -and $parts.SuperType -ne 'SitePlugin') { $queue += $parts.SuperType }
        if ($parts.Delegate) { $queue += $parts.Delegate }
    }
    return [pscustomobject]@{
        Found = $true
        Path = Get-RelativeUnixPath $index[$entryClass].Path $rootPath
        Capabilities = @($capabilities | Select-Object -Unique)
    }
}

function Get-DerivedCapabilityNames([string[]]$declared) {
    $names = @()
    foreach ($item in $declared) {
        if ($capabilityMap.Contains($item)) { $names += $capabilityMap[$item] }
    }
    return @($names | Select-Object -Unique)
}

function Get-CoverageErrors([string]$rootPath, [string]$ledgerPath, [string]$capabilitiesPath) {
    $errors = @()
    $model = Get-SiteModel $rootPath
    $errors += $model.Errors
    if (!(Test-Path -LiteralPath $ledgerPath)) {
        $errors += "缺少站点台账 $ledgerPath"
        return $errors
    }
    $rows = @(Import-Csv -LiteralPath $ledgerPath)
    if ($rows.Count -eq 0) {
        $errors += '站点台账没有任何数据行'
        return $errors
    }
    $seen = @{}
    foreach ($row in $rows) {
        $id = (Get-Field $row 'siteId').Trim()
        if ($id -eq '') { $errors += '站点台账存在空 siteId'; continue }
        if ($seen.ContainsKey($id)) { $errors += "站点台账存在重复站点 $id" }
        $seen[$id] = $row
    }
    $expected = @{}
    foreach ($site in $model.Live) { $expected[$site.Id] = [pscustomobject]@{ Group = $site.Group; Status = '活跃' } }
    foreach ($id in $model.Frozen) { $expected[$id] = [pscustomobject]@{ Group = ''; Status = '冻结' } }
    foreach ($id in ($expected.Keys | Sort-Object)) {
        if (!$seen.ContainsKey($id)) { $errors += "站点台账缺少注册表中的站点 $id"; continue }
        $row = $seen[$id]
        $status = (Get-Field $row '状态').Trim()
        if ($status -ne $expected[$id].Status) {
            $errors += "站点 $id 的台账状态为 $status，注册表期望 $($expected[$id].Status)"
        }
        if ($expected[$id].Group -ne '') {
            $group = (Get-Field $row '分组').Trim()
            if ($group -ne $expected[$id].Group) {
                $errors += "站点 $id 的台账分组为 $group，注册表期望 $($expected[$id].Group)"
            }
        }
    }
    foreach ($id in ($seen.Keys | Sort-Object)) {
        if (!$expected.ContainsKey($id)) { $errors += "站点台账包含注册表之外的站点 $id" }
    }
    $declaredBySite = @{}
    foreach ($id in ($seen.Keys | Sort-Object)) {
        $entry = (Get-Field $seen[$id] '基线入口').Trim()
        if ($entry -eq '') { $errors += "站点 $id 没有登记基线入口"; continue }
        $className = $entry.Split('.')[-1]
        $declaration = Get-PluginDeclaration $rootPath $className
        if (!$declaration.Found) {
            $errors += "站点 $id 的基线入口 $entry 没有对应的生产插件源文件"
            $declaredBySite[$id] = @()
            continue
        }
        $declaredBySite[$id] = Get-DerivedCapabilityNames $declaration.Capabilities
    }
    if (!(Test-Path -LiteralPath $capabilitiesPath)) {
        $errors += "缺少逐能力表 $capabilitiesPath"
        return $errors
    }
    $capabilityRows = @(Import-Csv -LiteralPath $capabilitiesPath)
    $keys = @{}
    foreach ($row in $capabilityRows) {
        $key = "$((Get-Field $row 'siteId'))|$((Get-Field $row '能力'))|$((Get-Field $row '插件来源'))|$((Get-Field $row '场景'))"
        if ($keys.ContainsKey($key)) { $errors += "逐能力表存在重复键 $key" }
        $keys[$key] = $row
    }
    foreach ($id in ($seen.Keys | Sort-Object)) {
        $capabilities = @($declaredBySite[$id]) + $universalCapabilities
        $capabilities = @($capabilities | Select-Object -Unique)
        $sources = if ($model.Frozen -contains $id) { @('base') } else { @('base', 'update') }
        foreach ($capability in $capabilities) {
            foreach ($source in $sources) {
                foreach ($scenario in @('正常', '错误')) {
                    $key = "$id|$capability|$source|$scenario"
                    if (!$keys.ContainsKey($key)) { $errors += "逐能力表缺少记录 $key" }
                }
            }
        }
    }
    foreach ($key in ($keys.Keys | Sort-Object)) {
        $parts = $key.Split('|')
        $siteId = $parts[0]
        if (!$seen.ContainsKey($siteId)) {
            $errors += "逐能力表包含站点台账之外的站点 $siteId"
            continue
        }
        $capability = $parts[1]
        $allowed = @($declaredBySite[$siteId]) + $universalCapabilities
        if ($allowed -notcontains $capability) {
            $errors += "逐能力表记录 $key 的能力在插件实现中不存在"
        }
        $sources = if ($model.Frozen -contains $siteId) { @('base') } else { @('base', 'update') }
        if ($sources -notcontains $parts[2]) {
            $errors += "逐能力表记录 $key 的插件来源对冻结站只允许 base"
        }
    }
    return $errors
}

function Get-SiteOperationIds {
    return @(1..4) + @(13..15) + @(30..39) + @(44..49) + @(100..339) + @(350..399) + @(420..429)
}

function Get-DeviceReportErrors([string]$path, [string]$rootPath, [string]$ledgerPath) {
    $errors = @()
    if (!(Test-Path -LiteralPath $path)) {
        return @("缺少设备报告 $path")
    }
    $lines = @(Get-Content -LiteralPath $path)
    if ($lines.Count -eq 0) { return @('设备报告为空，没有可核对的记录') }
    if (($lines -match '^OK \(1 test\)$').Count -ne 1) { $errors += '设备报告缺少唯一的 OK (1 test) 完成标记' }
    if (($lines -match '^INSTRUMENTATION_CODE: -1$').Count -ne 1) { $errors += '设备报告缺少 INSTRUMENTATION_CODE: -1' }
    if ($lines -match '^(FAILURES|INSTRUMENTATION_FAILED|Tests run:)') { $errors += '设备报告包含失败或异常结束标记' }
    $timings = @{}
    foreach ($line in $lines) {
        if ($line -match '^INSTRUMENTATION_STATUS: ravenTiming=(.+)$') {
            $payload = $Matches[1]
            $parts = $payload.Split('|')
            if ($parts.Count -ne 4) { $errors += "畸形设备记录 ravenTiming=$payload"; continue }
            $site = $parts[0]
            $phase = $parts[1]
            if ([int]::TryParse($parts[2], [ref]0) -eq $false) { $errors += "畸形设备记录 ravenTiming=$payload" ; continue }
            if ($parts[3] -eq '') { $errors += "畸形设备记录 ravenTiming=$payload"; continue }
            if (!$timings.ContainsKey($site)) { $timings[$site] = @() }
            $timings[$site] += $phase
        } elseif ($line -match '^INSTRUMENTATION_STATUS: ravenNative=(.+)$') {
            $parts = $Matches[1].Split('|')
            if ($parts.Count -ne 3) { $errors += "畸形设备记录 ravenNative=$($Matches[1])"; continue }
            $id = 0
            $success = 0
            $failure = 0
            if (![int]::TryParse($parts[0], [ref]$id) -or
                ![int]::TryParse($parts[1], [ref]$success) -or
                ![int]::TryParse($parts[2], [ref]$failure)) {
                $errors += "畸形设备记录 ravenNative=$($Matches[1])"
                continue
            }
            if ($failure -gt 0 -and ($siteOperationIds -contains $id)) {
                $errors += "站点操作 $id 有 $failure 次失败"
            }
        } elseif ($line -match '^INSTRUMENTATION_STATUS: ravenRejected=(.+)$') {
            $parts = $Matches[1].Split('|')
            if ($parts.Count -ne 2) { $errors += "畸形设备记录 ravenRejected=$($Matches[1])"; continue }
            $id = 0
            $count = 0
            if (![int]::TryParse($parts[0], [ref]$id) -or ![int]::TryParse($parts[1], [ref]$count)) {
                $errors += "畸形设备记录 ravenRejected=$($Matches[1])"
                continue
            }
            if ($count -gt 0 -and ($siteOperationIds -contains $id)) {
                $errors += "站点操作 $id 被拒绝 $count 次"
            }
        } elseif ($line -match '^INSTRUMENTATION_STATUS: ravenWindow=(.+)$') {
            $parts = $Matches[1].Split('|')
            if ($parts.Count -ne 5) { $errors += "畸形设备记录 ravenWindow=$($Matches[1])"; continue }
            $missing = 0
            $rejected = 0
            if (![int]::TryParse($parts[3], [ref]$missing) -or ![int]::TryParse($parts[4], [ref]$rejected)) {
                $errors += "畸形设备记录 ravenWindow=$($Matches[1])"
                continue
            }
            if ($missing -gt 0 -or $rejected -gt 0) {
                $errors += "设备窗口 $($parts[0])/$($parts[1]) 缺少 $missing 次并拒绝 $rejected 次"
            }
        } elseif ($line -match '^INSTRUMENTATION_STATUS: raven(Read|Api)=(.+)$') {
            if ($Matches[2] -eq '') { $errors += "畸形设备记录 raven$($Matches[1])=" }
        } elseif ($line -match '^INSTRUMENTATION_STATUS: raven\w+=') {
            $errors += "无法识别的设备记录 $line"
        }
    }
    $active = @()
    if (Test-Path -LiteralPath $ledgerPath) {
        foreach ($row in @(Import-Csv -LiteralPath $ledgerPath)) {
            if ((Get-Field $row '状态').Trim() -eq '活跃') { $active += (Get-Field $row 'siteId').Trim() }
        }
    }
    foreach ($site in $active) {
        if (!$timings.ContainsKey($site)) { $errors += "设备报告缺少活跃站点 $site 的记录" }
    }
    $measured = @($timings.Keys | Where-Object { $timings[$_] -contains 'H1' })
    if ($measured.Count -eq 0) { $errors += '设备报告没有任何站点的 H1 首页阶段记录' }
    if ($timings.Count -eq 0) { $errors += '设备报告没有任何站点阶段记录' }
    return $errors
}

function Write-CapabilityLedger([string]$rootPath, [string]$ledgerPath, [string]$capabilitiesPath) {
    $model = Get-SiteModel $rootPath
    $rows = @(Import-Csv -LiteralPath $ledgerPath)
    $existing = @{}
    if (Test-Path -LiteralPath $capabilitiesPath) {
        foreach ($row in @(Import-Csv -LiteralPath $capabilitiesPath)) {
            $key = "$(Get-Field $row 'siteId')|$(Get-Field $row '能力')|$(Get-Field $row '插件来源')|$(Get-Field $row '场景')"
            $existing[$key] = $row
        }
    }
    $out = @()
    $seen = @{}
    foreach ($row in $rows) {
        $id = (Get-Field $row 'siteId').Trim()
        $group = (Get-Field $row '分组').Trim()
        $entry = (Get-Field $row '基线入口').Trim()
        $className = $entry.Split('.')[-1]
        $declaration = Get-PluginDeclaration $rootPath $className
        $capabilities = @(Get-DerivedCapabilityNames $declaration.Capabilities) + $universalCapabilities
        $capabilities = @($capabilities | Select-Object -Unique)
        $sources = if ($model.Frozen -contains $id) { @('base') } else { @('base', 'update') }
        foreach ($capability in $capabilities) {
            $scenarios = @('正常', '错误')
            if ($authCapabilities -contains $capability) { $scenarios += '未授权' }
            if ($cacheCapabilities -contains $capability) { $scenarios += '旧缓存' }
            foreach ($source in $sources) {
                foreach ($scenario in $scenarios) {
                    $key = "$id|$capability|$source|$scenario"
                    $seen[$key] = $true
                    $prior = if ($existing.ContainsKey($key)) { $existing[$key] } else { $null }
                    $out += [pscustomobject][ordered]@{
                        siteId = $id
                        分组 = $group
                        能力 = $capability
                        插件来源 = $source
                        场景 = $scenario
                        基线行为 = if ($null -ne $prior) { (Get-Field $prior '基线行为') } else { '待采集' }
                        预期 = if ($null -ne $prior) { (Get-Field $prior '预期') } else { '待采集' }
                        实际 = if ($null -ne $prior) { (Get-Field $prior '实际') } else { '未测' }
                        执行引擎 = if ($null -ne $prior) { (Get-Field $prior '执行引擎') } else { '未测' }
                        是否回退 = if ($null -ne $prior) { (Get-Field $prior '是否回退') } else { '未测' }
                        证据 = if ($null -ne $prior) { (Get-Field $prior '证据') } else { '待提供' }
                        备注 = if ($null -ne $prior) { (Get-Field $prior '备注') } else { '' }
                    }
                }
            }
        }
    }
    foreach ($key in ($existing.Keys | Sort-Object)) {
        if ($seen.ContainsKey($key)) { continue }
        $prior = $existing[$key]
        $out += [pscustomobject][ordered]@{
            siteId = (Get-Field $prior 'siteId')
            分组 = (Get-Field $prior '分组')
            能力 = (Get-Field $prior '能力')
            插件来源 = (Get-Field $prior '插件来源')
            场景 = (Get-Field $prior '场景')
            基线行为 = (Get-Field $prior '基线行为')
            预期 = (Get-Field $prior '预期')
            实际 = (Get-Field $prior '实际')
            执行引擎 = (Get-Field $prior '执行引擎')
            是否回退 = (Get-Field $prior '是否回退')
            证据 = (Get-Field $prior '证据')
            备注 = (Get-Field $prior '备注')
        }
    }
    $out | Export-Csv -LiteralPath $capabilitiesPath -NoTypeInformation -Encoding utf8
    return $out.Count
}

$siteOperationIds = Get-SiteOperationIds

function Write-FixtureFile([string]$path, [string]$content) {
    $dir = Split-Path -Parent $path
    if (!(Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    Set-Content -LiteralPath $path -Value $content -Encoding utf8
}

function Invoke-SelfTest {
    $failures = @()
    $fixture = Join-Path ([System.IO.Path]::GetTempPath()) ('raven-boundary-selftest-' + [guid]::NewGuid().ToString('N'))
    try {
        Write-FixtureFile (Join-Path $fixture 'settings.gradle.kts') @'
include(":core:model", ":core:common", ":core:database", ":core:network", ":sites:video", ":feature:browse")
'@
        Write-FixtureFile (Join-Path $fixture 'core/model/src/main/kotlin/com/raven/app/core/model/SiteModels.kt') @'
package com.raven.app.core.model

value class SiteId(val value: String) {
    companion object {
        val FIXTURE = SiteId("fixture")
        val FROZENV = SiteId("frozenv")
        val FROZEN: List<SiteId> = listOf(FROZENV)
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/model/src/main/kotlin/com/raven/app/core/model/SiteManifest.kt') @'
package com.raven.app.core.model

internal object SiteManifest {
    val entries: List<SiteManifestEntry> = listOf(
        entry(SiteId.FIXTURE, SiteGroup.VIDEO, "fixture.example"),
    )

    private fun entry(id: SiteId, group: SiteGroup, host: String, vararg extraHosts: String) =
        SiteManifestEntry(id, group, host, extraHosts.toList())
}
'@
        Write-FixtureFile (Join-Path $fixture 'sites/video/src/main/kotlin/com/raven/app/sites/video/FixtureSitePlugin.kt') @'
package com.raven.app.sites.video

class FixtureSitePlugin : SitePlugin {
    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = fixtureFeedSource()
    override val searchSource: SearchSource = fixtureSearchSource()
}
'@
        Write-FixtureFile (Join-Path $fixture 'sites/video/src/main/kotlin/com/raven/app/sites/video/FrozenvSitePlugin.kt') @'
package com.raven.app.sites.video

class FrozenvSitePlugin : SitePlugin {
    override val descriptor: SiteDescriptor = DESCRIPTOR
}
'@
        Write-FixtureFile (Join-Path $fixture 'sites/video/src/main/kotlin/com/raven/app/sites/video/FixtureParser.kt') @'
package com.raven.app.sites.video

object FixtureParser {
    fun parse(html: String): Int = Jsoup.parse(html).select("a").size
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/network/src/main/kotlin/com/raven/app/core/network/FixtureNetwork.kt') @'
package com.raven.app.core.network

object FixtureNetwork {
    fun call(): Any {
        val client = OkHttpClient()
        return client.newCall(null)
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/database/src/main/kotlin/com/raven/app/core/database/FixtureWriter.kt') @'
package com.raven.app.core.database

object FixtureWriter {
    fun clear(database: Any) {
        database.execSQL("DELETE FROM watch_progress")
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'feature/browse/src/main/kotlin/com/raven/app/feature/browse/FixtureWorker.kt') @'
package com.raven.app.feature.browse

object FixtureWorker {
    fun schedule(context: Any, request: Any) {
        WorkManager.getInstance(context).enqueueUniqueWork("fixture", ExistingWorkPolicy.KEEP, request)
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/common/src/main/kotlin/com/raven/app/core/common/FixtureFallback.kt') @'
package com.raven.app.core.common

object FixtureFallback {
    fun order(names: List<String>, items: List<String>): List<String> {
        val order = RustParsers.naturalOrder(names)
        return order?.map(items::get) ?: NaturalSortComparator.kotlinOrder(names).map(items::get)
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/common/src/main/kotlin/com/raven/app/core/common/Clean.kt') @'
package com.raven.app.core.common

object Clean {
    // Jsoup.parse(html) must stay invisible to the scanner.
    val sample = "OkHttpClient() and WorkManager.getInstance(context) are text only"

    fun order(names: List<String>, items: List<String>): List<String> {
        val order = RustParsers.naturalOrder(names)
        if (order == null) return items
        return order.map(items::get)
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/common/src/main/kotlin/com/raven/app/core/common/FixtureAssignFallback.kt') @'
package com.raven.app.core.common

object FixtureAssignFallback {
    // Assignment form: the variable receives the Rust result and is elvis-checked next line.
    fun decode(names: List<String>, items: List<String>): List<String> {
        val order = RustParsers.request(9, { text(names.size.toString()) }) {
            buildList { while (hasRemaining()) add(text()) }
        }
        return order ?: items
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/common/src/main/kotlin/com/raven/app/core/common/FixtureEarlyReturn.kt') @'
package com.raven.app.core.common

object FixtureEarlyReturn {
    // Native success returns early; when Rust is unavailable the Kotlin path below runs.
    fun decode(names: List<String>): List<String>? {
        RustParsers.request(9, { text(names.size.toString()) }) {
            buildList { while (hasRemaining()) add(text()) }
        }?.let { return it }
        return names.takeIf { it.isNotEmpty() }
    }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/common/src/main/kotlin/com/raven/app/core/common/FixtureNoFallback.kt') @'
package com.raven.app.core.common

object FixtureNoFallback {
    // The elvis operators inside the call arguments and the reader lambda are decode
    // defaults; they are not a Kotlin implementation fallback after the call returns.
    fun decode(rows: List<Int>): List<String> =
        RustParsers.request(1, {
            int(rows.size)
            rows.forEach { long(it.toLong() ?: 0L) }
        }) {
            buildList {
                while (hasRemaining()) add(text() ?: "")
            }
        }
}
'@

        $unavailable = @'
fun open() = try { load() } catch (ule: UnsatisfiedLinkError) {
    val reason = "unavailable: ${ule.message}"
    RavenLog.w(TAG, reason, ule)
    AndroidV2RuntimeState.Unavailable(reason).also { _state.value = it }
}
'@
        Write-FixtureFile (Join-Path $fixture 'core/common/src/v2/kotlin/ExplicitError.kt') $unavailable
        Write-FixtureFile (Join-Path $fixture 'core/common/src/v2/kotlin/BusinessFallback.kt') (
            $unavailable.Replace('RavenLog.w', 'kotlinBusiness(); RavenLog.w')
        )
        Write-FixtureFile (Join-Path $fixture 'core/common/src/v2/kotlin/InterpolatedFallback.kt') (
            $unavailable.Replace('ule.message', 'kotlinBusiness()')
        )
        $ledgerPath = Join-Path $fixture 'docs/superpowers/plans/sites.csv'
        Write-FixtureFile $ledgerPath @'
siteId,分组,状态,基线入口,能力差异清单
fixture,VIDEO,活跃,com.raven.app.sites.video.FixtureSitePlugin,capabilities.csv#fixture
frozenv,VIDEO,冻结,com.raven.app.sites.video.FrozenvSitePlugin,capabilities.csv#frozenv
'@
        $capabilitiesPath = Join-Path $fixture 'docs/superpowers/plans/capabilities.csv'
        Write-CapabilityLedger $fixture $ledgerPath $capabilitiesPath | Out-Null

        $scan = Invoke-BoundaryScan $fixture @()
        $loadHits = @($scan.Violations | Where-Object Category -eq 'native_load_fallback')
        if ($scan.OptionalFileCount -ne 3 -or $loadHits.Count -ne 2 -or
            !($loadHits.Path -like '*/BusinessFallback.kt') -or !($loadHits.Path -like '*/InterpolatedFallback.kt')) {
            $failures += '缺库分支未区分明确不可用和业务回退'
        }
        $categories = @($scan.Violations | ForEach-Object { $_.Category } | Select-Object -Unique)
        foreach ($expected in @('kotlin_preparse', 'java_network', 'room_write', 'service_retry', 'kotlin_fallback')) {
            if ($categories -notcontains $expected) { $failures += "扫描器没有报告 $expected" }
        }
        $cleanHits = @($scan.Violations | Where-Object { $_.Path -like '*Clean.kt' })
        if ($cleanHits.Count -ne 0) { $failures += "负例文件 Clean.kt 被误报 $($cleanHits.Count) 次" }
        $noFallbackHits = @($scan.Violations | Where-Object { $_.Path -like '*FixtureNoFallback.kt' })
        if ($noFallbackHits.Count -ne 0) { $failures += "调用内 Elvis 默认值被误报 $($noFallbackHits.Count) 次" }
        $assignHits = @($scan.Violations | Where-Object { $_.Path -like '*FixtureAssignFallback.kt' -and $_.Category -eq 'kotlin_fallback' })
        if ($assignHits.Count -eq 0) { $failures += '赋值后下一行 Elvis 回退没有被报告' }
        $earlyHits = @($scan.Violations | Where-Object { $_.Path -like '*FixtureEarlyReturn.kt' -and $_.Category -eq 'kotlin_fallback' })
        if ($earlyHits.Count -eq 0) { $failures += '?.let 早返回回退没有被报告' }

        $coverage = Get-CoverageErrors $fixture $ledgerPath $capabilitiesPath
        if ($coverage.Count -ne 0) { $failures += "完整夹具出现覆盖错误：$($coverage -join '；')" }

        $missingSite = Join-Path $fixture 'missing-site.csv'
        $kept = @(Import-Csv -LiteralPath $ledgerPath | Where-Object { $_.siteId -ne 'fixture' })
        $kept | Export-Csv -LiteralPath $missingSite -NoTypeInformation -Encoding utf8
        $errors = Get-CoverageErrors $fixture $missingSite $capabilitiesPath
        if (-not ($errors -join ' ').Contains('缺少注册表中的站点')) {
            $failures += '删除一个站点后覆盖检查没有失败'
        }

        $missingCapability = Join-Path $fixture 'missing-capability.csv'
        $capRows = @(Import-Csv -LiteralPath $capabilitiesPath | Where-Object {
            -not ($_.siteId -eq 'fixture' -and $_.能力 -eq '搜索' -and $_.插件来源 -eq 'update' -and $_.场景 -eq '正常')
        })
        $capRows | Export-Csv -LiteralPath $missingCapability -NoTypeInformation -Encoding utf8
        $errors = Get-CoverageErrors $fixture $ledgerPath $missingCapability
        if (-not ($errors -join ' ').Contains('缺少记录')) {
            $failures += '删除一条能力记录后覆盖检查没有失败'
        }

        $duplicateCapability = Join-Path $fixture 'duplicate-capability.csv'
        $capRows = @(Import-Csv -LiteralPath $capabilitiesPath)
        $capRows += $capRows[0]
        $capRows | Export-Csv -LiteralPath $duplicateCapability -NoTypeInformation -Encoding utf8
        $errors = Get-CoverageErrors $fixture $ledgerPath $duplicateCapability
        if (-not ($errors -join ' ').Contains('重复键')) {
            $failures += '重复能力记录后覆盖检查没有失败'
        }

        $reportPath = Join-Path $fixture 'device-report.txt'
        Set-Content -LiteralPath $reportPath -Encoding utf8 -Value @(
            'INSTRUMENTATION_STATUS: ravenTiming=fixture|H1|120|ok'
            'INSTRUMENTATION_STATUS: ravenTiming=fixture|D1|90|ok'
            'OK (1 test)'
            'INSTRUMENTATION_CODE: -1'
        )
        $errors = Get-DeviceReportErrors $reportPath $fixture $ledgerPath
        if ($errors.Count -ne 0) { $failures += "完整设备报告被误判：$($errors -join '；')" }

        $emptyReport = Join-Path $fixture 'empty-report.txt'
        Set-Content -LiteralPath $emptyReport -Encoding utf8 -Value @()
        $errors = Get-DeviceReportErrors $emptyReport $fixture $ledgerPath
        if ($errors.Count -eq 0) { $failures += '空设备报告没有失败' }

        $partialReport = Join-Path $fixture 'partial-report.txt'
        Set-Content -LiteralPath $partialReport -Encoding utf8 -Value @(
            'INSTRUMENTATION_STATUS: ravenTiming=other|H1|120|ok'
            'OK (1 test)'
            'INSTRUMENTATION_CODE: -1'
        )
        $errors = Get-DeviceReportErrors $partialReport $fixture $ledgerPath
        if (-not ($errors -join ' ').Contains('缺少活跃站点')) {
            $failures += '缺少活跃站点记录时设备检查没有失败'
        }

        $malformedReport = Join-Path $fixture 'malformed-report.txt'
        Set-Content -LiteralPath $malformedReport -Encoding utf8 -Value @(
            'INSTRUMENTATION_STATUS: ravenTiming=fixture|H1|120'
            'OK (1 test)'
            'INSTRUMENTATION_CODE: -1'
        )
        $errors = Get-DeviceReportErrors $malformedReport $fixture $ledgerPath
        if (-not ($errors -join ' ').Contains('畸形设备记录')) {
            $failures += '畸形设备记录没有被识别'
        }
    } finally {
        Remove-Item -LiteralPath $fixture -Recurse -Force -ErrorAction SilentlyContinue
    }
    if ($failures.Count) {
        Write-Host 'boundary_detects_hidden_execution FAILED'
        $failures | ForEach-Object { Write-Host "  - $_" }
        return $false
    }
    Write-Host 'boundary_detects_hidden_execution PASSED'
    return $true
}

if ($SelfTest) {
    if (!(Invoke-SelfTest)) { exit 1 }
    exit 0
}

$allow = Get-AllowList $AllowList
if ($GenerateCapabilities) {
    $generated = Write-CapabilityLedger $Root $Ledger $Capabilities
    Write-Host "逐能力表已生成：$generated 行 -> $Capabilities"
}
$scan = Invoke-BoundaryScan $Root $allow
$coverageErrors = @(Get-CoverageErrors $Root $Ledger $Capabilities)
$deviceErrors = @()
if ($DeviceReport) { $deviceErrors = @(Get-DeviceReportErrors $DeviceReport $Root $Ledger) }

if (-not $OutDir) {
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $OutDir = Join-Path $Root "build/rust-acceptance/P0/boundary-$stamp"
}
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$scan.Violations | Sort-Object Category, Module, Path, Line |
    Export-Csv -LiteralPath (Join-Path $OutDir 'boundary.csv') -NoTypeInformation -Encoding utf8
$scan.Bridges | Sort-Object Category, Path |
    Export-Csv -LiteralPath (Join-Path $OutDir 'bridges.csv') -NoTypeInformation -Encoding utf8
$coverageErrors | Set-Content -LiteralPath (Join-Path $OutDir 'coverage.txt') -Encoding utf8
$deviceErrors | Set-Content -LiteralPath (Join-Path $OutDir 'device-report.txt') -Encoding utf8

Write-Host "模块 $($scan.Modules.Count) 个，生产源码文件 $($scan.FileCount) 个"
Write-Host "默认模块 $($scan.Modules.Count - $scan.OptionalModules.Count) 个，源码 $($scan.FileCount - $scan.OptionalFileCount) 个；可选模块 $($scan.OptionalModules.Count) 个，含 v2 源集共 $($scan.OptionalFileCount) 个文件"
Write-Host "边界违规 $($scan.Violations.Count) 条，已登记平台桥 $($scan.Bridges.Count) 条"
$scan.Violations | Group-Object Category | Sort-Object Name | ForEach-Object {
    Write-Host ("  {0,-22} {1,5} 条  阶段 {2}" -f $_.Name, $_.Count, ($_.Group | Select-Object -First 1).Phase)
}
if ($coverageErrors.Count) {
    Write-Host "覆盖分母错误 $($coverageErrors.Count) 条："
    $coverageErrors | ForEach-Object { Write-Host "  - $_" }
} else {
    Write-Host '覆盖分母检查通过'
}
if ($DeviceReport) {
    if ($deviceErrors.Count) {
        Write-Host "设备报告错误 $($deviceErrors.Count) 条："
        $deviceErrors | ForEach-Object { Write-Host "  - $_" }
    } else {
        Write-Host '设备报告检查通过'
    }
}
Write-Host "报告目录 $OutDir"
if ($Strict -and ($scan.Violations.Count -or $coverageErrors.Count -or $deviceErrors.Count)) { exit 1 }
exit 0
