# Probe Paygine connect env, :9443 tunnel, and Best2Pay reachability from VPS.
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
set +e
echo "=== PAYGINE_CONNECT env ==="
grep -E "^PAYGINE_CONNECT|^PAYGINE_API" /opt/nadoo/infra/.env | sed "s/PASSWORD=.*/PASSWORD=***/"
echo "=== listen 9443 ==="
ss -lntp 2>/dev/null | grep 9443 || netstat -lntp 2>/dev/null | grep 9443 || echo "9443_not_listening"
echo "=== curl pay.best2pay.net ==="
timeout 8 curl -4 -sS -o /dev/null -w "pay_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 6 https://pay.best2pay.net/ 2>&1 | tail -3
echo "=== curl test.best2pay.net ==="
timeout 8 curl -4 -sS -o /dev/null -w "test_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 6 https://test.best2pay.net/ 2>&1 | tail -5
echo "=== docker to host.docker.internal:9443 ==="
timeout 6 docker exec infra-backend-1 wget -q -T 4 -O /dev/null http://host.docker.internal:9443/ 2>&1
echo docker_9443_exit=$?
echo "=== backend last paygine ==="
docker logs infra-backend-1 --since 6h 2>&1 | grep -iE "Paygine|best2pay|туннель|9443" | tail -25
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 55
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
