<#
.SYNOPSIS
    Raven 本地一键门禁脚本（兼容 Windows PowerShell 5.1 与 PowerShell 7+）。
.DESCRIPTION
    按分层模式在本地执行静态检查、单元测试、Android Lint、Debug 构建、Roborazzi 截图校验与无签名 R8 预检。
    若未配置 ANDROID_HOME 环境变量，会自动从仓库根目录 local.properties 读取 sdk.dir 并注入当前进程环境。
.PARAMETER Mode
    Quick       （默认）push 前快检：audit-stats -Verify -> check-redlines -> detekt（可叠加 -IncludeUnitTests）。
    Full        Quick + 全量 21 模块 JVM 单测 + lintDebug + :app:assembleDebug。
    Release     Full + verifyRoborazziDebug + 无签名 R8 预检（临时隔离 RAVEN_SIGNING_HOME，绝不接触真实密钥）。
    Screenshots 仅运行 Roborazzi 截图校验（配合 -RecordScreenshots 改为录制基线）。
.PARAMETER IncludeUnitTests
    仅在 Quick 模式下生效：额外运行纯 JVM 核心与站点模块单元测试。
.PARAMETER RecordScreenshots
    仅在 Screenshots 模式下生效：改为运行 recordRoborazziDebug 录制截图基线。
#>
[CmdletBinding()]
param(
    [ValidateSet('Quick', 'Full', 'Release', 'Screenshots')]
    [string]$Mode = 'Quick',

    [switch]$IncludeUnitTests,

    [switch]$RecordScreenshots
)

$ErrorActionPreference = 'Stop'
if (Get-Variable -Name PSNativeCommandUseErrorActionPreference -ErrorAction SilentlyContinue) {
    $PSNativeCommandUseErrorActionPreference = $false
}

$repoRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$totalStopwatch = [System.Diagnostics.Stopwatch]::StartNew()
$script:StepIndex = 0
$script:FailedExitCode = 0
$script:StepResults = New-Object 'System.Collections.Generic.List[object]'

function Format-Duration([TimeSpan]$Elapsed) {
    if ($Elapsed.TotalHours -ge 1.0) {
        return ('{0}h {1}m {2:0.0}s' -f [int][Math]::Floor($Elapsed.TotalHours), $Elapsed.Minutes, ($Elapsed.Seconds + $Elapsed.Milliseconds / 1000.0))
    }
    if ($Elapsed.TotalMinutes -ge 1.0) {
        return ('{0}m {1:0.0}s' -f [int][Math]::Floor($Elapsed.TotalMinutes), ($Elapsed.Seconds + $Elapsed.Milliseconds / 1000.0))
    }
    return ('{0:0.0}s' -f $Elapsed.TotalSeconds)
}

function Unescape-PropertiesValue([string]$RawValue) {
    if ($null -eq $RawValue) { return '' }
    # 还原 Java .properties 常见路径转义（\\、\:、\=、\ ），同时避免破坏手工编写的普通反斜杠路径。
    return [regex]::Replace($RawValue.Trim(), '\\([\\:= ])', '$1')
}

function Resolve-AndroidHome([string]$RootPath) {
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_HOME)) {
        Write-Host ("[env] ANDROID_HOME = {0} (from environment)" -f $env:ANDROID_HOME) -ForegroundColor DarkGray
        return
    }

    $localPropsPath = Join-Path $RootPath 'local.properties'
    if (Test-Path -LiteralPath $localPropsPath -PathType Leaf) {
        $lines = [System.IO.File]::ReadAllLines($localPropsPath, [System.Text.UTF8Encoding]::new($false))
        foreach ($line in $lines) {
            $trimmed = $line.Trim()
            if ([string]::IsNullOrEmpty($trimmed) -or $trimmed.StartsWith('#') -or $trimmed.StartsWith('!')) {
                continue
            }
            $match = [regex]::Match($line, '^\s*sdk\.dir\s*[=:]\s*(.*)$')
            if ($match.Success) {
                $candidate = Unescape-PropertiesValue $match.Groups[1].Value
                if (-not [string]::IsNullOrWhiteSpace($candidate)) {
                    try {
                        $candidate = [System.IO.Path]::GetFullPath($candidate)
                    } catch {
                        # 保留原始解析值，交由后续目录存在性检查提示
                    }
                    $env:ANDROID_HOME = $candidate
                    if (Test-Path -LiteralPath $candidate -PathType Container) {
                        Write-Host ("[env] ANDROID_HOME = {0} (from local.properties)" -f $candidate) -ForegroundColor DarkGray
                    } else {
                        Write-Warning ("ANDROID_HOME resolved from local.properties does not exist: {0}" -f $candidate)
                    }
                    return
                }
            }
        }
    }

    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT)) {
        $env:ANDROID_HOME = $env:ANDROID_SDK_ROOT
        Write-Host ("[env] ANDROID_HOME = {0} (from ANDROID_SDK_ROOT)" -f $env:ANDROID_HOME) -ForegroundColor DarkGray
        return
    }

    Write-Warning 'ANDROID_HOME is not set and sdk.dir was not found in local.properties.'
}

