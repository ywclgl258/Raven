#Requires -Version 5.1
<#
.SYNOPSIS
    Windows 等价实现：按 CI 相同的套件划分与重试语义跑设备端仪器化测试。

.DESCRIPTION
    与 scripts/ci-device-suite.sh 保持同一套语义：
      navigation    -> :app 冒烟类 + :core:database 仪器化
      runtime       -> :app 全部仪器化类（分批，每批 <= AppBatchSize）+ :core:media 仪器化
      isolation-v2 / isolation-v3 -> 独立站点全量离线更新，逐个方法核验结果
      security      -> :core:security 仪器化
      media         -> :core:media 仪器化
      compatibility -> 在旧/新 API 上验证 :app 与正式版站点基础包

    失败类只重试一次；重试通过记为 flaky，再次失败即判失败。
    本脚本不启动模拟器，也不写入、不读取任何凭据；客机内存需 >= 4GB（与 CI 一致）。

.EXAMPLE
    pwsh -File scripts/ci-device-suite.ps1 -Suite runtime
    pwsh -File scripts/ci-device-suite.ps1 -Suite security -AppBatchSize 8
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('navigation', 'runtime', 'security', 'media', 'compatibility', 'isolation-v2', 'isolation-v3')]
    [string] $Suite,

    [int] $AppBatchSize = 11,

    [string] $ReportDir = ''
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $repoRoot

$sdkRoot = $env:ANDROID_SDK_ROOT
if ([string]::IsNullOrWhiteSpace($sdkRoot)) {
    throw 'ANDROID_SDK_ROOT is not set. Point it at the Android SDK that holds platform-tools.'
}
$adb = Join-Path $sdkRoot 'platform-tools/adb.exe'
if (-not (Test-Path $adb)) {
    throw "adb not found at $adb. Set ANDROID_SDK_ROOT to your Android SDK."
}

# Windows PowerShell 5.1 在 param 默认值求值阶段还没有 $PSScriptRoot，默认值延后到脚本体内解析。
if ([string]::IsNullOrWhiteSpace($ReportDir)) {
    $ReportDir = Join-Path $PSScriptRoot '../build/device-instrumentation'
}

if (-not (Test-Path -LiteralPath $ReportDir)) {
    New-Item -ItemType Directory -Force -Path $ReportDir | Out-Null
}
$reportPath = (Resolve-Path -LiteralPath $ReportDir).Path

# Suite map: Module -> 仪器化测试模块；AppMode -> :app 的执行方式。
$suiteConfig = @{
    navigation    = @{ Module = 'database'; AppMode = 'smoke' }
    runtime       = @{ Module = 'media';    AppMode = 'batched' }
    security      = @{ Module = 'security'; AppMode = 'none' }
    media         = @{ Module = 'media';    AppMode = 'none' }
    compatibility = @{ Module = '';         AppMode = 'none' }
    'isolation-v2' = @{ Module = '';        AppMode = 'isolation' }
    'isolation-v3' = @{ Module = '';        AppMode = 'isolation' }
}
$config = $suiteConfig[$Suite]
$module = $config.Module
$appMode = $config.AppMode
$appTestPackage = 'com.raven.app.debug.test'

# Windows PowerShell 5.1 会把原生命令的 stderr 包成 ErrorRecord，在 ErrorActionPreference=Stop
# 下那会变成终止错误。采集 adb 输出时临时降级为 Continue，真实成败仍由退出码与报告判定。
function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]] $Arguments)
    & $adb @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "adb $($Arguments -join ' ') failed with exit code $LASTEXITCODE"
    }
}

# 返回 adb 的原始文本，不混入函数输出流的其它内容。
function Invoke-AdbText {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]] $Arguments)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        return ((& $adb @Arguments 2>&1 | Out-String))
    }
    finally {
        $ErrorActionPreference = $previous
    }
}

