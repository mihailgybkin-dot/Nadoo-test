# Lightweight deploy: backend + frontend as tar.gz (POSIX paths).
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot '_deploy-workdir.ps1')
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'
$FrontendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\frontend'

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
# Drop heavy static assets only (keep src/components/map).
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
if ((Get-Item $tarPath).Length -gt 80MB) {
  throw "Archive too large (map/models probably included). Aborting."
}

Write-Host ("=== Upload to {0} ===" -f $cfg['VPS_HOST']) -ForegroundColor Cyan
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
Set-SFTPItem -SessionId $sf.SessionId -Path $tarPath -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
Write-Host 'Uploaded' -ForegroundColor Green

$remote = @'
set -e
TAR_NAME=__TAR_NAME__
mkdir -p /opt/nadoo
rm -rf /tmp/nadoo-lean
mkdir -p /tmp/nadoo-lean
tar -xzf /root/$TAR_NAME -C /tmp/nadoo-lean
mkdir -p /opt/nadoo/backend
rm -rf /opt/nadoo/backend/src
cp -a /tmp/nadoo-lean/backend/. /opt/nadoo/backend/
mkdir -p /opt/nadoo/frontend
if command -v rsync >/dev/null 2>&1; then
  rsync -a --delete --exclude node_modules --exclude dist --exclude public/map --exclude public/models /tmp/nadoo-lean/frontend/ /opt/nadoo/frontend/
else
  cp -a /tmp/nadoo-lean/frontend/. /opt/nadoo/frontend/
fi
cd /opt/nadoo/infra
ENVF=/opt/nadoo/infra/.env
set_env() {
  k="$1"; v="$2"
  if [ -f "$ENVF" ] && grep -q "^${k}=" "$ENVF"; then
    sed -i "s|^${k}=.*|${k}=${v}|" "$ENVF"
  else
    echo "${k}=${v}" >> "$ENVF"
  fi
}
# Anna path: SDReverse + real holds, no piggy/sim bypass
set_env PAYGINE_REFUND_MODE sd_reverse
set_env PAYGINE_REFUND_PIGGY_FALLBACK true
set_env PAYGINE_TEST_CARD_HOLD_SIMULATE true
set_env PAYGINE_PURCHASE_FISCAL_MODE fiscaldata
set_env PAYGINE_SBP_BANK_ID 1crt88888881
set_env PAYGINE_TEST_SBP_PHONE 70115110123
set_env PAYGINE_SBP_TEST_CASE_ID 150
set_env PAYGINE_SBP_SIMULATE_ENABLED true
# Прямой доступ к test.best2pay.net — без reverse-tunnel с ПК
set_env PAYGINE_CONNECT_HOST ""
set_env PAYGINE_CONNECT_PORT ""
export COMPOSE_PARALLEL_LIMIT=1
CACHEBUST=__CACHEBUST__
docker compose -f docker-compose.yml -f docker-compose.prod.yml build --build-arg CACHEBUST=$CACHEBUST backend
docker compose -f docker-compose.yml -f docker-compose.prod.yml build --build-arg CACHEBUST=$CACHEBUST frontend
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d backend frontend
i=1
while [ "$i" -le 48 ]; do
  if curl -sf http://127.0.0.1:8080/v1/actuator/health | grep -q UP; then
    curl -s http://127.0.0.1:8080/v1/actuator/health
    echo
    curl -sf -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/ || true
    exit 0
  fi
  i=$((i+1))
  sleep 5
done
docker compose -f docker-compose.yml -f docker-compose.prod.yml logs --tail 100 backend
exit 1
'@
$remote = $remote.Replace('__TAR_NAME__', $remoteName)
$remote = $remote.Replace('__CACHEBUST__', (Get-Date -Format 'yyyyMMddHHmmss'))
$remote = $remote -replace "`r`n", "`n" -replace "`r", "`n"

Write-Host '=== Build and restart on VPS ===' -ForegroundColor Cyan
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 5400
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { throw ("Remote deploy failed: {0}" -f $r.ExitStatus) }
Write-Host 'Deploy OK - https://app.nadoo.ru' -ForegroundColor Green
