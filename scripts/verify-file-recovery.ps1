[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$Adb = 'adb'
)

$ErrorActionPreference = 'Stop'
$package = 'com.raven.app.core.media.test'
$runner = "$package/androidx.test.runner.AndroidJUnitRunner"
$method = 'com.raven.app.core.media.download.file.FileDownloadRestartAndroidTest#recoverAtFileCheckpoints'

function Invoke-RecoveryAdb {
    $lines = & $Adb -s $Serial @args 2>&1
    if ($LASTEXITCODE -ne 0) { throw ($lines -join [Environment]::NewLine) }
    return ($lines -join [Environment]::NewLine).Trim()
}

if ((Invoke-RecoveryAdb get-state) -ne 'device') { throw 'The selected device is unavailable.' }
if ((Invoke-RecoveryAdb shell pm list instrumentation) -notmatch [regex]::Escape("instrumentation:$runner (target=$package)")) {
    throw 'Install the standalone :core:media Debug instrumentation APK first.'
}
foreach ($checkpoint in 'HALF', 'VERIFIED', 'PUBLISHED', 'HTTP') {
    if ($checkpoint -eq 'HTTP') {
        $method = 'com.raven.app.core.media.download.file.AudioFileDownloadSourceStreamingAndroidTest#resumeAcrossProcessDeath'
    }
    $marker = "files/restart-$checkpoint/checkpoint"
    $selection = @('-e', 'class', $method, '-e', 'checkpoint', $checkpoint)
    $started = Invoke-RecoveryAdb shell am instrument -r @selection -e recoveryMode interrupt $runner
    if ($started -match 'Error|Exception|FAILED') { throw $started }
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    $testPid = ''
    try {
        do {
            Start-Sleep -Milliseconds 250
            $stagePid = & $Adb -s $Serial shell run-as $package cat $marker 2>$null
            if ($LASTEXITCODE -ne 0 -or "$stagePid" -notmatch '^\d+$') { continue }
            $running = & $Adb -s $Serial shell pidof $package
            if ($LASTEXITCODE -eq 0 -and "$stagePid" -eq "$running") {
                $testPid = $stagePid
                break
            }
        } while ([DateTime]::UtcNow -lt $deadline)
        if (-not $testPid) { throw "No checkpoint reached for $checkpoint in the test process." }
    } finally {
        # Never stop the main application or its Debug variant.
        Invoke-RecoveryAdb shell am force-stop $package | Out-Null
    }
    $result = Invoke-RecoveryAdb shell am instrument -w -r @selection -e recoveryMode recover $runner
    Write-Output $result
    if ($result -notmatch 'OK \(1 tests?\)' -or $result -notmatch 'INSTRUMENTATION_CODE: -1' -or
        $result -match 'INSTRUMENTATION_STATUS_CODE: -[1-4]') {
        throw "Restart verification failed at $checkpoint"
    }
    if ($checkpoint -eq 'HTTP') {
        if ($result -notmatch "ravenTransfer=$testPid/(\d+)/([1-9]\d*)/600000" -or
            $Matches[1] -eq $testPid -or [int]$Matches[2] -gt 300000) {
            throw 'Unexpected HTTP transfer process or resume offset.'
        }
    }
    Write-Output "PASS $checkpoint, stopped PID $testPid, recovered exactly once in a new process."
}
