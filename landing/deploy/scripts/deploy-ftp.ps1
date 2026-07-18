# Загрузка лендинга на REG.RU по FTP/FTPS.
# Требуется: deploy.env (скопируйте из deploy.env.example)
param(
  [string] $EnvFile,
  [string] $ArchivePath
)

$ErrorActionPreference = 'Stop'
$DeployRoot = Split-Path $PSScriptRoot -Parent
if (-not $EnvFile) { $EnvFile = Join-Path $DeployRoot 'deploy.env' }
if (-not (Test-Path $EnvFile)) {
  throw "Create $EnvFile from deploy.env.example"
}

function Read-EnvFile($path) {
  $map = @{}
  Get-Content $path | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $k = $line.Substring(0, $i).Trim()
    $v = $line.Substring($i + 1).Trim()
    $map[$k] = $v
  }
  return $map
}

$cfg = Read-EnvFile $EnvFile
foreach ($key in @('FTP_HOST', 'FTP_USER', 'FTP_PASSWORD', 'FTP_REMOTE_DIR')) {
  if (-not $cfg[$key]) { throw "Missing $key in $EnvFile" }
}

if (-not $ArchivePath) {
  & (Join-Path $PSScriptRoot 'package-landing.ps1') | Out-Null
  $dist = Join-Path $DeployRoot 'dist'
  $ArchivePath = Get-ChildItem $dist -Filter 'nadoo-landing-*.zip' | Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $ArchivePath -or -not (Test-Path $ArchivePath)) {
  throw 'Archive not found. Run package-landing.ps1 first.'
}

$temp = Join-Path $env:TEMP ("nadoo-ftp-" + [guid]::NewGuid().ToString('n'))
New-Item -ItemType Directory -Force -Path $temp | Out-Null
Expand-Archive -Path $ArchivePath -DestinationPath $temp -Force

$useTls = ($cfg['FTP_USE_TLS'] -eq 'true')
$scheme = if ($useTls) { 'ftps' } else { 'ftp' }
$remote = $cfg['FTP_REMOTE_DIR'].TrimEnd('/')

Write-Host "Upload $temp -> ${scheme}://$($cfg['FTP_HOST'])$remote" -ForegroundColor Cyan

# curl поддерживает FTPS на Windows 10+
$curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
if (-not $curl) { throw 'curl.exe not found' }

function Upload-Dir($localDir, $remoteDir) {
  Get-ChildItem $localDir -Force | ForEach-Object {
    $remotePath = "$remoteDir/$($_.Name)"
    if ($_.PSIsContainer) {
      # MKD может вернуть ошибку если папка есть — игнорируем
      & $curl -sS --ftp-create-dirs -u "$($cfg['FTP_USER']):$($cfg['FTP_PASSWORD'])" "${scheme}://$($cfg['FTP_HOST'])$remotePath/" -Q "MKD $remotePath" 2>$null | Out-Null
      Upload-Dir $_.FullName $remotePath
    } else {
      $url = "${scheme}://$($cfg['FTP_HOST'])$remotePath"
      Write-Host "  -> $remotePath"
      & $curl -sS --ftp-create-dirs -T $_.FullName -u "$($cfg['FTP_USER']):$($cfg['FTP_PASSWORD'])" $url
      if ($LASTEXITCODE -ne 0) { throw "FTP upload failed: $remotePath" }
    }
  }
}

Upload-Dir $temp $remote
Remove-Item $temp -Recurse -Force
Write-Host 'FTP deploy done.' -ForegroundColor Green
