# Загружает PHP-релей email на REG.RU (HTTPS, порт 443).
param(
  [string] $EnvFile
)

$ErrorActionPreference = 'Stop'
$DeployRoot = Split-Path $PSScriptRoot -Parent
$LandingApi = Join-Path (Split-Path $DeployRoot -Parent) 'api'
$InfraEnv = Join-Path (Resolve-Path (Join-Path $DeployRoot '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps'

if (-not $EnvFile) { $EnvFile = Join-Path $DeployRoot 'deploy.env' }
if (-not (Test-Path $EnvFile)) { throw "Missing $EnvFile" }
if (-not (Test-Path $InfraEnv)) { throw "Missing $InfraEnv" }

function Read-EnvFile($path) {
  $map = @{}
  Get-Content $path -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $map[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim().Trim('"').Trim("'")
  }
  $map
}

$cfg = Read-EnvFile $EnvFile
$infra = Read-EnvFile $InfraEnv
$secret = $infra['EMAIL_RELAY_SECRET']
if (-not $secret) { throw 'EMAIL_RELAY_SECRET missing in infra/.env.vps' }

foreach ($key in @('FTP_HOST', 'FTP_USER', 'FTP_PASSWORD', 'FTP_REMOTE_DIR')) {
  if (-not $cfg[$key]) { throw "Missing $key in $EnvFile" }
}

$smtpHost = [string]$infra['SMTP_HOST']
$smtpUser = [string]$infra['SMTP_USER']
$smtpPassRaw = ([string]$infra['SMTP_PASSWORD']) -replace '\$\$', '$'
$smtpPort = 587
if ($infra['SMTP_PORT'] -and ($infra['SMTP_PORT'] -as [int])) {
  $smtpPort = [int]$infra['SMTP_PORT']
}
function Escape-PhpSingle([string]$s) {
  if ($null -eq $s) { return '' }
  return ($s -replace '\\', '\\' -replace "'", "\'")
}
if (-not $smtpHost -or -not $smtpUser -or -not $smtpPassRaw) {
  Write-Host 'WARNING: SMTP_* missing in .env.vps — relay will fall back to mail()' -ForegroundColor Yellow
}

$configPhp = @"
<?php
return [
    'secret' => '$(Escape-PhpSingle $secret)',
    'from' => 'noreply@nadoo.ru',
    'from_name' => 'Nadoo',
    'smtp_host' => '$(Escape-PhpSingle $smtpHost)',
    'smtp_port' => $smtpPort,
    'smtp_user' => '$(Escape-PhpSingle $smtpUser)',
    'smtp_password' => '$(Escape-PhpSingle $smtpPassRaw)',
];
"@
$stage = Join-Path $env:TEMP "nadoo-api-$([guid]::NewGuid().ToString('n').Substring(0,8))"
New-Item -ItemType Directory -Force -Path $stage | Out-Null
Copy-Item (Join-Path $LandingApi 'send-verification-email.php') $stage
[System.IO.File]::WriteAllText((Join-Path $stage 'email-config.php'), $configPhp, [Text.UTF8Encoding]::new($false))

$useTls = ($cfg['FTP_USE_TLS'] -eq 'true')
$scheme = if ($useTls) { 'ftps' } else { 'ftp' }
$remote = $cfg['FTP_REMOTE_DIR'].TrimEnd('/')
$curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
if (-not $curl) { throw 'curl.exe not found' }

Write-Host "Upload email relay -> ${scheme}://$($cfg['FTP_HOST'])$remote/api/" -ForegroundColor Cyan
foreach ($file in Get-ChildItem $stage -File) {
  $remotePath = "$remote/api/$($file.Name)"
  & $curl -sS --ftp-create-dirs -T $file.FullName -u "$($cfg['FTP_USER']):$($cfg['FTP_PASSWORD'])" "${scheme}://$($cfg['FTP_HOST'])$remotePath"
  if ($LASTEXITCODE -ne 0) { throw "FTP upload failed: $remotePath" }
  Write-Host "  -> $remotePath" -ForegroundColor Green
}

Remove-Item $stage -Recurse -Force
Write-Host 'Email relay deployed.' -ForegroundColor Green
