# Восстанавливает картинки для статического лендинга landing/assets/
$ErrorActionPreference = 'Stop'
$LandingAssets = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..\landing\assets')).Path
$CursorAssets = 'C:\Users\i5-8250U\.cursor\projects\d-1-NADOO\assets'
$Frontend = Join-Path (Split-Path $PSScriptRoot -Parent) 'frontend'
$Fox = Join-Path $Frontend 'public\heroes\fox.png'

New-Item -ItemType Directory -Force -Path $LandingAssets | Out-Null

function Copy-IfExists($src, $dst) {
  if (Test-Path $src) {
    Copy-Item $src $dst -Force
    Write-Host "  ok $dst" -ForegroundColor Green
    return $true
  }
  Write-Host "  skip (missing) $src" -ForegroundColor DarkGray
  return $false
}

Write-Host '=== Restore landing assets ===' -ForegroundColor Cyan

$cursorCopies = @(
  @('c__Users_i5-8250U_AppData_Roaming_Cursor_User_workspaceStorage_30f6183d8e901f3dd3b139f28660dda4_images__________________-1c512c81-c96c-4da4-a645-06a9688520db.png', 'app-main.png'),
  @('c__Users_i5-8250U_AppData_Roaming_Cursor_User_workspaceStorage_30f6183d8e901f3dd3b139f28660dda4_images__________________-65af408c-5cb6-49cf-8808-f7a53cd57f15.png', 'app-wallet.png'),
  @('c__Users_i5-8250U_AppData_Roaming_Cursor_User_workspaceStorage_30f6183d8e901f3dd3b139f28660dda4_images_screen-e1dbce7f-dbd4-475c-9f38-e310dff51737.png', 'mascot-fox.png'),
  @('illo-grandma.png', 'illo-grandma.png'),
  @('illo-rental.png', 'illo-rental.png'),
  @('illo-tasks.png', 'illo-tasks.png'),
  @('illo-family.png', 'illo-family.png')
)

foreach ($pair in $cursorCopies) {
  Copy-IfExists (Join-Path $CursorAssets $pair[0]) (Join-Path $LandingAssets $pair[1]) | Out-Null
}

if (-not (Test-Path (Join-Path $LandingAssets 'mascot-fox.png'))) {
  Copy-IfExists $Fox (Join-Path $LandingAssets 'mascot-fox.png') | Out-Null
}

$promaxMain = Join-Path $LandingAssets 'app-main-promax.png'
$promaxWallet = Join-Path $LandingAssets 'app-wallet-promax.png'

if (-not ((Test-Path $promaxMain) -and (Test-Path $promaxWallet))) {
  Write-Host 'Capturing Pro Max screenshots from app preview...' -ForegroundColor Cyan
  $vitePort = 5173
  $listening = $false
  try {
    $listening = $null -ne (Get-NetTCPConnection -LocalPort $vitePort -State Listen -ErrorAction SilentlyContinue)
  } catch { }

  $viteProc = $null
  if (-not $listening) {
    $npmCmd = (Get-Command npm.cmd -ErrorAction SilentlyContinue).Source
    if (-not $npmCmd) { $npmCmd = 'npm.cmd' }
    $viteProc = Start-Process -FilePath $npmCmd -ArgumentList @('run', 'dev') -WorkingDirectory $Frontend -WindowStyle Minimized -PassThru
    $deadline = (Get-Date).AddMinutes(3)
    while ((Get-Date) -lt $deadline) {
      try {
        $listening = $null -ne (Get-NetTCPConnection -LocalPort $vitePort -State Listen -ErrorAction SilentlyContinue)
        if ($listening) { break }
      } catch { }
      if ($viteProc.HasExited) { break }
      Start-Sleep -Seconds 2
    }
  }

  if ($listening) {
    Push-Location $Frontend
    try {
      node scripts/capture-promax-landing.mjs
      if ($LASTEXITCODE -ne 0) { Write-Host "capture failed: $LASTEXITCODE" -ForegroundColor Yellow }
    } finally {
      Pop-Location
    }
  } else {
    Write-Host 'Vite :5173 not available — using app-main.png as fallback for promax' -ForegroundColor Yellow
    if (Test-Path (Join-Path $LandingAssets 'app-main.png')) {
      Copy-Item (Join-Path $LandingAssets 'app-main.png') $promaxMain -Force
    }
    if (Test-Path (Join-Path $LandingAssets 'app-wallet.png')) {
      Copy-Item (Join-Path $LandingAssets 'app-wallet.png') $promaxWallet -Force
    }
  }

  if ($viteProc -and -not $viteProc.HasExited) {
    Stop-Process -Id $viteProc.Id -Force -ErrorAction SilentlyContinue
  }
}

Write-Host ''
Write-Host "Assets in $LandingAssets" -ForegroundColor Green
Get-ChildItem $LandingAssets | Select-Object Name, Length
