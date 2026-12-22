<#
.SYNOPSIS
    Publish a WinWell Windows release to https://zp.ntutn.top/ (Updater Server).

.DESCRIPTION
    Supports both R2 direct upload (default) and external download URL mode.
    Follows the https://zp.ntutn.top/api specification:
      - Computes exact file size and SHA-256 checksum
      - Persists Idempotency-Key and raw JSON request bytes in StateDir for safe retries
      - Never logs PUBLISH_TOKEN or presigned R2 upload URLs
      - Never sends Authorization header to presigned R2 upload URLs

.EXAMPLE
    # Build MSI and publish to R2 using PUBLISH_TOKEN from environment
    $env:PUBLISH_TOKEN = "your-token"
    .\scripts\publish-release.ps1 -Build -Notes "Initial release"

.EXAMPLE
    # Publish an already-built MSI with release notes from a file
    $env:PUBLISH_TOKEN = "your-token"
    .\scripts\publish-release.ps1 -FilePath .\build\compose\binaries\main-release\msi\WinWell-1.0.0.msi -NotesFile .\RELEASE_NOTES.md
#>
[CmdletBinding()]
param(
    [string]$FilePath,
    [switch]$Build,
    [string]$BaseUrl,
    [string]$Software,
    [string]$PackageType,
    [string]$VersionName,
    [long]$VersionCode = 0,
    [ValidateSet("X86_64", "ARM64")]
    [string]$Arch = "X86_64",
    [string]$Title,
    [string]$PackageName,
    [string]$Notes,
    [string]$NotesFile,
    [string]$ExternalUrl,
    [string]$StateDir,
    [switch]$DryRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

function Read-GradleProperties {
    param([string]$Path)
    $map = @{}
    if (Test-Path $Path) {
        foreach ($line in Get-Content -Path $Path -Encoding UTF8) {
            $trimmed = $line.Trim()
            if (-not $trimmed -or $trimmed.StartsWith("#") -or $trimmed.StartsWith("!")) { continue }
            $idx = $trimmed.IndexOf("=")
            if ($idx -gt 0) {
                $k = $trimmed.Substring(0, $idx).Trim()
                $v = $trimmed.Substring($idx + 1).Trim()
                $map[$k] = $v
            }
        }
    }
    return $map
}

$props = Read-GradleProperties (Join-Path $repoRoot "gradle.properties")
$localProps = Read-GradleProperties (Join-Path $repoRoot "local.properties")

if (-not $BaseUrl) { $BaseUrl = if ($props.ContainsKey("winwell.updater.baseUrl")) { $props["winwell.updater.baseUrl"] } else { "https://zp.ntutn.top" } }
$BaseUrl = $BaseUrl.TrimEnd("/")
if (-not $Software) { $Software = if ($props.ContainsKey("winwell.updater.software")) { $props["winwell.updater.software"] } else { "winwell" } }
if (-not $PackageType) { $PackageType = if ($props.ContainsKey("winwell.updater.packageType")) { $props["winwell.updater.packageType"] } else { "msi" } }
if (-not $VersionName) { $VersionName = if ($props.ContainsKey("winwell.versionName")) { $props["winwell.versionName"] } else { "1.0.0" } }
if ($VersionCode -le 0) {
    $VersionCode = if ($props.ContainsKey("winwell.versionCode")) { [long]$props["winwell.versionCode"] } else { 1L }
}
if ($VersionCode -le 0) { throw "VersionCode must be a positive integer." }

if (-not $Title) { $Title = "WinWell $VersionName" }
if (-not $PackageName) { $PackageName = "WinWell $VersionName Windows $Arch $($PackageType.ToUpperInvariant())" }

if ($Build) {
    Write-Host "Building WinWell release MSI ($VersionName / versionCode=$VersionCode)..."
    Push-Location $repoRoot
    try {
        & .\gradlew.bat packageReleaseMsi "-Pwinwell.versionName=$VersionName" "-Pwinwell.versionCode=$VersionCode"
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

if (-not $FilePath) {
    $msiDir = Join-Path $repoRoot "build\compose\binaries\main-release\msi"
    if (-not (Test-Path $msiDir)) {
        throw "No -FilePath specified and $msiDir does not exist. Pass -Build or -FilePath."
    }
    $candidate = Get-ChildItem -Path $msiDir -Filter "*.msi" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $candidate) {
        throw "No .msi found in $msiDir. Pass -Build or -FilePath."
    }
    $FilePath = $candidate.FullName
}

$resolvedFile = (Resolve-Path $FilePath).Path
$fileInfo = Get-Item $resolvedFile
$fileSizeStr = $fileInfo.Length.ToString([System.Globalization.CultureInfo]::InvariantCulture)
$sha256 = (Get-FileHash -Path $resolvedFile -Algorithm SHA256).Hash.ToLowerInvariant()

$notesText = $null
if ($NotesFile) {
    $notesText = (Get-Content -Path $NotesFile -Raw -Encoding UTF8).Trim()
} elseif ($Notes) {
    $notesText = $Notes.Trim()
}

if (-not $StateDir) {
    $StateDir = Join-Path $repoRoot "build\publish-state\$VersionName-$VersionCode-$Arch"
}
New-Item -ItemType Directory -Path $StateDir -Force | Out-Null

function Get-OrCreateKey {
    param([string]$KeyPath)
    if (Test-Path $KeyPath) {
        return (Get-Content -Path $KeyPath -Raw -Encoding UTF8).Trim()
    }
    $newKey = [guid]::NewGuid().ToString()
    [System.IO.File]::WriteAllText($KeyPath, $newKey, (New-Object System.Text.UTF8Encoding($false)))
    return $newKey
}

function Write-Utf8NoBom {
    param([string]$Path, [string]$Text)
    [System.IO.File]::WriteAllText($Path, $Text, (New-Object System.Text.UTF8Encoding($false)))
}

function Invoke-UpdaterJsonApi {
    param(
        [string]$Method,
        [string]$Url,
        [string]$Token,
        [string]$BodyPath,
        [string]$IdempotencyKey
    )
    $headersFile = [System.IO.Path]::GetTempFileName()
    $responseFile = [System.IO.Path]::GetTempFileName()
    try {
        $curlArgs = @(
            "-sS",
            "-X", $Method,
            "-D", $headersFile,
            "-o", $responseFile,
            "-w", "%{http_code}",
            "-H", "Authorization: Bearer $Token"
        )
        if ($BodyPath) {
            $curlArgs += @("-H", "Content-Type: application/json", "--data-binary", "@$BodyPath")
        }
        if ($IdempotencyKey) {
            $curlArgs += @("-H", "Idempotency-Key: $IdempotencyKey")
        }
        $curlArgs += $Url

        $statusCodeStr = & curl.exe @curlArgs
        if ($LASTEXITCODE -ne 0) {
            throw "curl.exe failed with exit code $LASTEXITCODE for $Method $Url"
        }
        $statusCode = [int]$statusCodeStr.Trim()
        $rawHeaders = if (Test-Path $headersFile) { Get-Content -Path $headersFile -Raw -Encoding UTF8 } else { "" }
        $rawBody = if (Test-Path $responseFile) { Get-Content -Path $responseFile -Raw -Encoding UTF8 } else { "" }

        $retryAfter = $null
        if ($rawHeaders -match "(?im)^Retry-After:\s*(\d+)") {
            $retryAfter = [int]$Matches[1]
        }

        return [PSCustomObject]@{
            StatusCode = $statusCode
            Body       = $rawBody
            RetryAfter = $retryAfter
        }
    } finally {
        Remove-Item -Path $headersFile, $responseFile -ErrorAction SilentlyContinue
    }
}

Write-Host "Release summary:"
Write-Host "  BaseUrl     : $BaseUrl"
Write-Host "  Software    : $Software"
Write-Host "  Title       : $Title"
Write-Host "  Version     : $VersionName (versionCode=$VersionCode)"
Write-Host "  Target      : Windows / $Arch ($PackageType)"
Write-Host "  File        : $($fileInfo.Name) ($fileSizeStr bytes)"
Write-Host "  SHA-256     : $sha256"
Write-Host "  Mode        : $(if ($ExternalUrl) { 'external' } else { 'r2' })"
Write-Host "  StateDir    : $StateDir"

if ($DryRun) {
    Write-Host "[DryRun] Skipping network calls."
    exit 0
}

$token = $env:PUBLISH_TOKEN
if ([string]::IsNullOrWhiteSpace($token)) {
    if ($localProps.ContainsKey("winwell.updater.publishToken")) {
        $token = $localProps["winwell.updater.publishToken"]
    } elseif ($localProps.ContainsKey("PUBLISH_TOKEN")) {
        $token = $localProps["PUBLISH_TOKEN"]
    }
}
if ([string]::IsNullOrWhiteSpace($token) -or $token -eq "REPLACE_WITH_YOUR_PUBLISH_TOKEN") {
    throw "Publish token is required. Set PUBLISH_TOKEN env var or replace winwell.updater.publishToken in local.properties."
}

$packageObj = [ordered]@{
    name        = $PackageName
    packageType = $PackageType
    versionCode = $VersionCode.ToString([System.Globalization.CultureInfo]::InvariantCulture)
    versionName = $VersionName
    targets     = @(
        [ordered]@{
            os   = "Windows"
            arch = $Arch
        }
    )
}

if ($ExternalUrl) {
    $packageObj["source"] = "external"
    $packageObj["downloadUrl"] = $ExternalUrl
    $packageObj["packageSize"] = $fileSizeStr
    $packageObj["checksumAlgorithm"] = "sha256"
    $packageObj["checksumValue"] = $sha256
} else {
    # Step 1: Register R2 upload
    $uploadJsonPath = Join-Path $StateDir "upload.json"
    $uploadKeyPath = Join-Path $StateDir "upload.key"
    $uploadGrantPath = Join-Path $StateDir "upload-grant.json"

    if (-not (Test-Path $uploadJsonPath)) {
        $uploadPayload = [ordered]@{
            filename          = $fileInfo.Name
            size              = $fileSizeStr
            checksumAlgorithm = "sha256"
            checksumValue     = $sha256
        }
        Write-Utf8NoBom -Path $uploadJsonPath -Text ($uploadPayload | ConvertTo-Json -Depth 5 -Compress)
    }
    $uploadKey = Get-OrCreateKey -KeyPath $uploadKeyPath

    Write-Host "[1/4] Registering R2 upload..."
    $regResp = Invoke-UpdaterJsonApi -Method "POST" `
        -Url "$BaseUrl/api/v1/publish/$Software/uploads" `
        -Token $token `
        -BodyPath $uploadJsonPath `
        -IdempotencyKey $uploadKey

    if ($regResp.StatusCode -notin @(200, 201)) {
        throw "Upload registration failed (HTTP $($regResp.StatusCode)): $($regResp.Body)"
    }
    Write-Utf8NoBom -Path $uploadGrantPath -Text $regResp.Body
    $grant = $regResp.Body | ConvertFrom-Json
    $uploadId = $grant.uploadId
    $uploadUrl = $grant.uploadUrl
    $uploadContentType = $grant.headers.'Content-Type'
    if (-not $uploadContentType) { $uploadContentType = "application/octet-stream" }

    Write-Host "  Registered uploadId=$uploadId (status=$($grant.status))"

    # Step 2: Direct PUT to presigned R2 URL (NO Authorization header, NO redirects, NO URL logging)
    if ($grant.status -eq "ISSUED") {
        Write-Host "[2/4] Uploading file directly to R2..."
        $putRespFile = [System.IO.Path]::GetTempFileName()
        try {
            $putStatus = & curl.exe -sS --request PUT `
                -o $putRespFile `
                -w "%{http_code}" `
                -H "Content-Type: $uploadContentType" `
                --upload-file $resolvedFile `
                $uploadUrl
            if ($LASTEXITCODE -ne 0) {
                throw "R2 PUT upload failed with curl exit code $LASTEXITCODE"
            }
            $putCode = [int]$putStatus.Trim()
            if ($putCode -lt 200 -or $putCode -ge 300) {
                $putErr = if (Test-Path $putRespFile) { Get-Content -Path $putRespFile -Raw -Encoding UTF8 } else { "" }
                throw "R2 PUT upload failed (HTTP $putCode): $putErr"
            }
        } finally {
            Remove-Item -Path $putRespFile -ErrorAction SilentlyContinue
        }
        Write-Host "  Upload PUT succeeded."
    } else {
        Write-Host "[2/4] Skipping PUT (upload already in status=$($grant.status))."
    }

    # Step 3: Complete verification and poll until READY
    Write-Host "[3/4] Completing upload verification..."
    $emptyBodyPath = Join-Path $StateDir "empty.json"
    Write-Utf8NoBom -Path $emptyBodyPath -Text "{}"

    $completeResp = Invoke-UpdaterJsonApi -Method "POST" `
        -Url "$BaseUrl/api/v1/publish/$Software/uploads/$uploadId/complete" `
        -Token $token `
        -BodyPath $emptyBodyPath

    if ($completeResp.StatusCode -notin @(200, 202)) {
        throw "Upload complete failed (HTTP $($completeResp.StatusCode)): $($completeResp.Body)"
    }
    $uploadState = $completeResp.Body | ConvertFrom-Json

    $attempts = 0
    while ($uploadState.status -eq "VERIFYING" -and $attempts -lt 30) {
        $waitSec = if ($completeResp.RetryAfter -and $completeResp.RetryAfter -gt 0) { $completeResp.RetryAfter } else { 2 }
        Write-Host "  Upload status=VERIFYING, waiting ${waitSec}s..."
        Start-Sleep -Seconds $waitSec
        $statusResp = Invoke-UpdaterJsonApi -Method "GET" `
            -Url "$BaseUrl/api/v1/publish/$Software/uploads/$uploadId" `
            -Token $token
        if ($statusResp.StatusCode -ne 200) {
            throw "Upload status check failed (HTTP $($statusResp.StatusCode)): $($statusResp.Body)"
        }
        $uploadState = $statusResp.Body | ConvertFrom-Json
        $attempts++
    }

    if ($uploadState.status -notin @("READY", "ATTACHED")) {
        throw "Upload did not reach READY state (status=$($uploadState.status)): $($completeResp.Body)"
    }
    Write-Host "  Upload verified (status=$($uploadState.status))."

    $packageObj["source"] = "r2"
    $packageObj["uploadId"] = $uploadId
}

# Step 4: Create distribution
Write-Host "[4/4] Creating distribution..."
$releaseJsonPath = Join-Path $StateDir "release.json"
$releaseKeyPath = Join-Path $StateDir "release.key"

if (-not (Test-Path $releaseJsonPath)) {
    $releasePayload = [ordered]@{
        title = $Title
    }
    if (-not [string]::IsNullOrWhiteSpace($notesText)) {
        $releasePayload["descriptionMarkdown"] = $notesText
        $releasePayload["descriptionPlainText"] = $notesText
    }
    $releasePayload["packages"] = @($packageObj)
    Write-Utf8NoBom -Path $releaseJsonPath -Text ($releasePayload | ConvertTo-Json -Depth 10 -Compress)
}
$releaseKey = Get-OrCreateKey -KeyPath $releaseKeyPath

$pubResp = Invoke-UpdaterJsonApi -Method "POST" `
    -Url "$BaseUrl/api/v1/publish/$Software/distributions" `
    -Token $token `
    -BodyPath $releaseJsonPath `
    -IdempotencyKey $releaseKey

if ($pubResp.StatusCode -notin @(200, 201)) {
    throw "Distribution publish failed (HTTP $($pubResp.StatusCode)): $($pubResp.Body)"
}

$receipt = $pubResp.Body | ConvertFrom-Json
Write-Host "Publish succeeded (HTTP $($pubResp.StatusCode))!"
Write-Host "  distributionId : $($receipt.distributionId)"
Write-Host "  publishedAt    : $($receipt.publishedAt)"
foreach ($pkg in $receipt.packages) {
    Write-Host "  package        : id=$($pkg.packageId), name=$($pkg.name)"
    Write-Host "  downloadUrl    : $($pkg.downloadUrl)"
}