# 把 adb 输出落盘并打印，只把退出码作为函数返回值交给调用方判定成败。
# 420 秒硬超时守卫：adb 卡死（instrumentation 挂起等）时终止进程并返回 124，
# 让 Invoke-Instrumentation 的 rc=124/137 分支真正可达，触发 Write-HangDiagnostics。
function Invoke-AdbCapture {
    param(
        [Parameter(ValueFromRemainingArguments = $true)][string[]] $Arguments,
        [string] $OutputPath
    )
    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = $adb
    # 含空白的参数用双引号包住（run-as seed 命令整体是一个参数），其余原样拼接。
    $startInfo.Arguments = ($Arguments | ForEach-Object {
        if ([string]::IsNullOrEmpty($_) -or $_.Contains(' ')) { '"' + $_ + '"' } else { $_ }
    }) -join ' '
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true

    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $startInfo
    if (-not $proc.Start()) {
        throw 'Failed to start adb.'
    }
    $outTask = $proc.StandardOutput.ReadToEndAsync()
    $errTask = $proc.StandardError.ReadToEndAsync()
    try {
        if (-not $proc.WaitForExit(420000)) {
            # 超时：终止 adb（PS7 下连子进程树一起杀），返回 124 与 GNU timeout 语义一致。
            # 部分输出不落盘：挂起诊断由 Write-HangDiagnostics 独立采集。
            try { $proc.Kill($true) } catch { $proc.Kill() }
            Set-Content -LiteralPath $OutputPath -Value '' -Encoding utf8
            return 124
        }
        $text = $outTask.Result + $errTask.Result
        Set-Content -LiteralPath $OutputPath -Value $text -Encoding utf8
        Write-Host $text
        return $proc.ExitCode
    }
    finally {
        $proc.Dispose()
    }
}

function Get-AppTestClasses {
    $root = Join-Path $repoRoot 'app/src/androidTest/kotlin'
    Get-ChildItem -Path $root -Recurse -Filter '*.kt' | ForEach-Object {
        # 仪器化 runner 需要全限定类名，只给简单名会报 ClassNotFoundException。
        $package = (Select-String -Path $_.FullName -Pattern '^package +([A-Za-z0-9_.]+)' |
            Select-Object -First 1).Matches[0].Groups[1].Value
        Select-String -Path $_.FullName -Pattern '^(?:(?:internal|public|open|final)\s+)*class\s+([A-Za-z0-9_]+Test)\b' |
            ForEach-Object { "$package.$($_.Matches[0].Groups[1].Value)" }
    } | Sort-Object -Unique
}

function Test-InstrumentationPassed {
    param([string] $Report)
    if (-not (Test-Path -LiteralPath $Report)) { return $false }
    $lines = @(Get-Content -LiteralPath $Report)
    $ok = @($lines | Where-Object { $_ -match '^OK [(][1-9][0-9]* tests?[)][ ]*$' })
    $code = @($lines | Where-Object { $_ -match '^INSTRUMENTATION_CODE: -1[ ]*$' })
    return ($ok.Count -gt 0) -and ($code.Count -gt 0)
}

function Get-FailedTestClasses {
    param([string] $Report)
    if (-not (Test-Path -LiteralPath $Report)) { return @() }
    $pattern = '^[0-9]+[)][ ]+[^()]+[(](com[.]raven[.]app[A-Za-z0-9_.]*)[)]'
    return @(Get-Content -LiteralPath $Report |
        ForEach-Object { $_.Trim() } |
        Where-Object { $_ -match $pattern } |
        ForEach-Object { ([regex]::Match($_, $pattern)).Groups[1].Value } |
        Sort-Object -Unique)
}

function Write-HangDiagnostics {
    param([string] $Report)
    Write-Host "=== Instrumentation timed out for $Report; capturing device diagnostics ==="
    & $adb shell dumpsys window displays 2>&1 |
        Select-String -Pattern 'mCurrentFocus|mFocusedApp' |
        Out-File -FilePath (Join-Path $reportPath "$Report-window.txt") -Encoding utf8
    $appPid = (Invoke-AdbText shell pidof com.raven.app.debug).Trim().Split(' ')[0]
    "com.raven.app.debug pid=$appPid" |
        Out-File -FilePath (Join-Path $reportPath "$Report-window.txt") -Append -Encoding utf8
    if ($appPid) {
        & $adb shell debuggerd -b $appPid 2>&1 |
            Select-Object -First 120 |
            Out-File -FilePath (Join-Path $reportPath "$Report-traces.txt") -Encoding utf8
    }
    & $adb logcat -d -t 400 -v threadtime 2>&1 |
        Out-File -FilePath (Join-Path $reportPath "$Report-logcat.txt") -Encoding utf8
    & $adb shell am force-stop com.raven.app.debug 2>&1 | Out-Null
}

