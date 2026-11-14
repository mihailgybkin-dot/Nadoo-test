<#
  Сборка release APK/AAB для RuStore: web build → cap sync → signed release.

  Первый запуск создаёт android/nadoo-release.keystore (см. keystore.properties).
#>
param(
  [switch] $Aab
)

$ErrorActionPreference = 'Stop'
$Root = $PSScriptRoot
Set-Location $Root

$keystore = Join-Path $Root 'android\nadoo-release.keystore'
$props = Join-Path $Root 'android\keystore.properties'
$propsExample = Join-Path $Root 'android\keystore.properties.example'

if (-not (Test-Path $props)) {
  if (Test-Path $propsExample) {
    Copy-Item $propsExample $props
    Write-Host "Created android/keystore.properties from example" -ForegroundColor Yellow
  } else {
    throw 'android/keystore.properties missing'
  }
}

if (-not (Test-Path $keystore)) {
  Write-Host '=== Generate release keystore ===' -ForegroundColor Cyan
  $kp = @{}
  Get-Content $props | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') { $kp[$matches[1].Trim()] = $matches[2].Trim() }
  }
  $dname = 'CN=Nadoo, OU=Mobile, O=SolveHelp, L=Moscow, C=RU'
  & keytool -genkeypair -v `
    -keystore $keystore `
    -alias $kp['keyAlias'] `
    -keyalg RSA -keysize 2048 -validity 10000 `
    -storepass $kp['storePassword'] `
    -keypass $kp['keyPassword'] `
    -dname $dname
  if ($LASTEXITCODE -ne 0) { throw "keytool failed: $LASTEXITCODE" }
}

Write-Host '=== npm install (Capacitor root) ===' -ForegroundColor Cyan
& npm install
if ($LASTEXITCODE -ne 0) { throw "npm install failed: $LASTEXITCODE" }

& (Join-Path $Root 'scripts\patch-capacitor-webview.ps1') }

& (Join-Path $Root 'scripts\ensure-capacitor-api-url.ps1')

# Подтянуть ключ 2GIS и прочие VITE_* из infra/.env.vps (prod), если ещё не заданы.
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
    Write-Host "  $k from .env.vps=(set)" -ForegroundColor DarkGray
  }
}

if (-not $env:VITE_API_BASE_URL) {
  $env:VITE_API_BASE_URL = 'https://api.nadoo.ru'
  Write-Host "=== VITE_API_BASE_URL default: $($env:VITE_API_BASE_URL) ===" -ForegroundColor Cyan
}
if (-not $env:VITE_APP_URL) {
  $env:VITE_APP_URL = 'https://app.nadoo.ru'
  Write-Host "=== VITE_APP_URL default: $($env:VITE_APP_URL) ===" -ForegroundColor Cyan
}
if (-not $env:VITE_2GIS_MAPS_API_KEY) {
  Write-Host '=== WARNING: VITE_2GIS_MAPS_API_KEY empty — map will show fallback UI ===' -ForegroundColor Yellow
} else {
  Write-Host ("=== VITE_2GIS_MAPS_API_KEY length={0} ===" -f $env:VITE_2GIS_MAPS_API_KEY.Length) -ForegroundColor Cyan
}

Write-Host '=== web:build (frontend) ===' -ForegroundColor Cyan
& npm run web:build
if ($LASTEXITCODE -ne 0) { throw "web:build failed: $LASTEXITCODE" }

# Тяжёлые ассеты не в APK/AAB: карта — CDN 2GIS, 3D-модели — app.nadoo.ru (staticAssetPath).
$heavyDistDirs = @(
  'frontend\dist\map\2gis-style',
  'frontend\dist\models'
)
foreach ($rel in $heavyDistDirs) {
  $full = Join-Path $Root $rel
  if (Test-Path $full) {
    Write-Host "=== remove $rel from dist (remote only) ===" -ForegroundColor Cyan
    Remove-Item -Recurse -Force $full
  }
}

$assetsPublic = Join-Path $Root 'android\app\src\main\assets\public'
if (Test-Path $assetsPublic) {
  Write-Host '=== clean stale Capacitor assets ===' -ForegroundColor Cyan
  Remove-Item -Recurse -Force $assetsPublic
}

Write-Host '=== cap sync android ===' -ForegroundColor Cyan
& npx cap sync android
if ($LASTEXITCODE -ne 0) { throw "cap sync failed: $LASTEXITCODE" }

$gradleTask = if ($Aab) { 'bundleRelease' } else { 'assembleRelease' }
$outApk = Join-Path $Root 'android\app\build\outputs\apk\release\app-release.apk'
$outAab = Join-Path $Root 'android\app\build\outputs\bundle\release\app-release.aab'

Push-Location (Join-Path $Root 'android')
try {
  & .\gradlew.bat clean $gradleTask --no-daemon
  if ($LASTEXITCODE -ne 0) { throw "gradlew $gradleTask failed: $LASTEXITCODE" }
}
finally {
  Pop-Location
}

Write-Host ''
if ($Aab -and (Test-Path $outAab)) {
  Write-Host "Done. AAB: $outAab" -ForegroundColor Green
} elseif (Test-Path $outApk) {
  Write-Host "Done. APK: $outApk" -ForegroundColor Green
} else {
  throw 'Release artifact not found'
}
