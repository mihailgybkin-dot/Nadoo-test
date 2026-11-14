# Confirm backend container can reach pay.best2pay.net after connect-host switch.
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
echo "=== container env ==="
docker exec infra-backend-1 printenv PAYGINE_CONNECT_HOST PAYGINE_CONNECT_PORT
echo "=== container curl pay ==="
timeout 10 docker exec infra-backend-1 wget -q -T 7 -O /dev/null https://pay.best2pay.net/ 2>&1
echo docker_pay_exit=$?
echo "=== host sni register ==="
timeout 12 curl -4 -sS -o /tmp/b2p_sni2.txt -w "sni_http=%{http_code}\n" --connect-timeout 8 --connect-to test.best2pay.net:443:pay.best2pay.net:443 -X POST "https://test.best2pay.net/webapi/Register" -d "sector=1" 2>&1 | tail -3
head -c 200 /tmp/b2p_sni2.txt; echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 40
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
