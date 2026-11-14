#Requires -Version 5.1
# Deploy nadoo.ru landing to VPS.
# One-liner (paste into PowerShell):
#   Set-ExecutionPolicy -Scope Process Bypass -Force; & "D:\МИША\1ПРОЕКТ NADOO\landing\Deploy-Landing.ps1"

$ErrorActionPreference = 'Stop'

$LandingRoot = $PSScriptRoot
$DeployScript = Join-Path $LandingRoot 'deploy\scripts\deploy-landing-vps.ps1'
$DeployEnv = Join-Path $LandingRoot 'deploy\deploy.env'

Write-Host ''
Write-Host '=== Nadoo landing deploy ===' -ForegroundColor Cyan
Write-Host "Folder: $LandingRoot"
Write-Host ''

if (-not (Test-Path -LiteralPath $DeployScript)) {
  throw "Deploy script not found: $DeployScript"
}

if (-not (Test-Path -LiteralPath $DeployEnv)) {
  throw "Missing deploy.env: $DeployEnv (copy from deploy.env.example)"
}

if (-not (Get-Module -ListAvailable -Name Posh-SSH)) {
  Write-Host 'Installing Posh-SSH...' -ForegroundColor Yellow
  Install-Module -Name Posh-SSH -Scope CurrentUser -Force -AllowClobber
}

Write-Host 'Uploading: index.html, CSS/JS, assets/, legal/, api/' -ForegroundColor DarkGray
Write-Host ''

& $DeployScript

Write-Host ''
Write-Host 'OK: https://nadoo.ru/' -ForegroundColor Green
Write-Host 'Legal: https://nadoo.ru/legal/' -ForegroundColor Green
Write-Host ''
