<#
  Build: backend (Maven), frontend (npm), Docker images (backend, frontend), then docker compose up -d.

  Run:
    powershell -ExecutionPolicy Bypass -File ".\build-and-restart-docker.ps1"

  Parameters:
    -SkipLocal       Skip mvn/npm on host; only docker compose build + up
    -DockerNoCache   docker compose build --no-cache
    -Services        Services to build (default: backend, frontend)

  App URL: http://localhost:3000
#>
param(
  [switch] $SkipLocal,
  [switch] $DockerNoCache,
  [string[]] $Services = @('backend', 'frontend')
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = $PSScriptRoot
$BackendDir = Join-Path $ProjectRoot 'backend'
$FrontendDir = Join-Path $ProjectRoot 'frontend'
$InfraDir = Join-Path $ProjectRoot 'infra'
$ComposeFile = Join-Path $InfraDir 'docker-compose.yml'

function Test-DockerAvailable {
  $null = Get-Command docker -ErrorAction Stop
}

function Invoke-LocalBackendBuild {
  $pom = Join-Path $BackendDir 'pom.xml'
  if (-not (Test-Path $pom)) {
    Write-Warning "Skip Maven: not found: $pom"
    return
  }
  Write-Host '=== Backend: mvn package -DskipTests ===' -ForegroundColor Cyan
  Push-Location $BackendDir
  try {
    if (Get-Command mvn -ErrorAction SilentlyContinue) {
      & mvn package '-DskipTests' -B
    } else {
      Write-Warning 'mvn not in PATH; skipping local backend build (Docker image still builds).'
    }
  }
  finally { Pop-Location }
}

function Invoke-LocalFrontendBuild {
  $pkg = Join-Path $FrontendDir 'package.json'
  if (-not (Test-Path $pkg)) {
    Write-Warning "Skip npm: not found: $pkg"
    return
  }
  Write-Host '=== Frontend: npm ci or npm install, then npm run build ===' -ForegroundColor Cyan
  Push-Location $FrontendDir
  try {
    if (-not (Get-Command npm -ErrorAction SilentlyContinue)) {
      Write-Warning 'npm not in PATH; skipping local frontend build.'
      return
    }
    if (Test-Path (Join-Path $FrontendDir 'package-lock.json')) {
      & npm ci
    } else {
      & npm install
    }
    & npm run build
  }
  finally { Pop-Location }
}

if (-not (Test-Path $ComposeFile)) {
  throw "docker-compose.yml not found: $ComposeFile (script must live in 7_Frontend folder)."
}

Test-DockerAvailable

if (-not $SkipLocal) {
  Invoke-LocalBackendBuild
  Invoke-LocalFrontendBuild
} else {
  Write-Host '=== Skipping local build (-SkipLocal) ===' -ForegroundColor Yellow
}

Write-Host '=== Docker: compose build ===' -ForegroundColor Cyan
Push-Location $InfraDir
try {
  $dockerBuildArgs = @('compose', 'build')
  if ($DockerNoCache) { $dockerBuildArgs += '--no-cache' }
  $dockerBuildArgs += $Services
  & docker @dockerBuildArgs
  if ($LASTEXITCODE -ne 0) { throw "docker compose build failed with exit code $LASTEXITCODE" }

  Write-Host '=== Docker: compose up -d ===' -ForegroundColor Cyan
  & docker compose up -d
  if ($LASTEXITCODE -ne 0) { throw "docker compose up failed with exit code $LASTEXITCODE" }
}
finally {
  Pop-Location
}

Write-Host ''
Write-Host 'Done. App: http://localhost:3000' -ForegroundColor Green
Write-Host ('Compose directory: ' + $InfraDir)