function Invoke-Instrumentation {
    param(
        [string] $Report,
        [string] $Package,
        [string[]] $ExtraArgs = @()
    )

    $output = Join-Path $reportPath "$Report.txt"
    $runner = "$Package/androidx.test.runner.AndroidJUnitRunner"
    $arguments = @('shell', 'am', 'instrument', '-w', '-r', '-e', 'timeout_msec', '180000') + $ExtraArgs + @($runner)

    $rc = Invoke-AdbCapture @arguments -OutputPath $output

    if ($rc -eq 124 -or $rc -eq 137) {
        Write-HangDiagnostics $Report
        return $false
    }
    if ($Report -like 'isolation-*') {
        if ($rc -ne 0) { return $false }
        $check = @('-B', 'scripts/site-isolation.py', 'check', $output)
        if ($Report -eq 'isolation-legacy') { $check += '--legacy' }
        & python @check | Out-Host
        return ($LASTEXITCODE -eq 0)
    }
    if (Test-InstrumentationPassed $output) {
        return $true
    }

    # 软件渲染的模拟器偶尔丢 UI 事件：只重跑失败类一次，并标记为 flaky；
    # 重复失败仍然判失败。
    $retryClasses = @(Get-FailedTestClasses $output)
    if ($retryClasses.Count -eq 0) {
        return $false
    }
    $retryList = $retryClasses -join ','
    Add-Content -LiteralPath $output -Value "Retrying failed device tests once: $retryList"
    Write-Host "Retrying failed device tests once: $retryList"

    $retryOutput = Join-Path $reportPath "$Report-retry.txt"
    # Preserve method selectors and the flags those tests require on retry.
    $retryArguments = if ($ExtraArgs -match '#') {
        $arguments
    } else {
        @('shell', 'am', 'instrument', '-w', '-r', '-e', 'timeout_msec', '180000', '-e', 'class', $retryList, $runner)
    }
    $retryRc = Invoke-AdbCapture @retryArguments -OutputPath $retryOutput
    if ($retryRc -eq 124 -or $retryRc -eq 137) {
        Write-HangDiagnostics "$Report-retry"
        return $false
    }
    if (Test-InstrumentationPassed $retryOutput) {
        Add-Content -LiteralPath $output -Value "Flaky device tests passed on retry: $retryList"
        Write-Host "Flaky device tests passed on retry: $retryList"
        return $true
    }
    return $false
}

if ($Suite -ne 'runtime' -and $appMode -ne 'isolation') {
    Invoke-Adb shell svc wifi disable | Out-Null
    Invoke-Adb shell svc data disable | Out-Null
}
Invoke-Adb shell settings put global hide_error_dialogs 1 | Out-Null

# 前台 Pixel Launcher 的 ANR 弹窗会抢走测试窗口的输入；把系统错误 UI 移出测试视口。
$displayState = Invoke-AdbText shell dumpsys window displays
if ($displayState -match 'mCurrentFocus=.*Application Not Responding: com[.]google[.]android[.]apps[.]nexuslauncher') {
    & $adb shell am force-stop com.google.android.apps.nexuslauncher | Out-Null
}

# 清空事件缓冲区，保证下面的崩溃/ANR 判定只覆盖本次运行。
& $adb logcat -b events -c 2>&1 | Out-Null

Invoke-Adb install -r -t 'app/build/outputs/apk/debug/app-debug.apk' | Out-Null
Invoke-Adb install -r -t 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk' | Out-Null
# The debug APK loads its own verified assets. Only compatibility also needs the release pin.
$verifyArgs = @('scripts/verify-device-sites.py')
if ($Suite -eq 'compatibility') { $verifyArgs += '--compatibility' }
$base = & python @verifyArgs
if ($LASTEXITCODE -ne 0) { throw 'Site baseline verification failed' }
if ($Suite -eq 'compatibility') {
    $pin = [IO.Path]::GetFileNameWithoutExtension($base)
    $stage = "/data/local/tmp/raven-$pin.dex"
    Invoke-Adb push $base $stage | Out-Null
    try {
        Invoke-Adb shell "run-as com.raven.app.debug sh -c 'mkdir -p no_backup/site-base && cd no_backup/site-base && cat > seed.tmp && chmod 400 seed.tmp && mv -f seed.tmp $pin.dex' < $stage"
    } finally {
        Invoke-Adb shell rm -f $stage
    }
}
if ($module) {
    Invoke-Adb install -r -t "core/$module/build/outputs/apk/androidTest/debug/$module-debug-androidTest.apk" | Out-Null
}

