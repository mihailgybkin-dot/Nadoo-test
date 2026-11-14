# Restore Paygine TCP tunnel host on VPS and recreate backend.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 20
$cmd = @'
set -e
ENV=/opt/nadoo/infra/.env
sed -i "s/^PAYGINE_CONNECT_HOST=.*/PAYGINE_CONNECT_HOST=host.docker.internal/" "$ENV"
sed -i "s/^PAYGINE_CONNECT_PORT=.*/PAYGINE_CONNECT_PORT=9443/" "$ENV"
echo "=== connect env ==="
grep -E "^PAYGINE_CONNECT|^PAYGINE_API" "$ENV"
echo "=== listen 9443 ==="
ss -lntp 2>/dev/null | grep 9443 || echo "9443_not_listening"
cd /opt/nadoo/infra
docker compose up -d --force-recreate --no-deps backend
sleep 8
docker exec infra-backend-1 printenv PAYGINE_CONNECT_HOST PAYGINE_CONNECT_PORT
timeout 15 wget -q -O - http://127.0.0.1:8080/v1/actuator/health || true
echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 120
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
if ($r.ExitStatus -ne 0) { throw "restore tunnel host failed exit=$($r.ExitStatus)" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