function Get-GradleWrapperPath([string]$RootPath) {
    $isUnix = ($null -ne (Get-Variable -Name IsLinux -ErrorAction SilentlyContinue) -and $IsLinux) -or
        ($null -ne (Get-Variable -Name IsMacOS -ErrorAction SilentlyContinue) -and $IsMacOS)
    if ($isUnix) {
        return (Join-Path $RootPath 'gradlew')
    }
    return (Join-Path $RootPath 'gradlew.bat')
}

function Invoke-RepoPowerShellScript([string]$ScriptRelativePath, [string[]]$ScriptArgs) {
    $scriptFullPath = Join-Path $repoRoot $ScriptRelativePath
    if (-not (Test-Path -LiteralPath $scriptFullPath -PathType Leaf)) {
        throw "Script not found: $scriptFullPath"
    }

    $pwshCmd = Get-Command pwsh -ErrorAction SilentlyContinue
    if ($null -ne $pwshCmd) {
        & $pwshCmd.Source -NoProfile -File $scriptFullPath @ScriptArgs
        return
    }

    if ($PSVersionTable.PSVersion.Major -ge 7) {
        $currentExe = (Get-Process -Id $PID).Path
        & $currentExe -NoProfile -File $scriptFullPath @ScriptArgs
        return
    }

    # Windows PowerShell 5.1 且未安装 pwsh 时的安全兜底：为 Get-Content 指定 UTF-8，避免无 BOM 的 Markdown 中文误码。
    $ps51Exe = (Get-Process -Id $PID).Path
    $escapedScript = $scriptFullPath.Replace("'", "''")
    $argParts = @()
    foreach ($arg in $ScriptArgs) {
        if ($arg.StartsWith('-')) {
            $argParts += $arg
        } else {
            $argParts += ("'" + $arg.Replace("'", "''") + "'")
        }
    }
    $joinedArgs = $argParts -join ' '
    $commandText = "`$PSDefaultParameterValues['Get-Content:Encoding'] = 'utf8'; & '$escapedScript' $joinedArgs; if (`$null -eq `$LASTEXITCODE) { exit 0 } else { exit `$LASTEXITCODE }"
    & $ps51Exe -NoProfile -ExecutionPolicy Bypass -Command $commandText
}

function Invoke-Gradle([string[]]$GradleArgs) {
    $gradleExe = Get-GradleWrapperPath $repoRoot
    if (-not (Test-Path -LiteralPath $gradleExe -PathType Leaf)) {
        throw "Gradle wrapper not found: $gradleExe"
    }
    Write-Host ("  > {0} {1}" -f (Split-Path -Leaf $gradleExe), ($GradleArgs -join ' ')) -ForegroundColor DarkGray
    & $gradleExe @GradleArgs
}