$failed = $false
switch ($Suite) {
    'compatibility' {
        $sdk = (Invoke-Adb shell getprop ro.build.version.sdk | Out-String).Trim()
        if ($sdk -notmatch '^[1-9][0-9]*$') { throw 'Cannot determine device SDK for the compatibility suite' }
        if ([int]$sdk -lt 29) {
            $selectors = & python -B scripts/site-isolation.py selectors --legacy
            if ($LASTEXITCODE -ne 0) { throw 'Cannot select legacy site test' }
            if (-not (Invoke-Instrumentation 'isolation-legacy' $appTestPackage @('-e', 'class', $selectors))) { $failed = $true }
        }
        if (-not (Invoke-Instrumentation 'pinned-base' $appTestPackage @('-e', 'ravenRequirePin', 'true', '-e', 'class', 'com.raven.app.RustTransportAndroidTest#pinnedBasePreservesFrozenVideoRecords,com.raven.app.RustTransportAndroidTest#pinnedAccountReadsUseHostSession'))) { $failed = $true }
        if (-not (Invoke-Instrumentation 'apk-verification' $appTestPackage @('-e', 'class', 'com.raven.app.RavenApkVerificationAndroidTest'))) { $failed = $true }
        if (-not (Invoke-Instrumentation 'offline-gallery' $appTestPackage @('-e', 'class', 'com.raven.app.LanGalleryImportAndroidTest'))) { $failed = $true }
    }
    default {
        if ($appMode -eq 'isolation') {
            $selectors = & python -B scripts/site-isolation.py selectors
            if ($LASTEXITCODE -ne 0) { throw 'Cannot select site tests' }
            $schema = $Suite.Substring('isolation-v'.Length)
            if (-not (Invoke-Instrumentation $Suite $appTestPackage @('-e', 'ravenIsolationSchema', $schema, '-e', 'class', $selectors))) { $failed = $true }
        }
        elseif ($appMode -eq 'smoke') {
            if (-not (Invoke-Instrumentation "$Suite-smoke" $appTestPackage @('-e', 'class', 'com.raven.app.RavenSmokeAndroidTest'))) { $failed = $true }
        }
        elseif ($appMode -eq 'batched') {
            # 单次跑完 :app 全套会在软件渲染镜像上于第 56 个用例附近崩掉模拟器，
            # 因此按类分组执行，保证「声明了但从未执行」的用例不再出现。
            $batch = @()
            $index = 0
            $classes = @(Get-AppTestClasses)
            if ($classes.Count -eq 0) { throw 'No app instrumentation tests found' }
            foreach ($cls in $classes) {
                $batch += $cls
                if ($batch.Count -ge $AppBatchSize) {
                    $index++
                    if (-not (Invoke-Instrumentation "app-batch-$index" $appTestPackage @('-e', 'class', ($batch -join ',')))) { $failed = $true; break }
                    $batch = @()
                }
            }
            if ((-not $failed) -and $batch.Count -gt 0) {
                $index++
                if (-not (Invoke-Instrumentation "app-batch-$index" $appTestPackage @('-e', 'class', ($batch -join ',')))) { $failed = $true }
            }
            Write-Host "Executed $index :app instrumentation batches (max $AppBatchSize classes each)"
        }
        if ($module) {
            if (-not (Invoke-Instrumentation $module "com.raven.app.core.$module.test")) { $failed = $true }
        }
    }
}

# 独立核对 Raven 自身的崩溃 / ANR 事件，不能只看 instrumentation 的退出码。
& $adb logcat -b events -d -v threadtime 2>&1 |
    Out-File -FilePath (Join-Path $reportPath 'app-events.txt') -Encoding utf8
$crashed = Select-String -Path (Join-Path $reportPath 'app-events.txt') -Pattern 'am_(anr|crash)[ ]*:[ ]*[[][0-9]+,[0-9]+,com[.]raven[.]app([.,:])'
if ($crashed) {
    Write-Host 'Raven process crashed or stopped responding during the device suite'
    $failed = $true
}

# 退出前保留 Raven 自身的诊断日志，便于复盘失败批次。
& $adb logcat -d -s RAVEN_DIAG:I 2>&1 |
    Out-File -FilePath (Join-Path $reportPath 'raven-diagnostics.txt') -Encoding utf8

if ($failed) {
    Write-Error "Device suite '$Suite' failed. Reports: $reportPath"
    exit 1
}
Write-Host "Device suite '$Suite' passed. Reports: $reportPath"
exit 0
