# Finish deploy using already-uploaded archive (OpenSSH).
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
. (Join-Path $PSScriptRoot '_deploy-workdir.ps1')

$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$vpsHost = $cfg['VPS_HOST']
$vpsUser = $cfg['VPS_USER']
$key = $global:NadooDeployKey
$target = "{0}@{1}" -f $vpsUser, $vpsHost
$WorkDir = Get-NadooDeployWorkDir -DeployRoot $DeployRoot

$remoteName = $args[0]
if (-not $remoteName) {
  $tar = Get-ChildItem $WorkDir -Filter 'nadoo-lean-*.tar.gz' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
  if (-not $tar) { throw 'No nadoo-lean-*.tar.gz in workdir' }
  $remoteName = $tar.Name
}

$sshBase = @(
  '-i', $key,
  '-o', 'StrictHostKeyChecking=accept-new',
  '-o', 'ConnectTimeout=180',
  '-o', 'ServerAliveInterval=15'
)

$remoteLines = @(
  'set -e',
  "TAR_NAME=$remoteName",
  'mkdir -p /opt/nadoo',
  'rm -rf /tmp/nadoo-lean',
  'mkdir -p /tmp/nadoo-lean',
  'tar -xzf /root/$TAR_NAME -C /tmp/nadoo-lean',
  'mkdir -p /opt/nadoo/backend',
  'rm -rf /opt/nadoo/backend/src',
  'cp -a /tmp/nadoo-lean/backend/. /opt/nadoo/backend/',
  'mkdir -p /opt/nadoo/frontend',
  'if command -v rsync >/dev/null 2>&1; then',
  '  rsync -a --delete --exclude node_modules --exclude dist --exclude public/map --exclude public/models /tmp/nadoo-lean/frontend/ /opt/nadoo/frontend/',
  'else',
  '  cp -a /tmp/nadoo-lean/frontend/. /opt/nadoo/frontend/',
  'fi',
  'cd /opt/nadoo/infra',
  'export COMPOSE_PARALLEL_LIMIT=1',
  'docker compose -f docker-compose.yml -f docker-compose.prod.yml build backend',
  'docker compose -f docker-compose.yml -f docker-compose.prod.yml build frontend',
  'docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d backend frontend',
  'i=1',
  'while [ "$i" -le 48 ]; do',
  '  if curl -sf http://127.0.0.1:8080/v1/actuator/health | grep -q UP; then',
  '    curl -s http://127.0.0.1:8080/v1/actuator/health',
  '    echo',
  '    curl -sf -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/ || true',
  '    exit 0',
  '  fi',
  '  i=$((i+1))',
  '  sleep 5',
  'done',
  'docker compose -f docker-compose.yml -f docker-compose.prod.yml logs --tail 100 backend',
  'exit 1'
)
$remoteFile = Join-Path $WorkDir 'remote-deploy.sh'
[IO.File]::WriteAllText($remoteFile, (($remoteLines -join "`n") + "`n"))

Write-Host ("Using archive: {0}" -f $remoteName) -ForegroundColor Cyan
Write-Host '=== Upload remote script ===' -ForegroundColor Cyan
& scp @sshBase $remoteFile ("{0}:/root/remote-deploy.sh" -f $target)
if ($LASTEXITCODE -ne 0) { throw "scp remote script failed: $LASTEXITCODE" }

Write-Host '=== Build and restart on VPS ===' -ForegroundColor Cyan
& ssh @sshBase $target 'bash /root/remote-deploy.sh'
if ($LASTEXITCODE -ne 0) { throw "Remote deploy failed: $LASTEXITCODE" }
Write-Host 'Deploy OK - https://app.nadoo.ru' -ForegroundColor Green
