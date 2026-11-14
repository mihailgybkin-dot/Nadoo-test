<#
  Build Vite app in frontend/, sync Capacitor, assemble debug APK into android/app/build/outputs/apk/debug/

  First-time only (if android/ missing): run with -AddPlatform
#>
param(
  [switch] $AddPlatform
)

$ErrorActionPreference = 'Stop'
$Root = $PSScriptRoot
Set-Location $Root

if (-not (Test-Path (Join-Path $Root 'frontend\package.json'))) {
  throw 'frontend/package.json not found. Run from 7_Frontend.'
}

Write-Host '=== npm install (Capacitor root) ===' -ForegroundColor Cyan
& npm install
if ($LASTEXITCODE -ne 0) { throw "npm install failed: $LASTEXITCODE" }

& (Join-Path $Root 'scripts\ensure-capacitor-api-url.ps1')

# Prod VITE_* (2GIS и др.) из .env.vps, если локальный infra/.env их не задал.
$vpsEnv = Join-Path $Root 'infra\.env.vps'
if (Test-Path $vpsEnv) {
  Get-Content $vpsEnv -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if ($line -eq '' -or $line.StartsWith('#')) { return }
    $eq = $line.IndexOf('=')
    if ($eq -lt 1) { return }
    $k = $line.Substring(0, $eq).Trim()
    if (-not $k.StartsWith('VITE_')) { return }
    $cur = [Environment]::GetEnvironmentVariable($k, 'Process')
    if ($cur -and $cur.Trim()) { return }
    $v = $line.Substring($eq + 1).Trim().Trim('"').Trim("'")
    if (-not $v) { return }
    Set-Item -Path "Env:$k" -Value $v
  }
}

Write-Host '=== web:build (frontend) ===' -ForegroundColor Cyan
& npm run web:build
if ($LASTEXITCODE -ne 0) { throw "web:build failed: $LASTEXITCODE" }

$androidDir = Join-Path $Root 'android'
if (-not (Test-Path $androidDir)) {
  if (-not $AddPlatform) {
    throw "android/ folder missing. Run once: .\build-android.ps1 -AddPlatform"
  }
  Write-Host '=== cap add android ===' -ForegroundColor Cyan
  & npx cap add android
  if ($LASTEXITCODE -ne 0) { throw "cap add android failed: $LASTEXITCODE" }
}

Write-Host '=== cap sync (android + ios web assets) ===' -ForegroundColor Cyan
& npx cap sync
if ($LASTEXITCODE -ne 0) { throw "cap sync failed: $LASTEXITCODE" }

$gradlew = Join-Path $androidDir 'gradlew.bat'
if (-not (Test-Path $gradlew)) {
  throw "gradlew.bat not found under android/"
}

Write-Host '=== Gradle assembleDebug ===' -ForegroundColor Cyan
Push-Location $androidDir
try {
  & .\gradlew.bat assembleDebug --no-daemon
  if ($LASTEXITCODE -ne 0) { throw "gradlew assembleDebug failed: $LASTEXITCODE" }
}
finally {
  Pop-Location
}

$apk = Join-Path $Root 'android\app\build\outputs\apk\debug\app-debug.apk'
Write-Host ''
Write-Host "Done. APK: $apk" -ForegroundColor Green
