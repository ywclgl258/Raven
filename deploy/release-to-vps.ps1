#Requires -Version 5.1
<#
.SYNOPSIS
    One-click Raven release upload to the official VPS: verify the signed APK, publish the
    update-channel manifest, mirror the APK on the website, and upload the website page.

.DESCRIPTION
    Run from the repository root (or any directory; the script resolves the repo root itself).
    The APK must already be built and signed with the official release certificate. Use -Build
    to run `:app:validateReleaseSigning :app:assembleRelease` first.

    The script never reads, prints, or uploads signing passwords. It only verifies the public
    certificate fingerprint and publishes the APK bytes.

.PARAMETER Apk
    Release APK path. Defaults to app/build/outputs/apk/release/app-release.apk.

.PARAMETER VpsHost
    SSH host/alias for the official website server. Defaults to shizun-vps2 so the host alias
    stays in the developer's SSH config, not in the repository.

.PARAMETER Notes
    Release notes for the update-channel manifest.

.PARAMETER Build
    Build the signed release APK before uploading.

.PARAMETER DryRun
    Validate the release locally and describe the intended publication sequence.

.EXAMPLE
    .\deploy\release-to-vps.ps1 -Build -Notes "本次更新说明"

.EXAMPLE
    .\deploy\release-to-vps.ps1 -Apk .\app\build\outputs\apk\release\app-release.apk -DryRun
#>
[CmdletBinding()]
param(
    [string]$Apk = "",
    [string]$VpsHost = "shizun-vps2",
    [string]$Notes = "",
    [switch]$Build,
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"

function Assert-ReleaseCertificate([string]$report, [string]$expected, [string]$scheme) {
    if ($report -notmatch '(?m)^Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]{64})\s*$') {
        Fail "$scheme certificate digest not found"
    }
    if ($Matches[1].ToUpperInvariant() -ne $expected) { Fail "$scheme certificate does not match releaseCertificate" }
}

function Fail([string]$Message) {
    throw $Message
}

function Get-Prop([string]$Path, [string]$Name) {
    $lines = @(Get-Content -LiteralPath $Path -Encoding UTF8 |
        Where-Object { $_ -cmatch "^\s*$([regex]::Escape($Name))\s*=" })
    if ($lines.Count -ne 1) { Fail "release.properties must contain exactly one $Name" }
    return ($lines[0] -split "=", 2)[1].Trim()
}

function Assert-ReleaseVersion([string]$VersionName, [string]$VersionCode) {
    if ($VersionName -cnotmatch '\A(?:0|[1-9][0-9]{0,9})(?:\.(?:0|[1-9][0-9]{0,9})){2}\z' -or
        @($VersionName.Split('.') | Where-Object { [long]$_ -gt [int]::MaxValue }).Count -gt 0) {
        Fail "release.properties versionName must be a stable major.minor.patch version"
    }
    if ($VersionCode -cnotmatch '\A[1-9][0-9]{0,9}\z' -or [long]$VersionCode -gt [int]::MaxValue) {
        Fail "release.properties versionCode must be a decimal integer from 1 to 2147483647"
    }
}

function New-PrivateStagingDirectory {
    $path = Join-Path ([IO.Path]::GetTempPath()) ("raven-release-" + [Guid]::NewGuid().ToString("N"))
    $security = [Security.AccessControl.DirectorySecurity]::new()
    $security.SetAccessRuleProtection($true, $false)
    $security.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        [Security.Principal.WindowsIdentity]::GetCurrent().User,
        [Security.AccessControl.FileSystemRights]::FullControl,
        [Security.AccessControl.InheritanceFlags]"ContainerInherit, ObjectInherit",
        [Security.AccessControl.PropagationFlags]::None,
        [Security.AccessControl.AccessControlType]::Allow
    ))
    if ($PSVersionTable.PSEdition -eq "Desktop") {
        [IO.Directory]::CreateDirectory($path, $security) | Out-Null
    } else {
        [IO.FileSystemAclExtensions]::Create([IO.DirectoryInfo]::new($path), $security)
    }
    return $path
}

