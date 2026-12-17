# OpenSSH fallback when Posh-SSH SFTP times out.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
. (Join-Path $PSScriptRoot '_deploy-workdir.ps1')

$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'
$FrontendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\frontend'

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
if (-not $cfg['VPS_HOST'] -or -not $cfg['VPS_USER']) {
  throw 'Missing VPS_HOST / VPS_USER in deploy.env'
}

$vpsHost = $cfg['VPS_HOST']
$vpsUser = $cfg['VPS_USER']
$vpsPort = if ($cfg['VPS_SSH_PORT']) { [int]$cfg['VPS_SSH_PORT'] } else { 587 }
$key = $global:NadooDeployKey

$WorkDir = Get-NadooDeployWorkDir -DeployRoot $DeployRoot
$env:TEMP = $WorkDir
$env:TMP = $WorkDir
$staging = Join-Path $WorkDir ("lean-" + [guid]::NewGuid().ToString('n').Substring(0, 8))
$be = Join-Path $staging 'backend'
$fe = Join-Path $staging 'frontend'
New-Item -ItemType Directory -Force -Path $be, $fe | Out-Null

Write-Host '=== Pack lean backend + frontend ===' -ForegroundColor Cyan
Copy-Item (Join-Path $BackendDir 'pom.xml') $be
Copy-Item (Join-Path $BackendDir 'Dockerfile') $be
Copy-Item -Recurse -Force (Join-Path $BackendDir 'src') (Join-Path $be 'src')
robocopy $FrontendDir $fe /E /XD node_modules dist .git .vite coverage /XF *.log /NFL /NDL /NJH /NJS /nc /ns /np | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy frontend failed: $LASTEXITCODE" }
foreach ($drop in @('public\map', 'public\models')) {
  $p = Join-Path $fe $drop
  if (Test-Path $p) { Remove-Item -Recurse -Force $p }
}

$remoteName = "nadoo-lean-{0}.tar.gz" -f (Get-Date -Format 'yyyyMMdd-HHmmss')
$tarPath = Join-Path $WorkDir $remoteName
if (Test-Path $tarPath) { Remove-Item -Force $tarPath }
& tar -czf $tarPath -C $staging .
if ($LASTEXITCODE -ne 0) { throw "tar failed: $LASTEXITCODE" }
Remove-Item -Recurse -Force $staging
$mb = [math]::Round((Get-Item $tarPath).Length / 1MB, 1)
Write-Host ("Archive: {0} MB ({1})" -f $mb, $remoteName) -ForegroundColor Cyan

$sshBase = @(
  '-i', $key,
  '-p', "$vpsPort",
  '-o', 'StrictHostKeyChecking=accept-new',
  '-o', 'ConnectTimeout=120',
  '-o', 'ServerAliveInterval=15'
)
$scpBase = @(
  '-i', $key,
  '-P', "$vpsPort",
  '-o', 'StrictHostKeyChecking=accept-new',
  '-o', 'ConnectTimeout=120'
)
$target = "{0}@{1}" -f $vpsUser, $vpsHost

Write-Host ("=== OpenSSH upload to {0}:{1} ===" -f $vpsHost, $vpsPort) -ForegroundColor Cyan
& scp @scpBase $tarPath ("{0}:/root/{1}" -f $target, $remoteName)
if ($LASTEXITCODE -ne 0) { throw "scp archive failed: $LASTEXITCODE" }
Write-Host 'Uploaded' -ForegroundColor Green

$cacheBust = Get-Date -Format 'yyyyMMddHHmmss'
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
  'ENVF=/opt/nadoo/infra/.env',
  'set_env() { k="$1"; v="$2"; if [ -f "$ENVF" ] && grep -q "^${k}=" "$ENVF"; then sed -i "s|^${k}=.*|${k}=${v}|" "$ENVF"; else echo "${k}=${v}" >> "$ENVF"; fi; }',
  'set_env PAYGINE_REFUND_MODE sd_reverse',
  'set_env PAYGINE_REFUND_PIGGY_FALLBACK true',
  'set_env PAYGINE_TEST_CARD_HOLD_SIMULATE false',
  'set_env PAYGINE_PURCHASE_FISCAL_MODE fiscaldata',
  'set_env PAYGINE_SBP_BANK_ID 1crt88888881',
  'set_env PAYGINE_TEST_SBP_PHONE 70115110123',
  'set_env PAYGINE_SBP_TEST_CASE_ID 150',
  'set_env PAYGINE_SBP_SIMULATE_ENABLED true',
  'export COMPOSE_PARALLEL_LIMIT=1',
  "CACHEBUST=$cacheBust",
  'docker compose -f docker-compose.yml -f docker-compose.prod.yml build --build-arg CACHEBUST=$CACHEBUST backend',
  'docker compose -f docker-compose.yml -f docker-compose.prod.yml build --build-arg CACHEBUST=$CACHEBUST frontend',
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
& scp @scpBase $remoteFile ("{0}:/root/remote-deploy.sh" -f $target)
if ($LASTEXITCODE -ne 0) { throw "scp remote script failed: $LASTEXITCODE" }

Write-Host '=== Build and restart on VPS ===' -ForegroundColor Cyan
& ssh @sshBase $target 'bash /root/remote-deploy.sh'
if ($LASTEXITCODE -ne 0) { throw "Remote deploy failed: $LASTEXITCODE" }
Write-Host 'Deploy OK - https://app.nadoo.ru' -ForegroundColor Green
