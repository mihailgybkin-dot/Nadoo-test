# Probe VPS + backend container reachability to Best2Pay test (short timeouts).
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
echo "=== host getent ==="
getent ahosts test.best2pay.net 2>/dev/null | head -20
echo "=== host A/AAAA ==="
getent ahostsv4 test.best2pay.net 2>/dev/null | head -8
getent ahostsv6 test.best2pay.net 2>/dev/null | head -8
echo "=== host curl4 yookassa ==="
timeout 10 curl -4 -sS -o /dev/null -w "yoo4 http=%{http_code} connect=%{time_connect} total=%{time_total}\n" --connect-timeout 7 https://api.yookassa.ru/ 2>&1 | tail -3
echo "=== host curl4 best2pay ==="
timeout 10 curl -4 -sS -o /dev/null -w "b2p4 http=%{http_code} connect=%{time_connect} total=%{time_total}\n" --connect-timeout 7 https://test.best2pay.net/ 2>&1 | tail -5
echo "=== host curl6 best2pay ==="
timeout 10 curl -6 -sS -o /dev/null -w "b2p6 http=%{http_code} connect=%{time_connect} total=%{time_total}\n" --connect-timeout 7 https://test.best2pay.net/ 2>&1 | tail -5
echo "=== docker wget yookassa ==="
timeout 10 docker exec infra-backend-1 wget -q -T 7 -O /dev/null https://api.yookassa.ru/ 2>&1
echo "docker_yoo_exit=$?"
echo "=== docker wget4 best2pay ==="
timeout 12 docker exec infra-backend-1 wget -q -T 8 -O - https://test.best2pay.net/webapi/Register 2>&1 | head -c 200
echo
echo "docker_b2p_exit=$?"
echo "=== docker getent ==="
timeout 8 docker exec infra-backend-1 getent hosts test.best2pay.net 2>&1 | head -10
echo "=== ufw ==="
ufw status 2>/dev/null | head -8
echo "=== iptables OUTPUT policy ==="
iptables -L OUTPUT -n 2>/dev/null | head -12
'@
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 90
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
