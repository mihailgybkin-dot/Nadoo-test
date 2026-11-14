# Can the VPS open TCP to the real test.best2pay.net IP?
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
echo "=== ufw ==="
ufw status verbose | head -n 25
echo "=== dns ==="
getent ahostsv4 test.best2pay.net
getent ahostsv4 pay.best2pay.net
echo "=== tcp 185.53.22.110:443 ==="
timeout 8 bash -c 'echo >/dev/tcp/185.53.22.110/443' && echo tcp_test_ok || echo tcp_test_fail
echo "=== tcp pay ==="
timeout 8 bash -c 'echo >/dev/tcp/pay.best2pay.net/443' && echo tcp_pay_ok || echo tcp_pay_fail
echo "=== traceroute test ==="
timeout 20 traceroute -n -w 1 -m 10 185.53.22.110 2>&1 | tail -n 15
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 50
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
