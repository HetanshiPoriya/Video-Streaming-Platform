# Starts SeaweedFS, the S3-compatible object storage, on http://localhost:9000.
# The first run downloads it into tools/ and checks the file against a pinned checksum.
param([switch]$InstallOnly)

$ErrorActionPreference = 'Stop'
$version = '4.59'
$sha256 = '319d9bcf31f5b3bf011519c141a7670cb03db219240353c5a5703f72f8a94481'

$root = Split-Path $PSScriptRoot -Parent
$dir = Join-Path $root 'tools\seaweedfs'
$exe = Join-Path $dir 'weed.exe'

if (-not (Test-Path $exe)) {
    New-Item -ItemType Directory -Force $dir | Out-Null
    $zip = Join-Path $dir 'seaweedfs.zip'
    Write-Host "Downloading SeaweedFS $version (55 MB)..."
    $ProgressPreference = 'SilentlyContinue'
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -UseBasicParsing -OutFile $zip `
        "https://github.com/seaweedfs/seaweedfs/releases/download/$version/windows_amd64.zip"
    $actual = (Get-FileHash $zip -Algorithm SHA256).Hash
    if ($actual -ne $sha256) {
        Remove-Item $zip
        throw "Checksum mismatch: expected $sha256 but got $actual"
    }
    Expand-Archive $zip $dir -Force
    Remove-Item $zip
}
if ($InstallOnly) { Write-Host "SeaweedFS is ready in $dir"; return }

$envFile = Join-Path $root '.env'
if (-not (Test-Path $envFile)) { throw 'Create .env first (copy .env.example).' }
$settings = @{}
foreach ($line in Get-Content $envFile) {
    if ($line -match '^\s*([A-Z0-9_]+)=(.*)$') { $settings[$Matches[1]] = $Matches[2].Trim() }
}
if (-not $settings['S3_ACCESS_KEY'] -or -not $settings['S3_SECRET_KEY']) {
    throw 'Set S3_ACCESS_KEY and S3_SECRET_KEY in .env.'
}
$env:AWS_ACCESS_KEY_ID = $settings['S3_ACCESS_KEY']
$env:AWS_SECRET_ACCESS_KEY = $settings['S3_SECRET_KEY']

$data = Join-Path $dir 'data'
New-Item -ItemType Directory -Force $data | Out-Null
# The volume server would otherwise use 8080, which belongs to the API.
Write-Host 'Storage is starting on http://localhost:9000. Press Ctrl+C to stop it.'
& $exe server "-dir=$data" '-ip=127.0.0.1' '-ip.bind=127.0.0.1' '-s3' '-s3.port=9000' '-volume.port=9080' `
    '-volume.max=100' '-master.telemetry=false'
