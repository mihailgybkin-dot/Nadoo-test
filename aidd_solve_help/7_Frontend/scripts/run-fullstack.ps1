# Поднимает Docker backend+DB+frontend (nginx :3000), печатает LAN для телефонов.
$ErrorActionPreference = 'Stop'
$Root = Split-Path $PSScriptRoot -Parent
$Infra = Join-Path $Root 'infra'

Write-Host 'Подсказка: для разработки с HMR и авто-открытием браузера: npm run up' -ForegroundColor Yellow
Write-Host '=== docker compose up (infra) ===' -ForegroundColor Cyan
& (Join-Path $PSScriptRoot 'docker-up-hmr.ps1') -SkipBuild -NoVite -NoBrowser

Write-Host ''
Write-Host '=== API URL для физических телефонов (один бэкенд для Android + iPhone) ===' -ForegroundColor Green
& (Join-Path $Root 'scripts\ensure-capacitor-api-url.ps1')
$lanUrl = [Environment]::GetEnvironmentVariable('VITE_API_BASE_URL', 'Process')
if ($lanUrl) {
  Write-Host "  VITE_API_BASE_URL=$lanUrl  (подставьте в infra/.env и пересоберите web + cap sync)" -ForegroundColor Yellow
} else {
  Write-Host '  Добавьте в infra/.env строку: VITE_API_BASE_URL=http://<ВАШ_LAN>:8080' -ForegroundColor Yellow
}
Write-Host '  Backend (Spring):  http://localhost:8080/v1/...' -ForegroundColor DarkGray
Write-Host '  Web (nginx):       http://localhost:3000' -ForegroundColor DarkGray
Write-Host '  Postgres:          localhost:5433' -ForegroundColor DarkGray
Write-Host ''
Write-Host 'Сборка Android:  .\build-android.ps1' -ForegroundColor Cyan
Write-Host 'Сборка iOS:      только на macOS — см. scripts/build-ios-macos.sh' -ForegroundColor Cyan
