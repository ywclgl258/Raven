param(
    [string]$VpsHost = "shizun-vps2",
    [string]$ModelDir = (Join-Path $PSScriptRoot "models")
)

$ErrorActionPreference = "Stop"
$remoteDir = "/var/www/raven-update/public/raven/releases/assets/models"
$baseUrl = "https://ywclgl258.us.ci:8443/raven/releases/assets/models"

if (!(Test-Path -LiteralPath $ModelDir)) {
    throw "Model directory not found: $ModelDir"
}
$files = Get-ChildItem -LiteralPath $ModelDir -File -Recurse | Where-Object {
    $_.Extension -in @(".zip", ".json", ".txt", ".so")
}
if ($files.Count -eq 0) { throw "No model packages to upload in $ModelDir" }

Write-Host "Verifying model packages..."
foreach ($file in $files) {
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash
    Write-Host ("  {0}  {1}  {2} bytes" -f $hash, $file.Name, $file.Length)
}

& ssh -- $VpsHost "mkdir -p -m 0755 $remoteDir"
if ($LASTEXITCODE -ne 0) { throw "ssh failed" }

Write-Host "Uploading to ${VpsHost}:$remoteDir ..."
& scp -- $files.FullName "${VpsHost}:$remoteDir/"
if ($LASTEXITCODE -ne 0) { throw "scp failed" }

& ssh -- $VpsHost "chmod 0644 $remoteDir/* && sha256sum $remoteDir/*.zip $remoteDir/*.so"
if ($LASTEXITCODE -ne 0) { throw "remote chmod/hash failed" }

Write-Host "Verifying public endpoints..."
foreach ($file in ($files | Where-Object { $_.Extension -eq ".zip" })) {
    $uri = "$baseUrl/$($file.Name)".Replace("\\", "/")
    try {
        $response = Invoke-WebRequest -Uri $uri -Method Head -TimeoutSec 20 -UseBasicParsing
        Write-Host ("  HEAD {0} {1}" -f $response.StatusCode, $uri)
    } catch {
        Write-Warning "HEAD failed for $uri : $($_.Exception.Message)"
    }
}
Write-Host "Done. Model manifest: $baseUrl/manifest.json"
