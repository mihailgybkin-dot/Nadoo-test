# Собирает архив лендинга для загрузки на REG.RU (FTP) или VPS.
param(
  [string] $OutDir
)

$ErrorActionPreference = 'Stop'
$LandingRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$DeployRoot = Split-Path $PSScriptRoot -Parent
if (-not $OutDir) {
  $OutDir = Join-Path $DeployRoot 'dist'
}

$stamp = Get-Date -Format 'yyyyMMdd-HHmm'
$zipName = "nadoo-landing-$stamp.zip"
$zipPath = Join-Path $OutDir $zipName
$stage = Join-Path $OutDir "stage-$stamp"

$include = @(
  'index.html',
  'styles.css',
  'legal.css',
  'script.js',
  'no-copy.js',
  'cookie-consent.js',
  'favicon.ico',
  'assets',
  'legal'
)

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $stage | Out-Null

foreach ($item in $include) {
  $src = Join-Path $LandingRoot $item
  if (-not (Test-Path $src)) {
    Write-Warning "Skip missing: $item"
    continue
  }
  $dst = Join-Path $stage $item
  if (Test-Path $src -PathType Container) {
    Copy-Item $src $dst -Recurse -Force
  } else {
    Copy-Item $src $dst -Force
  }
}

if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
Compress-Archive -Path (Join-Path $stage '*') -DestinationPath $zipPath -CompressionLevel Optimal
Remove-Item $stage -Recurse -Force

Write-Host "Archive: $zipPath" -ForegroundColor Green
Get-Item $zipPath | Select-Object FullName, Length, LastWriteTime
