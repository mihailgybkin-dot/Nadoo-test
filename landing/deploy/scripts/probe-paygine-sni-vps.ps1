# Check if test.best2pay.net answers when TCP goes to pay.best2pay.net (SNI).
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
echo "=== curl SNI test via pay IP ==="
timeout 12 curl -4 -sS -o /tmp/b2p_sni.txt -w "sni_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 8 --connect-to test.best2pay.net:443:pay.best2pay.net:443 -X POST "https://test.best2pay.net/webapi/Register" -d "sector=1" 2>&1 | tail -5
echo "--- body preview ---"
head -c 400 /tmp/b2p_sni.txt; echo
echo "=== openssl sni ==="
echo | timeout 8 openssl s_client -connect pay.best2pay.net:443 -servername test.best2pay.net -brief 2>&1 | head -20
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 40
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