function Invoke-UnsignedR8Preflight {
    $tempSigningDir = Join-Path ([System.IO.Path]::GetTempPath()) ('raven-r8-signing-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tempSigningDir -Force | Out-Null

    $hadSigningHome = Test-Path -LiteralPath 'Env:RAVEN_SIGNING_HOME'
    $previousSigningHome = if ($hadSigningHome) { $env:RAVEN_SIGNING_HOME } else { $null }

    try {
        $env:RAVEN_SIGNING_HOME = $tempSigningDir
        Write-Host '  [info] Isolated temporary RAVEN_SIGNING_HOME for unsigned R8 preflight.' -ForegroundColor DarkGray
        Invoke-Gradle @(':app:minifyReleaseWithR8', '--no-daemon')
    } finally {
        if ($hadSigningHome) {
            $env:RAVEN_SIGNING_HOME = $previousSigningHome
        } else {
            Remove-Item -LiteralPath 'Env:RAVEN_SIGNING_HOME' -ErrorAction SilentlyContinue
        }
        if (Test-Path -LiteralPath $tempSigningDir) {
            Remove-Item -LiteralPath $tempSigningDir -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}

function Write-GateSummary([bool]$Passed, [int]$ExitCode) {
    $totalStopwatch.Stop()
    Write-Host ''
    Write-Host '=== Raven Local Gate Summary ===' -ForegroundColor Cyan
    foreach ($row in $script:StepResults) {
        $color = if ($row.Status -eq 'PASS') { 'Green' } else { 'Red' }
        Write-Host ("  [{0}] {1,-48} {2}" -f $row.Status, $row.Name, (Format-Duration $row.Elapsed)) -ForegroundColor $color
    }
    Write-Host ("  Mode   : {0}" -f $Mode) -ForegroundColor DarkGray
    Write-Host ("  Total  : {0}" -f (Format-Duration $totalStopwatch.Elapsed)) -ForegroundColor $(if ($Passed) { 'Green' } else { 'Red' })
    if (-not $Passed) {
        Write-Host ("  Result : FAILED (exit code {0})" -f $ExitCode) -ForegroundColor Red
    } else {
        Write-Host '  Result : ALL PASSED' -ForegroundColor Green
    }
}

function Invoke-GateStep([string]$Name, [scriptblock]$Action) {
    $script:StepIndex++
    Write-Host ("`n[{0}] {1}" -f $script:StepIndex, $Name) -ForegroundColor Cyan
    $stepSw = [System.Diagnostics.Stopwatch]::StartNew()
    $global:LASTEXITCODE = 0
    $exitCode = 0

    try {
        & $Action
        if ($null -ne $LASTEXITCODE) {
            $exitCode = [int]$LASTEXITCODE
        }
    } catch {
        [Console]::Error.WriteLine($_.Exception.Message)
        if ($null -ne $LASTEXITCODE -and [int]$LASTEXITCODE -ne 0) {
            $exitCode = [int]$LASTEXITCODE
        } else {
            $exitCode = 1
        }
    }

    $stepSw.Stop()
    $durationText = Format-Duration $stepSw.Elapsed
    if ($exitCode -ne 0) {
        $script:StepResults.Add([pscustomobject]@{ Name = $Name; Elapsed = $stepSw.Elapsed; Status = 'FAIL' })
        Write-Host ("[FAIL] {0} (exit {1}, {2})" -f $Name, $exitCode, $durationText) -ForegroundColor Red
        $script:FailedExitCode = $exitCode
        return
    }

    $script:StepResults.Add([pscustomobject]@{ Name = $Name; Elapsed = $stepSw.Elapsed; Status = 'PASS' })
    Write-Host ("[PASS] {0} ({1})" -f $Name, $durationText) -ForegroundColor Green
}

$pureJvmTestTasks = @(
    ':core:model:test',
    ':core:common:test',
    ':core:site-spi:test',
    ':sites:audio:test',
    ':sites:video:test',
    ':sites:comic:test',
    ':sites:gallery:test',
    ':sites:novel:test',
    ':tools:site-canary:test'
)

$fullJvmTestTasks = $pureJvmTestTasks + @('testDebugUnitTest')

Push-Location -LiteralPath $repoRoot
try {
    Write-Host ("=== Raven Local Gate (Mode: {0}) ===" -f $Mode) -ForegroundColor Cyan
    Resolve-AndroidHome $repoRoot

    if ($RecordScreenshots -and $Mode -ne 'Screenshots') {
        Write-Warning '-RecordScreenshots only applies to -Mode Screenshots and will be ignored in this mode.'
    }
    if ($IncludeUnitTests -and $Mode -ne 'Quick') {
        Write-Host '[info] -IncludeUnitTests is only needed for Quick mode (Full/Release already run full JVM unit tests).' -ForegroundColor DarkGray
    }

    $steps = New-Object 'System.Collections.Generic.List[object]'

    switch ($Mode) {
        'Quick' {
            $steps.Add(@{ Name = 'Docs & source baseline (audit-stats -Verify)'; Action = { Invoke-RepoPowerShellScript 'scripts/audit-stats.ps1' @('-Verify') } })
            $steps.Add(@{ Name = 'Static redlines (check-redlines)'; Action = { Invoke-RepoPowerShellScript 'scripts/check-redlines.ps1' @() } })
            $steps.Add(@{ Name = 'Detekt static analysis'; Action = { Invoke-Gradle @('detekt', '--no-daemon') } })
            if ($IncludeUnitTests) {
                $steps.Add(@{ Name = 'Core & site JVM unit tests'; Action = { Invoke-Gradle ($pureJvmTestTasks + @('--no-daemon')) } })
            }
        }
        'Full' {
            $steps.Add(@{ Name = 'Docs & source baseline (audit-stats -Verify)'; Action = { Invoke-RepoPowerShellScript 'scripts/audit-stats.ps1' @('-Verify') } })
            $steps.Add(@{ Name = 'Static redlines (check-redlines)'; Action = { Invoke-RepoPowerShellScript 'scripts/check-redlines.ps1' @() } })
            $steps.Add(@{ Name = 'Detekt static analysis'; Action = { Invoke-Gradle @('detekt', '--no-daemon') } })
            $steps.Add(@{ Name = 'Static R8 audit (audit-r8)'; Action = { Invoke-RepoPowerShellScript 'scripts/audit-r8.ps1' @() } })
            $steps.Add(@{ Name = 'Full 21-module JVM unit tests'; Action = { Invoke-Gradle ($fullJvmTestTasks + @('--no-daemon')) } })
            $steps.Add(@{ Name = 'Site canary alert tests'; Action = { & python -m unittest discover -s tools/site-canary/tests } })
            $steps.Add(@{ Name = 'Android Lint (lintDebug)'; Action = { Invoke-Gradle @('lintDebug', '--no-daemon') } })
            $steps.Add(@{ Name = 'Assemble Debug APK'; Action = { Invoke-Gradle @(':app:assembleDebug', '--no-daemon') } })
            $steps.Add(@{ Name = 'Verify Baseline Profile'; Action = { Invoke-Gradle @(':app:verifyBaselineProfile', '--no-daemon') } })
        }
        'Release' {
            $steps.Add(@{ Name = 'Docs & source baseline (audit-stats -Verify)'; Action = { Invoke-RepoPowerShellScript 'scripts/audit-stats.ps1' @('-Verify') } })
            $steps.Add(@{ Name = 'Static redlines (check-redlines)'; Action = { Invoke-RepoPowerShellScript 'scripts/check-redlines.ps1' @() } })
            $steps.Add(@{ Name = 'Detekt static analysis'; Action = { Invoke-Gradle @('detekt', '--no-daemon') } })
            $steps.Add(@{ Name = 'Static R8 audit (audit-r8)'; Action = { Invoke-RepoPowerShellScript 'scripts/audit-r8.ps1' @() } })
            $steps.Add(@{ Name = 'Full 21-module JVM unit tests'; Action = { Invoke-Gradle ($fullJvmTestTasks + @('--no-daemon')) } })
            $steps.Add(@{ Name = 'Site canary alert tests'; Action = { & python -m unittest discover -s tools/site-canary/tests } })
            $steps.Add(@{ Name = 'Android Lint (lintDebug)'; Action = { Invoke-Gradle @('lintDebug', '--no-daemon') } })
            $steps.Add(@{ Name = 'Assemble Debug APK'; Action = { Invoke-Gradle @(':app:assembleDebug', '--no-daemon') } })
            $steps.Add(@{ Name = 'Verify Baseline Profile'; Action = { Invoke-Gradle @(':app:verifyBaselineProfile', '--no-daemon') } })
            $steps.Add(@{ Name = 'Compose screenshot verification (Roborazzi)'; Action = { Invoke-Gradle @('verifyRoborazziDebug', '--no-daemon', '--max-workers=2') } })
            $steps.Add(@{ Name = 'Unsigned R8 release shrink preflight'; Action = { Invoke-UnsignedR8Preflight } })
        }
        'Screenshots' {
            if ($RecordScreenshots) {
                $steps.Add(@{ Name = 'Record Compose screenshots (Roborazzi)'; Action = { Invoke-Gradle @('recordRoborazziDebug', '--no-daemon', '--max-workers=2') } })
            } else {
                $steps.Add(@{ Name = 'Verify Compose screenshots (Roborazzi)'; Action = { Invoke-Gradle @('verifyRoborazziDebug', '--no-daemon', '--max-workers=2') } })
            }
        }
    }

    foreach ($step in $steps) {
        Invoke-GateStep -Name $step.Name -Action $step.Action
        if ($script:FailedExitCode -ne 0) {
            Write-GateSummary -Passed $false -ExitCode $script:FailedExitCode
            exit $script:FailedExitCode
        }
    }

    Write-GateSummary -Passed $true -ExitCode 0
    exit 0
} finally {
    Pop-Location
}
