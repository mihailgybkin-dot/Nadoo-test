# Создаёт infra/.env.vps для деплоя на VPS (не трогает локальный infra/.env).
$ErrorActionPreference = 'Stop'
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$VpsEnv = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra\.env.vps'

if (Test-Path $VpsEnv) {
  Write-Host "Already exists: $VpsEnv" -ForegroundColor Yellow
  exit 0
}

function New-RandomSecret([int]$bytes = 32) {
  $buf = New-Object byte[] $bytes
  [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($buf)
  return [Convert]::ToBase64String($buf)
}

$dbPass = New-RandomSecret 24
$jwt = New-RandomSecret 48

$content = @"
# Nadoo VPS production — загружается deploy-stack-vps.ps1 как infra/.env на сервере
SPRING_PROFILES_ACTIVE=prod
JWT_SECRET=$jwt

POSTGRES_USER=platform
POSTGRES_PASSWORD=$dbPass
POSTGRES_DB=platform
SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/platform
SPRING_DATASOURCE_USERNAME=platform
SPRING_DATASOURCE_PASSWORD=$dbPass

FRONTEND_URL=https://nadoo.ru
BASE_URL=https://api.nadoo.ru
CORS_ORIGINS=https://nadoo.ru,https://www.nadoo.ru,https://app.nadoo.ru,capacitor://localhost,ionic://localhost

VKID_CLIENT_ID=54668706

VK_MAPS_API_KEY=RS59157f1ff5305213672c8abc6afae7bd12f6b9b19ec2e49dc0c3559a3fad4c
VITE_VK_MAPS_API_KEY=RS59157f1ff5305213672c8abc6afae7bd12f6b9b19ec2e49dc0c3559a3fad4c
VITE_VK_MAPS_BASE_URL=https://maps.vk.com/api
VITE_VK_MAPS_STYLE=rustore://styles/dark

# YUKASSA_SHOP_ID=
# YUKASSA_SECRET_KEY=

VITE_API_BASE_URL=https://api.nadoo.ru
"@

Set-Content -Path $VpsEnv -Value $content -Encoding UTF8
Write-Host "Created $VpsEnv" -ForegroundColor Green
