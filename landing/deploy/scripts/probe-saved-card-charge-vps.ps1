# Saved-card charge logs + whether tokens exist (no secrets / no token values).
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
echo "=== hold/charge logs ==="
docker logs infra-backend-1 --since 12h 2>&1 | grep -E "saved-card|falling back|createHold|charged saved|needs 3DS|non-XML|Paygine Register ok" | tail -80
echo "=== cards ==="
docker exec infra-postgres-1 psql -U platform -d platform -c "SELECT provider, payment_method_id, card_last4, (card_token IS NOT NULL AND length(btrim(card_token)) > 0) AS has_token, is_primary, created_at FROM user_payment_methods ORDER BY created_at DESC LIMIT 15;"
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 50
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
