# Upload essential child 3D models into running frontend container (lean deploy excludes public/models).
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot '_deploy-workdir.ps1')
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$ModelsRoot = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\frontend\public\models'

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
if (-not $cfg['VPS_HOST'] -or -not $cfg['VPS_USER'] -or -not $cfg['VPS_PASSWORD']) {
  throw 'Missing VPS_HOST / VPS_USER / VPS_PASSWORD in deploy.env'
}

$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$WorkDir = Get-NadooDeployWorkDir -DeployRoot $DeployRoot

$staging = Join-Path $WorkDir ("child-models-" + [guid]::NewGuid().ToString('n').Substring(0, 8))
$heroesDir = Join-Path $staging 'heroes'
$roomDir = Join-Path $staging 'room'
New-Item -ItemType Directory -Force -Path $heroesDir, $roomDir | Out-Null

# Базовые герои + все room-анимации (аксессуары маркета — отдельным шагом при необходимости).
$heroFiles = @('fox.glb', 'bear.glb', 'eagle.glb')
foreach ($f in $heroFiles) {
  $src = Join-Path $ModelsRoot "heroes\$f"
  if (-not (Test-Path $src)) { throw "Missing $src" }
  Copy-Item $src (Join-Path $heroesDir $f) -Force
}
Get-ChildItem (Join-Path $ModelsRoot 'room\*.glb') | ForEach-Object {
  Copy-Item $_.FullName (Join-Path $roomDir $_.Name) -Force
}

$remoteName = "nadoo-child-models-{0}.tar.gz" -f (Get-Date -Format 'yyyyMMdd-HHmmss')
$tarPath = Join-Path $WorkDir $remoteName
if (Test-Path $tarPath) { Remove-Item -Force $tarPath }
& tar -czf $tarPath -C $staging .
if ($LASTEXITCODE -ne 0) { throw "tar failed: $LASTEXITCODE" }
Remove-Item -Recurse -Force $staging
$mb = [math]::Round((Get-Item $tarPath).Length / 1MB, 1)
Write-Host ("Models archive: {0} MB ({1})" -f $mb, $remoteName) -ForegroundColor Cyan

Write-Host ("=== Upload models to {0} ===" -f $cfg['VPS_HOST']) -ForegroundColor Cyan
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 120
Set-SFTPItem -SessionId $sf.SessionId -Path $tarPath -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$remote = @"
set -e
TAR_NAME=$remoteName
rm -rf /tmp/nadoo-child-models
mkdir -p /tmp/nadoo-child-models
tar -xzf /root/`$TAR_NAME -C /tmp/nadoo-child-models
mkdir -p /opt/nadoo/frontend/public/models/heroes /opt/nadoo/frontend/public/models/room
cp -a /tmp/nadoo-child-models/heroes/. /opt/nadoo/frontend/public/models/heroes/
cp -a /tmp/nadoo-child-models/room/. /opt/nadoo/frontend/public/models/room/
docker exec infra-frontend-1 mkdir -p /usr/share/nginx/html/models/heroes /usr/share/nginx/html/models/room
docker cp /opt/nadoo/frontend/public/models/heroes/. infra-frontend-1:/usr/share/nginx/html/models/heroes/
docker cp /opt/nadoo/frontend/public/models/room/. infra-frontend-1:/usr/share/nginx/html/models/room/
curl -sS -o /dev/null -w "fox.glb:%{http_code} size:%{size_download}\n" --max-time 120 https://app.nadoo.ru/models/heroes/fox.glb
curl -sS -o /dev/null -w "fox-idle:%{http_code} size:%{size_download}\n" --max-time 120 https://app.nadoo.ru/models/room/fox-idle.glb
echo Models sync OK
"@
$remote = $remote -replace "`r`n", "`n" -replace "`r", "`n"
Write-Host '=== Install models into frontend container ===' -ForegroundColor Cyan
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 1800
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
if ($r.ExitStatus -ne 0) { throw "models sync failed: $($r.ExitStatus)" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Models OK' -ForegroundColor Green
