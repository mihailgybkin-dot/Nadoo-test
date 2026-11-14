# Point Paygine TCP at pay.best2pay.net (reachable from VPS) while SNI stays test.best2pay.net.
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
grep -q "^PAYGINE_CONNECT_HOST=" "$ENV" || echo "PAYGINE_CONNECT_HOST=pay.best2pay.net" >> "$ENV"
grep -q "^PAYGINE_CONNECT_PORT=" "$ENV" || echo "PAYGINE_CONNECT_PORT=443" >> "$ENV"
sed -i "s/^PAYGINE_CONNECT_HOST=.*/PAYGINE_CONNECT_HOST=pay.best2pay.net/" "$ENV"
sed -i "s/^PAYGINE_CONNECT_PORT=.*/PAYGINE_CONNECT_PORT=443/" "$ENV"
echo "=== connect env ==="
grep -E "^PAYGINE_CONNECT|^PAYGINE_API" "$ENV"
cd /opt/nadoo/infra
docker compose up -d --force-recreate --no-deps backend
sleep 8
docker exec infra-backend-1 printenv PAYGINE_CONNECT_HOST PAYGINE_CONNECT_PORT PAYGINE_API_URL
echo "=== health ==="
timeout 20 wget -q -O - http://127.0.0.1:8080/v1/actuator/health || true
echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 120
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
if ($r.ExitStatus -ne 0) { throw "VPS patch failed exit=$($r.ExitStatus)" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
