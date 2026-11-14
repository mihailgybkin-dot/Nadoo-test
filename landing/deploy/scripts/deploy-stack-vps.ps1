# Деплой backend + PostgreSQL на VPS.
param(
  [string] $EnvFile,
  [switch] $BootstrapOnly,
  [switch] $SkipBootstrap
)

$ErrorActionPreference = 'Stop'
$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'

if (-not $EnvFile) { $EnvFile = Join-Path $DeployRoot 'deploy.env' }
if (-not (Test-Path $EnvFile)) {
  throw "Create $EnvFile from deploy.env.example"
}

function Read-EnvFile($path) {
  $map = @{}
  Get-Content $path -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $k = $line.Substring(0, $i).Trim()
    $v = $line.Substring($i + 1).Trim().Trim('"').Trim("'")
    $map[$k] = $v
  }
  return $map
}

$cfg = Read-EnvFile $EnvFile
foreach ($key in @('VPS_HOST', 'VPS_USER')) {
  if (-not $cfg[$key]) { throw "Missing $key in $EnvFile" }
}

$port = if ($cfg['VPS_PORT']) { $cfg['VPS_PORT'] } else { '22' }
$appDir = if ($cfg['VPS_APP_DIR']) { $cfg['VPS_APP_DIR'] } else { '/opt/nadoo' }
$sshKey = $cfg['VPS_SSH_KEY']
if ($sshKey -and -not [IO.Path]::IsPathRooted($sshKey)) { $sshKey = Join-Path $DeployRoot $sshKey }
$sshArgs = @('-p', $port, '-o', 'StrictHostKeyChecking=accept-new', '-o', 'BatchMode=yes')
$scpArgs = @('-P', $port, '-o', 'StrictHostKeyChecking=accept-new', '-o', 'BatchMode=yes')
if ($sshKey -and (Test-Path -LiteralPath $sshKey)) {
  $sshArgs += @('-i', $sshKey)
  $scpArgs += @('-i', $sshKey)
}
$target = "$($cfg['VPS_USER'])@$($cfg['VPS_HOST'])"
$scp = (Get-Command scp.exe -ErrorAction SilentlyContinue).Source
$ssh = (Get-Command ssh.exe -ErrorAction SilentlyContinue).Source
if (-not $scp -or -not $ssh) { throw 'OpenSSH (scp/ssh) required' }

$infraEnv = Join-Path $InfraDir '.env.vps'
if (-not (Test-Path $infraEnv)) {
  & (Join-Path $PSScriptRoot 'ensure-infra-env.ps1')
}
if (-not (Test-Path $infraEnv) -and -not $BootstrapOnly) {
  throw "Missing $infraEnv"
}

if (-not $SkipBootstrap) {
  Write-Host '=== Bootstrap VPS (Docker, nginx, SSL) ===' -ForegroundColor Cyan
  & $scp @scpArgs (Join-Path $DeployRoot 'scripts\bootstrap-vps.sh') "${target}:/tmp/bootstrap-vps.sh"
  & $scp @scpArgs (Join-Path $DeployRoot 'nginx\api.nadoo.ru.conf') "${target}:/tmp/api.nadoo.ru.conf"
  & $ssh @sshArgs $target 'chmod +x /tmp/bootstrap-vps.sh && sudo bash /tmp/bootstrap-vps.sh'
  if ($LASTEXITCODE -ne 0) { throw "bootstrap failed: $LASTEXITCODE" }
}

if ($BootstrapOnly) {
  Write-Host 'Bootstrap only — done.' -ForegroundColor Green
  exit 0
}

Write-Host '=== Pack backend + infra ===' -ForegroundColor Cyan
$staging = Join-Path $env:TEMP "nadoo-stack-$([guid]::NewGuid().ToString('n').Substring(0,8))"
New-Item -ItemType Directory -Force -Path $staging | Out-Null
Copy-Item -Recurse -Force $InfraDir (Join-Path $staging 'infra')
Copy-Item -Recurse -Force $BackendDir (Join-Path $staging 'backend')
# prod env на сервер (не локальный dev .env)
Copy-Item -Force $infraEnv (Join-Path $staging 'infra\.env')
foreach ($d in @('backend\target')) {
  $p = Join-Path $staging $d
  if (Test-Path $p) { Remove-Item -Recurse -Force $p }
}

$zipPath = Join-Path $env:TEMP 'nadoo-stack.zip'
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipPath -Force
Remove-Item -Recurse -Force $staging

Write-Host "=== Upload ($([math]::Round((Get-Item $zipPath).Length/1MB, 1)) MB) ===" -ForegroundColor Cyan
& $scp @scpArgs $zipPath "${target}:/tmp/nadoo-stack.zip"
if ($LASTEXITCODE -ne 0) { throw "scp failed" }

$remoteScript = @"
set -e
sudo mkdir -p '$appDir'
sudo rm -rf '$appDir'/infra '$appDir'/backend
sudo unzip -o /tmp/nadoo-stack.zip -d '$appDir'
rm -f /tmp/nadoo-stack.zip
cd '$appDir'/infra
sudo docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build postgres backend
echo 'Waiting for backend health (up to 15 min)...'
for i in \$(seq 1 90); do
  if curl -sf http://127.0.0.1:8080/v1/actuator/health 2>/dev/null | grep -q UP; then
    echo 'Backend UP:'
    curl -s http://127.0.0.1:8080/v1/actuator/health
    exit 0
  fi
  sleep 10
done
echo 'Backend not healthy — logs:'
sudo docker compose -f docker-compose.yml -f docker-compose.prod.yml logs --tail 80 backend
exit 1
"@

Write-Host '=== Docker build + start on server ===' -ForegroundColor Cyan
& $ssh @sshArgs $target $remoteScript
if ($LASTEXITCODE -ne 0) { throw "deploy failed: $LASTEXITCODE" }

Write-Host ''
Write-Host 'Done: https://api.nadoo.ru/v1/actuator/health' -ForegroundColor Green
