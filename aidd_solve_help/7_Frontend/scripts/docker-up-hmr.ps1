# Docker (backend + prod UI :3000/:5173) + Vite HMR on :5174 + Cursor/VS Code Simple Browser.
param(
  [switch] $SkipBuild,
  [switch] $NoBrowser,
  [switch] $NoVite,
  [switch] $NoLanding,
  [string] $AppUrl = 'http://localhost:5174/app'
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path $PSScriptRoot -Parent
$Infra = Join-Path $Root 'infra'
$Frontend = Join-Path $Root 'frontend'
$VitePort = 5174
$LandingPort = 7777
$ViteUrl = "http://localhost:$VitePort/app"
$LandingUrl = "http://localhost:$LandingPort"

function Wait-Backend {
  $deadline = (Get-Date).AddMinutes(8)
  while ((Get-Date) -lt $deadline) {
    try {
      $r = Invoke-WebRequest -Uri 'http://localhost:8080/v1/actuator/health' -UseBasicParsing -TimeoutSec 5
      $content = $r.Content
      if ($content -is [byte[]]) { $content = [Text.Encoding]::UTF8.GetString($content) }
      if ($content -match '"status"\s*:\s*"UP"') {
        Write-Host 'Backend: UP (http://localhost:8080)' -ForegroundColor Green
        return
      }
    } catch { }
    Start-Sleep -Seconds 3
    Write-Host 'Waiting for backend :8080 ...' -ForegroundColor DarkGray
  }
  throw "Backend not healthy after 8 min. Check: docker logs infra-backend-1"
}

function Test-PortListening {
  param([int] $Port)
  try {
    $c = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    return $null -ne $c
  } catch {
    return $false
  }
}

function Start-ViteHmr {
  if (Test-PortListening -Port $VitePort) {
    Write-Host "Vite already on :$VitePort" -ForegroundColor Green
    return
  }
  if (-not (Test-Path (Join-Path $Frontend 'node_modules'))) {
    Write-Host 'npm install (frontend)...' -ForegroundColor Cyan
    Push-Location $Frontend
    try {
      npm install
      if ($LASTEXITCODE -ne 0) { throw "npm install failed: $LASTEXITCODE" }
    } finally {
      Pop-Location
    }
  }
  $npmCmd = (Get-Command npm.cmd -ErrorAction SilentlyContinue).Source
  if (-not $npmCmd) { $npmCmd = 'npm.cmd' }
  Write-Host "Starting Vite HMR on :$VitePort ..." -ForegroundColor Cyan
  $proc = Start-Process -FilePath $npmCmd -ArgumentList @('run', 'dev:hmr') -WorkingDirectory $Frontend -WindowStyle Minimized -PassThru
  $deadline = (Get-Date).AddMinutes(2)
  while ((Get-Date) -lt $deadline) {
    if (Test-PortListening -Port $VitePort) {
      Write-Host "Vite HMR: http://localhost:$VitePort" -ForegroundColor Green
      return
    }
    if ($proc.HasExited) {
      throw "Vite exited (code $($proc.ExitCode)). Run manually: cd frontend; npm run dev:hmr"
    }
    Start-Sleep -Seconds 1
  }
  throw "Vite did not listen on :$VitePort within 2 minutes"
}

function Start-LandingDev {
  $landingScript = Join-Path $PSScriptRoot 'start-landing.ps1'
  & $landingScript -NoBrowser
}

function Open-CursorSimpleBrowser {
  param([string] $Url)
  $encoded = [Uri]::EscapeDataString($Url)
  $uris = @(
    "cursor://vscode.simple-browser/show?url=$encoded",
    "vscode://vscode.simple-browser/show?url=$encoded"
  )
  foreach ($u in $uris) {
    try {
      Start-Process $u -ErrorAction Stop
      Write-Host "Opened Simple Browser: $Url" -ForegroundColor Green
      return
    } catch {
      Write-Host "Skip $u" -ForegroundColor DarkGray
    }
  }
  Start-Process $Url
  Write-Host "Opened default browser: $Url" -ForegroundColor Yellow
}

Write-Host '=== Nadoo: Docker + Vite :5174 ===' -ForegroundColor Cyan
Push-Location $Infra
try {
  if ($SkipBuild) {
    docker compose up -d
  } else {
    docker compose up -d --build
  }
  if ($LASTEXITCODE -ne 0) { throw "docker compose failed: $LASTEXITCODE" }
} finally {
  Pop-Location
}

Wait-Backend

if (-not $NoVite) {
  Start-ViteHmr
}

if (-not $NoLanding) {
  Start-LandingDev
}

$openUrl = if ($AppUrl) { $AppUrl } else { $ViteUrl }
Write-Host ''
Write-Host '=== URLs ===' -ForegroundColor Green
Write-Host "  Dev HMR:     http://localhost:$VitePort" -ForegroundColor White
Write-Host "  Landing:     $LandingUrl" -ForegroundColor White
Write-Host '  Docker UI:   http://localhost:3000  and  :5173' -ForegroundColor White
Write-Host '  API:         http://localhost:8080/v1' -ForegroundColor White
Write-Host ''

if (-not $NoBrowser) {
  Start-Sleep -Seconds 1
  Open-CursorSimpleBrowser -Url $openUrl
}
