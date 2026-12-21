# Check the 19 operation IDs that missed 35 times on the original ARM64 run.
# Keep fixtures, live desktop and Android evidence separate. No URLs or bodies in output.
[CmdletBinding(DefaultParameterSetName='Fixtures')]
param(
    [Parameter(Mandatory, ParameterSetName='Device')][switch]$RunDevice,
    [Parameter(ParameterSetName='Device')][switch]$SkipExHentai,
    [Parameter(Mandatory, ParameterSetName='Saved')][string]$DeviceReport,
    [Parameter(Mandatory, ParameterSetName='Desktop')][string[]]$PublicReport,
    [Parameter(ParameterSetName='Fixtures')][switch]$Fixtures,
    [Parameter(ParameterSetName='Device')][Parameter(ParameterSetName='Saved')][switch]$StrictTransport,
    [switch]$Strict
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath "$PSScriptRoot/../..").Path
$previous = [ordered]@{
    '4'=1; '33'=3; '171'=1; '172'=1; '192'=2; '193'=1; '222'=4; '224'=1; '227'=2
    '320'=1; '358'=4; '359'=1; '360'=3; '363'=5; '364'=1; '369'=1; '370'=1; '372'=1; '387'=1
}
$counts = @{}
function Add-SiteCount([string]$op, [int]$returned, [int]$missing, [int]$rejected, [int]$clean) {
    $id = [int]$op
    if ($id -notin (1..4 + 13..15 + 30..39 + 44..49 + 100..339 + 350..399 + 420..429)) { return }
    if (!$counts.ContainsKey($op)) {
        $counts[$op] = [pscustomobject]@{
            Op=$id; Previous=$previous[$op]; Returned=0; Missing=0; Rejected=0; CleanTests=0
        }
    }
    $row = $counts[$op]
    $row.Returned += $returned
    $row.Missing += $missing
    $row.Rejected += $rejected
    $row.CleanTests += $clean
}
foreach ($op in $previous.Keys) { Add-SiteCount $op 0 0 0 0 }
$mode = $PSCmdlet.ParameterSetName
if ($RunDevice) {
    $abi = (& adb shell getprop ro.product.cpu.abilist) -join ''
    if ($LASTEXITCODE -ne 0 -or $abi -notmatch 'arm64-v8a') { throw 'No authorized ARM64 device selected' }
    $dir = New-Item -ItemType Directory -Force "$root/build/device-instrumentation/rust-next"
    $DeviceReport = Join-Path $dir.FullName ("live-{0}.txt" -f (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    $arguments = @('shell','am','instrument','-w','-r','-e','class','com.raven.app.LiveSiteTimingAndroidTest',
        '-e','ravenMetrics','true','-e','ravenSource','base','-e','ravenSites','all')
    if ($Strict) { $arguments += @('-e','ravenStrictNative','true') }
    if ($SkipExHentai) { $arguments += @('-e','ravenSkipExHentai','true') }
    $arguments += 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
    & adb @arguments | Where-Object {
        $_ -match '^INSTRUMENTATION_STATUS: raven(Timing|Native|Window|Rejected|Read|Api)=' -or
        $_ -match '^(OK \(|Tests run:|Time: |INSTRUMENTATION_CODE:)'
    } | Set-Content -LiteralPath $DeviceReport -Encoding utf8
    Write-Host "Device report $DeviceReport"
    if ($LASTEXITCODE -ne 0) { throw 'Android instrumentation interrupted' }
}

$completed = $true
if ($DeviceReport) {
    $lines = @(Get-Content -LiteralPath $DeviceReport)
    $completed = ($lines -match '^OK \(1 test\)$').Count -eq 1 -and
        ($lines -match '^INSTRUMENTATION_CODE: -1$').Count -eq 1 -and
        !($lines -match '^(FAILURES|INSTRUMENTATION_FAILED|Tests run:)')
    $operations = @{}
    $cancelled = 0
    $active = 0
    $bodySuccess = 0
    $httpsSuccess = 0
    foreach ($line in $lines) {
        if ($line -match '^INSTRUMENTATION_STATUS: ravenNative=(\d+)\|(\d+)\|(\d+)$') {
            if ($operations.ContainsKey($Matches[1])) { throw "Duplicate native operation $($Matches[1])" }
            $operations[$Matches[1]] = [int]$Matches[3]
            if ($Matches[1] -eq '802') { $bodySuccess = [int]$Matches[2] }
            if ($Matches[1] -eq '811') { $httpsSuccess = [int]$Matches[2] }
            Add-SiteCount $Matches[1] $Matches[2] $Matches[3] 0 0
        } elseif ($line -match '^INSTRUMENTATION_STATUS: ravenRejected=(\d+)\|(\d+)$') {
            Add-SiteCount $Matches[1] 0 0 $Matches[2] 0
        } elseif ($line -match '^INSTRUMENTATION_STATUS: ravenRead=[a-z0-9_-]+\|[A-Z]+\|[A-Z]+\|\d\|(true|false)\|(true|false)\|[a-z]+\|([1-9]\d*)$') {
            if ($Matches[1] -eq 'true' -and $Matches[2] -eq 'true') {
                $cancelled += [int]$Matches[3]
            } else {
                $active += [int]$Matches[3]
            }
        } elseif ($line -match 'raven(Native|Rejected|Read)=') {
            throw 'Malformed device counter'
        }
    }
    if ($operations.ContainsKey('811')) {
        $httpsCancelled = [int]$operations['812']
        $httpsFailures = [int]$operations['811'] - $httpsCancelled
        Write-Host "Rust HTTPS completed=$httpsSuccess cancelled=$httpsCancelled otherFailures=$httpsFailures"
        if ($StrictTransport -and $httpsFailures -ne 0) { throw 'Rust HTTPS failed or cancellation counters inconsistent' }
    }
    if ($operations.ContainsKey('802')) {
        $interrupted = $operations['802']
        $limit = [int]$operations['807']
        $guard = [int]$operations['808']
        $read = [int]$operations['809']
        $length = [int]$operations['810']
        $other = $interrupted - $limit - $guard - $read - $length
        if ($other -lt 0) { throw 'Inconsistent response body counters' }
        Write-Host "HTTP completed=$bodySuccess interrupted=$interrupted limit=$limit guard=$guard stream=$read length=$length unclassified=$other"
        Write-Host "Observed IO errors after caller and call cancellation=$cancelled activeOrUnconfirmed=$active"
        if ($StrictTransport -and (($bodySuccess + $httpsSuccess) -le 0 -or $active -or $limit -or $length -or $other -or $read -ne $cancelled)) {
            throw 'HTTP response failure or inconsistent cancellation evidence'
        }
    } elseif ($StrictTransport -and $httpsSuccess -le 0) {
        throw 'No HTTP body counters found'
    }
} elseif ($PublicReport) {
    foreach ($line in Get-Content -LiteralPath $PublicReport) {
        foreach ($item in [regex]::Matches($line, '(?:^| )(\d+)=(\d+)/(\d+)/(\d+)(?= |$)')) {
            Add-SiteCount $item.Groups[1].Value $item.Groups[2].Value $item.Groups[3].Value $item.Groups[4].Value 0
        }
    }
} else {
    foreach ($site in 'audio','comic','gallery','novel','video') {
        $lines = @(Get-Content -LiteralPath "$root/sites/$site/build/native-tests/result.txt")
        if ($lines[0] -notmatch '^ran=[1-9]\d* .* failed=0$' -or $lines.Count -le 1) {
            throw "Missing successful -Praven.nativeCoverage=true test run for $site"
        }
        foreach ($line in $lines) {
            if ($line -match '^op=(\d+) cleanTests=(\d+) returned=(\d+) missing=(\d+) rejected=(\d+)$') {
                Add-SiteCount $Matches[1] $Matches[3] $Matches[4] $Matches[5] $Matches[2]
            }
        }
    }
}
$target = @($previous.Keys | ForEach-Object { $counts[$_] })
$all = @($counts.Values)
$bad = @($all | Where-Object { $_.Missing -or $_.Rejected })
$absent = @($target | Where-Object {
    if ($mode -eq 'Fixtures') { !$_.CleanTests } else { $_.Returned -le $_.Rejected }
})
$target | Format-Table -AutoSize | Out-Host
$missing = ($all | Measure-Object Missing -Sum).Sum
$rejected = ($all | Measure-Object Rejected -Sum).Sum
$executed = @($all | Where-Object { $_.Returned -or $_.Missing })
Write-Host "Site operations=$($executed.Count) returned=$(($all | Measure-Object Returned -Sum).Sum) targetReturned=$(($target | Measure-Object Returned -Sum).Sum)"
Write-Host "$mode covered=$($target.Count - $absent.Count)/$($target.Count) previous=$(($target | Measure-Object Previous -Sum).Sum) allMissing=$missing allRejected=$rejected"
if ($absent.Count) { Write-Host "No complete return for operations $($absent.Op -join ',')" }
if ($bad.Count) { Write-Host "Operations with misses or rejections $(($bad.Op | Sort-Object) -join ',')" }
if (!$completed) { throw 'Android test did not finish successfully' }
if ($Strict -and ($absent.Count -or ($mode -ne 'Fixtures' -and $bad.Count))) {
    throw 'Insufficient native coverage. Inspect the missing, rejected and unexercised operations.'
}
