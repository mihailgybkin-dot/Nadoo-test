# Diagnose host.docker.internal vs reverse-tunnel bind from backend container.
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
echo "=== extra_hosts / gateway ==="
docker inspect infra-backend-1 --format "ExtraHosts={{json .HostConfig.ExtraHosts}}"
echo "=== resolve host.docker.internal ==="
docker exec infra-backend-1 getent hosts host.docker.internal
echo "=== networks ==="
docker inspect infra-backend-1 --format "{{range .NetworkSettings.Networks}}gw={{.Gateway}} ip={{.IPAddress}} {{end}}"
echo "=== tcp from backend (busybox wget HTTP on TLS port is ok if not timeout/refused) ==="
docker exec infra-backend-1 sh -c "wget -q -T 4 -O /dev/null http://host.docker.internal:9443/; echo wget_hdi_exit=\$?"
docker exec infra-backend-1 sh -c "wget -q -T 4 -O /dev/null http://172.17.0.1:9443/; echo wget_172_exit=\$?"
echo "=== host listen ==="
ss -lntp | grep 9443 || true
echo "=== backend paygine since 2m ==="
docker logs infra-backend-1 --since 3m 2>&1 | grep -E "SDPayOut|refund fallback|SDReverse|296|337|139|leftover refund|refund deal" | tail -40
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 30
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
