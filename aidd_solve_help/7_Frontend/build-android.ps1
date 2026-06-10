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
