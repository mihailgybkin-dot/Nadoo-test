# Статический лендинг Nadoo (папка landing/) → http://localhost:7777
param(
  [switch] $NoBrowser,
  [switch] $ForceRestart
)

$ErrorActionPreference = 'Stop'
$LandingDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..\landing')).Path
$LandingPort = 7777
$LandingUrl = "http://localhost:$LandingPort"

function Test-PortListening {
  param([int] $Port)
  try {
    $c = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    return $null -ne $c
  } catch {
    return $false
  }
}

function Test-StaticLanding {
  try {
    $r = Invoke-WebRequest -Uri $LandingUrl -UseBasicParsing -TimeoutSec 5
    return $r.Content -match 'illo-grandma\.png' -and $r.Content -match 'Unbounded'
  } catch {
    return $false
  }
}

function Stop-PortListeners {
  param([int] $Port)
  $conns = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
  foreach ($c in $conns) {
    if ($c.OwningProcess -and $c.OwningProcess -ne 0) {
      Stop-Process -Id $c.OwningProcess -Force -ErrorAction SilentlyContinue
    }
  }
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

if (-not (Test-Path (Join-Path $LandingDir 'index.html'))) {
  throw "Landing not found: $LandingDir\index.html"
}

$needStart = $ForceRestart -or -not (Test-PortListening -Port $LandingPort) -or -not (Test-StaticLanding)

if ($needStart) {
  if (Test-PortListening -Port $LandingPort) {
    Write-Host "Stopping wrong server on :$LandingPort ..." -ForegroundColor Yellow
    Stop-PortListeners -Port $LandingPort
    Start-Sleep -Seconds 1
  }

  $python = (Get-Command python -ErrorAction SilentlyContinue).Source
  if (-not $python) { throw 'Python not found. Install Python 3 to serve landing/.' }

  Write-Host "Starting static landing from $LandingDir on :$LandingPort ..." -ForegroundColor Cyan
  Start-Process -FilePath $python -ArgumentList @('-m', 'http.server', "$LandingPort") -WorkingDirectory $LandingDir -WindowStyle Minimized | Out-Null

  $deadline = (Get-Date).AddMinutes(2)
  while ((Get-Date) -lt $deadline) {
    if (Test-StaticLanding) {
      Write-Host "Landing: $LandingUrl" -ForegroundColor Green
      break
    }
    Start-Sleep -Seconds 1
  }
  if (-not (Test-StaticLanding)) {
    throw "Static landing did not respond on :$LandingPort"
  }
} else {
  Write-Host "Landing already on $LandingUrl" -ForegroundColor Green
}

if (-not $NoBrowser) {
  Start-Sleep -Seconds 1
  Open-CursorSimpleBrowser -Url $LandingUrl
}
