<#
  Start AVD if needed, wait for adb device, cap sync, gradlew installDebug, launch Nadoo on emulator.

  Usage:
    .\run-android-emulator.ps1
    .\run-android-emulator.ps1 -AvdName "Pixel_6_API_34"
#>
param(
  [string] $AvdName = 'Medium_Phone_API_36.1'
)

$ErrorActionPreference = 'Stop'
$Root = $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path $sdk)) {
  throw "Android SDK not found. Set ANDROID_HOME or install SDK under $env:LOCALAPPDATA\Android\Sdk"
}
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emulator = Join-Path $sdk 'emulator\emulator.exe'
$env:ANDROID_HOME = $sdk
$env:PATH = "$(Join-Path $sdk 'platform-tools');$(Join-Path $sdk 'emulator');$env:PATH"

function Get-AdbDeviceLine {
  $lines = & $adb devices 2>&1 | Where-Object { $_ -match '\t(device|offline|authorizing)$' }
  return $lines
}

$devices = Get-AdbDeviceLine
$online = $devices | Where-Object { $_ -match "`tdevice$" }
if (-not $online) {
  Write-Host "Starting emulator AVD: $AvdName" -ForegroundColor Cyan
  if (-not (Test-Path $emulator)) { throw "emulator.exe not found: $emulator" }
  Start-Process -FilePath $emulator -ArgumentList @('-avd', $AvdName, '-no-snapshot-load') -WindowStyle Minimized
  $deadline = (Get-Date).AddMinutes(6)
  do {
    Start-Sleep -Seconds 4
    $online = Get-AdbDeviceLine | Where-Object { $_ -match "`tdevice$" }
    if ($online) { break }
    Write-Host 'Waiting for emulator (adb device)...'
  } while ((Get-Date) -lt $deadline)
  if (-not $online) { throw 'No emulator came online in time. Start AVD from Android Studio Device Manager and retry.' }
}

Write-Host "Using device: $($online[0])" -ForegroundColor Green

Set-Location $Root
Write-Host '=== cap sync android ===' -ForegroundColor Cyan
& npx cap sync android
if ($LASTEXITCODE -ne 0) { throw "cap sync failed: $LASTEXITCODE" }

$androidDir = Join-Path $Root 'android'
if (-not (Test-Path (Join-Path $androidDir 'gradlew.bat'))) {
  throw 'android/gradlew.bat missing. Run build-android.ps1 -AddPlatform first.'
}

Write-Host '=== gradlew installDebug (first run can take many minutes) ===' -ForegroundColor Cyan
Push-Location $androidDir
try {
  & .\gradlew.bat installDebug --no-daemon
  if ($LASTEXITCODE -ne 0) { throw "installDebug failed: $LASTEXITCODE" }
}
finally { Pop-Location }

Write-Host '=== Launch app ===' -ForegroundColor Cyan
& $adb shell am start -n 'com.solvehelp.nadoo/com.solvehelp.nadoo.MainActivity'
Write-Host 'Done. Nadoo should open on the emulator.' -ForegroundColor Green
