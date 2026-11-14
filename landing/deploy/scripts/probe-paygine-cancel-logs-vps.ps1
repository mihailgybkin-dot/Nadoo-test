# Recent Paygine reverse/cancel logs and last cancelled rental escrow (no secrets).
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
echo "=== logs reverse since 3h ==="
docker logs infra-backend-1 --since 20m 2>&1 | grep -E "payout Register|SDPayOutSBP|User not found|refund deal|leftover refund|refund still pending|SDPayOut error|not approved|177" | tail -80
echo "=== last cancelled rental escrows ==="
docker exec infra-postgres-1 psql -U platform -d platform -c "SELECT d.id, d.status, d.payment_rail, d.completed_at, e.status AS escrow, e.amount_rub, e.settled_gross_rub, e.refunded_gross_rub, e.external_payment_id, left(COALESCE(e.external_deal_id,''),36) AS sd_ref FROM deals d JOIN deal_escrow e ON e.deal_id=d.id WHERE d.deal_type='rental' AND d.status='cancelled' ORDER BY d.completed_at DESC NULLS LAST LIMIT 5;"
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 45
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
