param(
  [switch] $SkipDocker,
  [string] $LanIp
)
# Starts Docker (backend+DB+nginx web), optional firewall holes, Vite on LAN, QR for iPhone Safari.
# This app is Capacitor+Vite (not Expo). iPhone: open the printed URL in Safari — Expo Go does not load this project.
$ErrorActionPreference = 'Stop'
$Root = Split-Path $PSScriptRoot -Parent
$Infra = Join-Path $Root 'infra'
$VitePort = 5173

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

if (-not $LanIp -or -not $LanIp.Trim()) {
  $LanIp = Pick-LanIPv4
}
if (-not $LanIp) {
  throw 'Could not detect LAN IPv4. Pass explicitly: .\\scripts\\start-lan-dev.ps1 -LanIp 192.168.1.10'
}

function Ensure-FirewallRule {
  param([int[]] $Ports)
  foreach ($p in $Ports) {
    $name = "Nadoo LAN dev :$p"
    try {
      $existing = Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue
      if (-not $existing) {
        New-NetFirewallRule -DisplayName $name -Direction Inbound -LocalPort $p -Protocol TCP -Action Allow | Out-Null
        Write-Host "Firewall: allowed inbound TCP $p" -ForegroundColor Green
      }
    } catch {
      Write-Host "Firewall: could not add rule for port $p (run as Administrator if phones cannot connect): $($_.Exception.Message)" -ForegroundColor Yellow
    }
  }
}

function Wait-Backend {
  $deadline = (Get-Date).AddMinutes(6)
  while ((Get-Date) -lt $deadline) {
    try {
      $r = Invoke-WebRequest -Uri 'http://localhost:8080/v1/actuator/health' -UseBasicParsing -TimeoutSec 5
      $content = $r.Content
      if ($content -is [byte[]]) { $content = [Text.Encoding]::UTF8.GetString($content) }
      if ($content -match '"status"\s*:\s*"UP"') {
        Write-Host 'Backend health: UP' -ForegroundColor Green
        return
      }
    } catch { }
    Start-Sleep -Seconds 3
    Write-Host 'Waiting for backend :8080 ...' -ForegroundColor DarkGray
  }
  throw 'Backend did not become healthy on http://localhost:8080/v1/actuator/health'
}

Write-Host '=== Nadoo LAN dev (Capacitor + Vite + Docker) ===' -ForegroundColor Cyan
Write-Host "LAN IP: $LanIp (update infra/.env + capacitor.config.json if your PC uses another address)" -ForegroundColor DarkGray

if (-not $SkipDocker) {
  Push-Location $Infra
  try {
    Write-Host '=== docker compose up -d ===' -ForegroundColor Cyan
    docker compose up -d
    if ($LASTEXITCODE -ne 0) { throw "docker compose failed: $LASTEXITCODE" }
  }
  finally {
    Pop-Location
  }
  Wait-Backend
}

Ensure-FirewallRule -Ports @(5173, 8080, 3000)

$viteUrl = "http://${LanIp}:${VitePort}"
$webDocker = "http://${LanIp}:3000"

Write-Host ''
Write-Host '=== URLs (same backend for all) ===' -ForegroundColor Green
Write-Host "  Vite HMR (dev):     $viteUrl" -ForegroundColor White
Write-Host "  Docker web (nginx): $webDocker" -ForegroundColor White
Write-Host "  Spring API:         http://${LanIp}:8080/v1/..." -ForegroundColor White
Write-Host ''
Write-Host 'iPhone: Safari - open the Vite URL above (hot reload). Expo Go is not supported for this repo.' -ForegroundColor Yellow
Write-Host 'Android: if you changed capacitor.config.json - run: npx cap sync android  then Run from Android Studio' -ForegroundColor DarkGray
Write-Host ''

$printQr = Join-Path $Root 'scripts\print-qr.cjs'
if (Test-Path $printQr) {
  Push-Location $Root
  try { & node $printQr $viteUrl } finally { Pop-Location }
} else {
  Write-Host 'QR script missing; open in Safari:' $viteUrl -ForegroundColor Yellow
}
Write-Host 'If iPhone cannot reach LAN, run in another terminal: npm run mobile:tunnel' -ForegroundColor DarkGray

Write-Host ''
Write-Host '=== Vite (Ctrl+C to stop) ===' -ForegroundColor Cyan
Set-Location (Join-Path $Root 'frontend')
npm run dev