function Copy-ReleaseSnapshot([string]$Source, [string]$Destination) {
    $inputStream = [IO.File]::Open($Source, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    try {
        if ($inputStream.Length -le 0 -or $inputStream.Length -gt 512MB) {
            Fail "APK size must be within the updater's 512 MiB limit"
        }
        $output = [IO.File]::Open($Destination, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
        try { $inputStream.CopyTo($output) } finally { $output.Dispose() }
    } finally {
        $inputStream.Dispose()
    }
}

function Find-BuildTool([string]$Name, [string]$SdkDir) {
    $candidates = Get-ChildItem -LiteralPath (Join-Path $SdkDir "build-tools") -Directory |
        Sort-Object { [version]$_.Name } -Descending |
        ForEach-Object { Join-Path $_.FullName $Name }
    $tool = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $tool) { Fail "Cannot find $Name under $SdkDir\build-tools" }
    return $tool
}

function Get-InlineScriptHash([string]$Html) {
    $scripts = [regex]::Matches($Html, '(?s)<script(?<attrs>[^>]*)>(?<body>.*?)</script>')
    $inline = @($scripts | Where-Object { $_.Groups['attrs'].Value -notmatch '\bsrc\s*=' })
    if ($inline.Count -ne 1) {
        Fail "index.html must contain exactly one inline <script> block; found $($inline.Count)"
    }
    $bytes = [Text.Encoding]::UTF8.GetBytes($inline[0].Groups['body'].Value)
    $sha = [Security.Cryptography.SHA256]::Create()
    try { $digest = $sha.ComputeHash($bytes) } finally { $sha.Dispose() }
    return "sha256-" + [Convert]::ToBase64String($digest)
}

function Assert-WebsiteScriptPolicy([string[]]$Policies, [string]$Hash, [string]$Label) {
    if (-not $Policies) { Fail "$Label has no Content-Security-Policy" }
    foreach ($policy in (($Policies -join ',') -split ',')) {
        $directives = @{}
        foreach ($directive in ($policy -split ';')) {
            $name, $sources = $directive.Trim() -split '\s+', 2
            if ($name -and -not $directives.ContainsKey($name)) { $directives[$name] = $sources }
        }
        $effective = @('script-src-elem', 'script-src', 'default-src') |
            Where-Object { $directives.ContainsKey($_) } | Select-Object -First 1
        if (-not $effective -or ($directives[$effective] -split '\s+') -cnotcontains "'$Hash'") {
            Fail "$Label CSP does not allow the website script $Hash"
        }
    }
}

function Get-WebField([string]$Html, [string]$Pattern, [string]$Label, [switch]$First) {
    $fields = [regex]::Matches($Html, $Pattern, [Text.RegularExpressions.RegexOptions]::Singleline)
    if ($fields.Count -eq 0 -or (-not $First -and $fields.Count -ne 1)) {
        Fail "$Label was missing or ambiguous"
    }
    return $fields[0].Groups[1].Value
}

function Assert-WebLinks([string]$Html, [string[]]$Expected, [string]$Label) {
    $links = @([regex]::Matches($Html, '<a\b[^>]*?\shref\s*=\s*"([^"]*)"[^>]*>') | ForEach-Object {
        [Net.WebUtility]::HtmlDecode($_.Groups[1].Value)
    })
    if ($links.Count -ne $Expected.Count) { Fail "$Label has unexpected links" }
    foreach ($link in $Expected) {
        if ($links -cnotcontains $link) { Fail "$Label must link to $link" }
    }
}

function Assert-WebPage([string]$Html, [string]$Label, [string]$Version, [string]$Sha256) {
    $markup = [regex]::Replace($Html, '(?is)<!--.*?-->|<(script|style)\b[^>]*>.*?</\1\s*>', '')
    $tag = "v$Version"
    $apkName = "Raven-$tag-release.apk"
    $githubRelease = "https://github.com/ywclgl258/Raven/releases"
    $hero = Get-WebField $markup '<section\b[^>]*\sclass="hero"[^>]*>(.*?)</section>' "$Label hero section"
    $heroVersion = Get-WebField $hero '<div\s+class="version"\s*>(.*?)</div>' "$Label hero version"
    if (([Net.WebUtility]::HtmlDecode($heroVersion) -replace '\s+', ' ').Trim() -cne "ANDROID / $tag") {
        Fail "$Label hero must display $tag"
    }

    $download = Get-WebField $markup '<section\b[^>]*\sid="download"[^>]*>(.*?)</section>' "$Label download section"
    $downloadVersion = Get-WebField $download '<div\s+class="version"\s*>(.*?)</div>' "$Label download version"
    if ($downloadVersion -cnotmatch "\A\s*$([regex]::Escape($tag))\s*\u00B7") {
        Fail "$Label download section must display $tag"
    }
    $actions = Get-WebField $download '<div\s+class="actions"\s*>(.*?)</div>' "$Label download actions"
    Assert-WebLinks $actions @("$githubRelease/download/$tag/$apkName", "https://ywclgl258.us.ci/download/$apkName") "$Label APK downloads"

    $changelog = Get-WebField $markup '<section\b[^>]*\sid="changelog"[^>]*>(.*?)</section>' "$Label changelog section"
    $current = Get-WebField $changelog '<details\b[^>]*\sclass="release"[^>]*>(.*?)</details>' "$Label current changelog entry" -First
    $summary = Get-WebField $current '<summary\b[^>]*>(.*?)</summary>' "$Label current changelog summary"
    $changelogVersion = Get-WebField $summary '<span\s+class="version release-version"\s*>(.*?)</span>' "$Label changelog version"
    if ($changelogVersion.Trim() -cne $tag) { Fail "$Label current changelog must display $tag" }
    Assert-WebLinks $current @("$githubRelease/tag/$tag") "$Label current changelog"

    $check = @([regex]::Matches($download, '(?s)<details\b[^>]*>(.*?)</details>') |
        Where-Object { $_.Groups[1].Value -cmatch '<code\b[^>]*\bclass="hash"[^>]*>' })
    if ($check.Count -ne 1) { Fail "$Label checksum section was missing or ambiguous" }
    $checksum = $check[0].Groups[1].Value
    $displayed = Get-WebField $checksum '<code\b[^>]*\bclass="hash"[^>]*>\s*([0-9a-fA-F]{64})\s*</code>' "$Label displayed SHA-256"
    if ($displayed.ToLowerInvariant() -cne $Sha256) {
        Fail "$Label displays SHA-256 $displayed but the verified APK is $Sha256"
    }
    Assert-WebLinks $checksum @("$githubRelease/download/$tag/SHA256SUMS.txt") "$Label checksum download"
}

function Test-ManifestNumber($Value, [long]$Expected) {
    return ($Value -is [int] -or $Value -is [long]) -and $Value -eq $Expected
}

function Assert-UpdateManifest([string]$Content, [string]$Version, [long]$ReleaseId, [long]$Size, [string]$Sha256, [string]$BaseUrl) {
    $manifest = ConvertFrom-Json -InputObject $Content
    if ($manifest.tag_name -cne "v$Version" -or -not (Test-ManifestNumber $manifest.id $ReleaseId) -or
        $manifest.html_url -cne "$BaseUrl/latest" -or
        $manifest.draft -ne $false -or $manifest.prerelease -ne $false) {
        Fail "Published manifest does not describe the expected stable release v$Version"
    }
    $assets = @($manifest.assets)
    if ($assets.Count -ne 1 -or -not (Test-ManifestNumber $assets[0].id $ReleaseId) -or
        -not (Test-ManifestNumber $assets[0].size $Size) -or
        $assets[0].name -cne "Raven-$Version-universal-release.apk" -or
        $assets[0].digest -cne "sha256:$Sha256" -or $assets[0].browser_download_url -cne "$BaseUrl/assets/$ReleaseId") {
        Fail "Published manifest asset does not match the verified APK"
    }
}

$repoRoot = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $repoRoot

$staging = New-PrivateStagingDirectory
$apkReader = $null
$remoteStage = $null
try {
    $releaseFile = Join-Path $staging "release.properties"
    [IO.File]::Copy((Join-Path $repoRoot "release.properties"), $releaseFile)
    $versionName = Get-Prop $releaseFile "versionName"
    $versionCode = Get-Prop $releaseFile "versionCode"
    Assert-ReleaseVersion $versionName $versionCode
    $expectedCert = (Get-Prop $releaseFile "releaseCertificate").Replace(":", "").ToUpperInvariant()
    if ($expectedCert -cnotmatch '\A[0-9A-F]{64}\z') { Fail "releaseCertificate is not a SHA-256 digest" }

    if ($Build) {
        Write-Host "Building signed release APK..."
        & .\gradlew.bat :app:validateReleaseSigning :app:assembleRelease --no-daemon
        if ($LASTEXITCODE -ne 0) { Fail "Gradle release build failed" }
    }

    if (-not $Apk) { $Apk = "app/build/outputs/apk/release/app-release.apk" }
    $apkPath = (Resolve-Path -LiteralPath $Apk).Path
    $stagedApk = Join-Path $staging "release.apk"
    Copy-ReleaseSnapshot $apkPath $stagedApk
    $apkReader = [IO.File]::Open($stagedApk, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)

    $localProperties = Join-Path $repoRoot "local.properties"
    $sdkDir = $env:ANDROID_HOME
    if (-not $sdkDir -and (Test-Path -LiteralPath $localProperties)) {
        $sdkLine = Get-Content -LiteralPath $localProperties |
            Where-Object { $_ -match "^\s*sdk\.dir\s*=" } |
            Select-Object -First 1
        if ($sdkLine) { $sdkDir = ((($sdkLine -split "=", 2)[1].Trim()) -replace '\\:', ':' -replace '\\\\', '\') }
    }
    if (-not $sdkDir) { Fail "ANDROID_HOME is not set and local.properties has no sdk.dir" }

    $aapt2 = Find-BuildTool "aapt2.exe" $sdkDir
    $apksigner = Find-BuildTool "apksigner.bat" $sdkDir
    Write-Host "Verifying package metadata and signature..."
    $badging = & $aapt2 dump badging $stagedApk
    if ($LASTEXITCODE -ne 0) { Fail "aapt2 failed to parse the APK" }
    $packageLine = $badging | Where-Object { $_ -cmatch "^package:" } | Select-Object -First 1
    if ($packageLine -cnotmatch "\sname='com\.raven\.app'(?=\s|$)") { Fail "APK package is not com.raven.app" }
    if ($packageLine -cnotmatch "\sversionCode='$([regex]::Escape($versionCode))'(?=\s|$)") { Fail "APK versionCode does not match release.properties" }
    if ($packageLine -cnotmatch "\sversionName='$([regex]::Escape($versionName))'(?=\s|$)") { Fail "APK versionName does not match release.properties" }

    $verify = (& $apksigner verify --verbose --print-certs $stagedApk 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0) { Fail "apksigner verification failed`n$verify" }
    if ($verify -notmatch "Verified using v2 scheme.*: true") { Fail "APK is missing v2 signature" }
    if ($verify -notmatch "Verified using v3 scheme.*: true") { Fail "APK is missing v3 signature" }
    Assert-ReleaseCertificate $verify $expectedCert "v2/v3"

    $verifyV1 = (& $apksigner verify --verbose --print-certs --min-sdk-version 23 --max-sdk-version 23 $stagedApk 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0) { Fail "apksigner v1 verification failed`n$verifyV1" }
    if ($verifyV1 -notmatch "Verified using v1 scheme.*: true") { Fail "APK is missing v1 signature" }
    Assert-ReleaseCertificate $verifyV1 $expectedCert "v1"

    $sha256 = (Get-FileHash -InputStream $apkReader -Algorithm SHA256).Hash.ToLowerInvariant()
    $size = $apkReader.Length
    $remoteUrl = "https://ywclgl258.us.ci:8443/raven/releases"
    $siteOrigin = "https://ywclgl258.us.ci"
    if (-not $Notes) { $Notes = "Raven v$versionName 正式版更新。" }

    Write-Host "APK: $apkPath"
    Write-Host "Version: $versionName ($versionCode)"
    Write-Host "SHA-256: $sha256"
    Write-Host "Size: $size bytes"
    Write-Host "VPS: $VpsHost"

    $utf8 = [Text.UTF8Encoding]::new($false)
    $notesPath = Join-Path $staging "release-notes.txt"
    [IO.File]::WriteAllText($notesPath, $Notes, $utf8)

    # Upload the same normalized page used for CSP and release validation below.
    $pagePath = Join-Path $repoRoot "deploy/website/index.html"
    $pageHtml = [IO.File]::ReadAllText($pagePath, $utf8)
    $pageHtml = $pageHtml -replace "`r`n", "`n" -replace "`r", "`n"
    Assert-WebPage $pageHtml "deploy/website/index.html" $versionName $sha256
    $inlineHash = Get-InlineScriptHash $pageHtml
    $nginxPath = Join-Path $repoRoot "deploy/website/nginx-raven-website.conf"
    $nginxConf = [IO.File]::ReadAllText($nginxPath, $utf8)
    $configPolicy = [regex]::Match($nginxConf, 'add_header Content-Security-Policy "([^"]+)"').Groups[1].Value
    Assert-WebsiteScriptPolicy $configPolicy $inlineHash "deploy/website/nginx-raven-website.conf"
    $pageUploadPath = Join-Path $staging "index.html"
    [IO.File]::WriteAllText($pageUploadPath, $pageHtml, $utf8)

    $assetManifest = @{}
    foreach ($asset in (Get-ChildItem -LiteralPath (Join-Path $repoRoot "deploy/website/assets") -File)) {
        $assetManifest[$asset.Name] = @{
            size = $asset.Length
            sha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $asset.FullName).Hash.ToLowerInvariant()
        }
    }
    $assetManifestPath = Join-Path $staging "website-assets.json"
    [IO.File]::WriteAllText($assetManifestPath, (ConvertTo-Json -InputObject $assetManifest -Depth 3), $utf8)

    if ($DryRun) {
        Write-Host "`n[DryRun] Stage the verified APK, page, asset hashes, notes, properties and publisher."
        Write-Host "[DryRun] Check served CSP and assets before installing both downloads, replacing the page and finalizing latest."
        return
    }

    $remotePath = @(& ssh -- $VpsHost "mkdir -p -m 0700 /root/raven-update-deploy && mktemp -d /root/raven-update-deploy/release.XXXXXXXXXX")
    if ($LASTEXITCODE -ne 0 -or $remotePath.Count -ne 1 -or
        $remotePath[0] -cnotmatch '\A/root/raven-update-deploy/release\.[A-Za-z0-9]{10}\z') {
        Fail "Cannot create a private VPS staging directory"
    }
    $remoteStage = $remotePath[0]
    $uploadFiles = @(
        $stagedApk, $releaseFile, $notesPath, $pageUploadPath, $assetManifestPath,
        (Join-Path $repoRoot "deploy/update-server/publish_with_notes.py"),
        (Join-Path $repoRoot "deploy/update-server/publish.py")
    )
    Write-Host "Uploading the verified release bundle..."
    & scp -- @uploadFiles "${VpsHost}:$remoteStage/"
    if ($LASTEXITCODE -ne 0) { Fail "scp release bundle failed" }

    $publishCommand = "cd $remoteStage && python3 publish_with_notes.py --notes-file release-notes.txt " +
        "--apk release.apk --release-properties release.properties --expected-sha256 $sha256 " +
        "--web-root /var/www/raven-update/public --base-url $remoteUrl " +
        "--site-root /var/www/raven-site/public --site-page index.html " +
        "--site-origin $siteOrigin --site-assets website-assets.json"
    Write-Host "Publishing the website and update channel..."
    & ssh -- $VpsHost $publishCommand
    if ($LASTEXITCODE -ne 0) { Fail "Remote publication failed; retry with the same release APK" }

    Write-Host "Verifying public endpoints..."
    $manifest = (Invoke-WebRequest -Uri "$remoteUrl/latest" -UseBasicParsing).Content
    Assert-UpdateManifest $manifest $versionName (9000000L + [long]$versionCode) $size $sha256 $remoteUrl
    $websiteResponse = Invoke-WebRequest -Uri "$siteOrigin/" -UseBasicParsing
    Assert-WebsiteScriptPolicy ($websiteResponse.Headers["Content-Security-Policy"]) $inlineHash "Live website"
    if ((Get-InlineScriptHash $websiteResponse.Content) -cne $inlineHash) {
        Fail "Live website script does not match the verified page"
    }
    Assert-WebPage $websiteResponse.Content "Official website" $versionName $sha256

    Write-Host "`nRelease v$versionName published to the update channel and official website."
    Write-Host "Manifest: $remoteUrl/latest"
    Write-Host "Website:  $siteOrigin/"
} finally {
    if ($null -ne $apkReader) { $apkReader.Dispose() }
    Remove-Item -LiteralPath $staging -Recurse -Force -ErrorAction Continue
    if ($remoteStage) {
        & ssh -- $VpsHost "rm -rf -- $remoteStage"
        if ($LASTEXITCODE -ne 0) { Write-Warning "The private VPS staging directory was not cleaned up" }
    }
}
