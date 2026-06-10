# Sets process env VITE_API_BASE_URL for Vite when building the Android bundle.
# 1) Loads VITE_* from infra/.env (if present).
# 2) If VITE_API_BASE_URL still empty, picks a likely LAN IPv4 and sets http://IP:8080
#    so a phone on the same Wi‑Fi reaches the host (Docker backend :8080).

$ErrorActionPreference = 'Stop'
$Root = Split-Path $PSScriptRoot -Parent
if (-not (Test-Path (Join-Path $Root 'frontend\package.json'))) {
  throw "Run from repo: expected $($Root)\frontend\package.json"
}

$infraEnv = Join-Path $Root 'infra\.env'
if (Test-Path $infraEnv) {
  Write-Host '=== load VITE_* from infra/.env ===' -ForegroundColor Cyan
  Get-Content $infraEnv -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if ($line -eq '' -or $line.StartsWith('#')) { return }
    $eq = $line.IndexOf('=')
    if ($eq -lt 1) { return }
    $k = $line.Substring(0, $eq).Trim()
    if (-not $k.StartsWith('VITE_')) { return }
    $v = $line.Substring($eq + 1).Trim().Trim('"').Trim("'")
    Set-Item -Path "Env:$k" -Value $v
    Write-Host "  $k=(set)" -ForegroundColor DarkGray
  }
}

$existing = [Environment]::GetEnvironmentVariable('VITE_API_BASE_URL', 'Process')
if ($existing -and $existing.Trim()) {
  Write-Host "=== VITE_API_BASE_URL already set: $existing ===" -ForegroundColor Green
  exit 0
}

function Pick-LanIPv4 {
  $list = @()
  try {
    $list = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction Stop |
        Where-Object {
          $_.IPAddress -match '^\d{1,3}(\.\d{1,3}){3}$' -and
          $_.IPAddress -notmatch '^127\.' -and
          $_.IPAddress -notmatch '^169\.254\.'
        })
  } catch {
    $list = @()
  }
  if ($list.Count -eq 0) {
    try {
      $out = & ipconfig 2>$null
      if ($out) {
        foreach ($m in [regex]::Matches(($out -join "`n"), 'IPv4[^:\d]+:\s*(\d{1,3}(?:\.\d{1,3}){3})')) {
          $a = $m.Groups[1].Value
          if ($a -notmatch '^127\.' -and $a -notmatch '^169\.254\.') { $list += @{ IPAddress = $a } }
        }
      }
    } catch { }
  }
  if ($list.Count -eq 0) { return $null }
  $ranked = $list | Sort-Object {
    $ip = $_.IPAddress
    if ($ip -match '^192\.168\.') { 0 }
    elseif ($ip -match '^10\.') { 1 }
    elseif ($ip -match '^172\.(1[6-9]|2\d|3[0-1])\.') { 2 }
    else { 3 }
  }
  return ($ranked | Select-Object -First 1).IPAddress
}

$ip = Pick-LanIPv4
if (-not $ip) {
  Write-Host '=== VITE_API_BASE_URL: could not detect LAN IP; Capacitor will use runtime fallback (10.0.2.2) ===' -ForegroundColor Yellow
  exit 0
}

$env:VITE_API_BASE_URL = "http://${ip}:8080"
Write-Host "=== VITE_API_BASE_URL auto (LAN): $($env:VITE_API_BASE_URL) ===" -ForegroundColor Cyan
