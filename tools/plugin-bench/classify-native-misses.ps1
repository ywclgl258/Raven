# Classify every native miss and declined frame by the test method that caused it.
# A miss means the native call returned no frame. It is either a negative fixture where the
# native side declines by design, a test that mixes a positive and a negative path, or a
# valid input the native side declines while the Kotlin path still takes over.
[CmdletBinding()]
param(
    [string]$Root = '',
    [string]$OutFile = ''
)

$ErrorActionPreference = 'Stop'
if (-not $Root) { $Root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path }
$Root = (Resolve-Path -LiteralPath $Root).Path
if (-not $OutFile) { $OutFile = Join-Path $Root 'build/rust-acceptance/P0/miss-attribution.csv' }

# Test methods whose name states that a rejection, an empty page or a malformed input is expected.
$negative = 'reject|empty|fail|loud|error|invalid|missing|unknown|malformed|never|cannot|without|wrong|absent|null|broken|unsupported|foreign|truncated|exceed|damag|incomplete|notAn|notan|challenge|forbidden|unlisted|payment|partial|seam|subpage'

$sitesRoot = (Join-Path $Root 'sites').TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
$rows = @()
Get-ChildItem $sitesRoot -Recurse -Filter 'result.txt' -ErrorAction SilentlyContinue |
    Where-Object { $_.FullName -match 'native-tests' } |
    ForEach-Object {
        $relative = if ($_.FullName.StartsWith($sitesRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
            $_.FullName.Substring($sitesRoot.Length)
        } else {
            throw "Unexpected path outside sites root ($sitesRoot): $($_.FullName)"
        }
        $module = $relative.Split([char[]]@('\', '/'), [System.StringSplitOptions]::RemoveEmptyEntries)[0]
        Get-Content $_.FullName | Select-String -Pattern '^source=' | ForEach-Object {
            $line = $_.Line.Trim()
            $parts = ($line -replace '^source=', '') -split '\|'
            $rows += [pscustomobject]@{
                Module = $module
                Kind = $parts[0]
                Op = [int]$parts[1]
                Class = ($parts[2] -split '#')[0]
                Method = ($parts[2] -split '#')[1]
                Count = [int](($line -split 'count=')[1])
            }
        }
    }

$success = @{}
$rows | Where-Object { $_.Kind -eq 'ok' } | ForEach-Object { $success["$($_.Method)|$($_.Op)"] = $_.Count }

$classified = @()
foreach ($row in ($rows | Where-Object { $_.Kind -ne 'ok' })) {
    $key = "$($row.Method)|$($row.Op)"
    $reason = if ($row.Kind -eq 'decline') {
        '帧到达但被拒绝（负例夹具）'
    } elseif ($success.ContainsKey($key)) {
        '同一测试内正负混合'
    } elseif ($row.Method -match $negative) {
        '负例夹具：原生按契约拒绝'
    } else {
        '原生拒绝且 Kotlin 仍接管（待迁）'
    }
    $classified += [pscustomobject][ordered]@{
        模块 = $row.Module
        类型 = $row.Kind
        操作号 = $row.Op
        次数 = $row.Count
        分类 = $reason
        测试类 = $row.Class
        测试方法 = $row.Method
    }
}

$classified | Sort-Object 操作号, 次数 -Descending | Export-Csv -LiteralPath $OutFile -NoTypeInformation -Encoding utf8
$summary = $classified | Group-Object 分类 | Sort-Object Name | ForEach-Object {
    [pscustomobject]@{
        分类 = $_.Name
        来源数 = $_.Count
        次数 = ($_.Group | Measure-Object 次数 -Sum).Sum
    }
}
$summary | Format-Table -AutoSize | Out-Host
Write-Host ("操作号数={0} 来源数={1} 总次数={2} -> {3}" -f
    ($classified | Select-Object -ExpandProperty 操作号 -Unique).Count,
    $classified.Count,
    ($classified | Measure-Object 次数 -Sum).Sum,
    $OutFile)
Write-Host '待迁清单（原生拒绝但 Kotlin 仍接管）：'
$classified | Where-Object { $_.分类 -like '原生拒绝*' } | Sort-Object 操作号 |
    ForEach-Object { '  op={0,4} n={1,3}  {2}#{3}' -f $_.操作号, $_.次数, $_.测试类, $_.测试方法 }
