# Prepare nadoo-stack.zip; run setup-vps.ps1 if SSH works.
$ErrorActionPreference = 'Stop'
$Scripts = $PSScriptRoot
& (Join-Path $Scripts 'ensure-infra-env.ps1')

Write-Host ''
Write-Host '=== SSH test ===' -ForegroundColor Cyan
$hostIp = '188.16.177.169'
$t22 = Test-NetConnection $hostIp -Port 22 -WarningAction SilentlyContinue
if ($t22.TcpTestSucceeded) {
  Write-Host 'Port 22 OK - run setup-vps.ps1' -ForegroundColor Green
  & (Join-Path $Scripts 'setup-vps.ps1')
  exit $LASTEXITCODE
}

Write-Host 'Port 22 NOT reachable from this PC' -ForegroundColor Yellow
Write-Host 'Use VNC: VDSina panel -> Access -> VNC. See landing/deploy/VNC_INSTALL.md'

$DeployRoot = Split-Path $Scripts -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'
$infraEnv = Join-Path $InfraDir '.env.vps'

$staging = Join-Path $env:TEMP 'nadoo-stack-ready'
if (Test-Path $staging) { Remove-Item -Recurse -Force $staging }
New-Item -ItemType Directory -Force -Path $staging | Out-Null
Copy-Item -Recurse -Force $InfraDir (Join-Path $staging 'infra')
Copy-Item -Recurse -Force $BackendDir (Join-Path $staging 'backend')
Copy-Item -Force $infraEnv (Join-Path $staging 'infra\.env')
$zipOut = Join-Path $DeployRoot 'dist\nadoo-stack.zip'
New-Item -ItemType Directory -Force -Path (Split-Path $zipOut) | Out-Null
if (Test-Path $zipOut) { Remove-Item -Force $zipOut }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipOut -Force
Remove-Item -Recurse -Force $staging
Write-Host ('Stack archive ready: ' + $zipOut) -ForegroundColor Green
