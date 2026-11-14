# Switch live escrow to Paygine test (ESCROW_PROVIDER only). No secret print.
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
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
$cmd = @'
set -e
f=/opt/nadoo/infra/.env
grep -q '^ESCROW_PROVIDER=' "$f" && sed -i 's/^ESCROW_PROVIDER=.*/ESCROW_PROVIDER=paygine/' "$f" || echo 'ESCROW_PROVIDER=paygine' >> "$f"
grep -E '^ESCROW_PROVIDER=|^PAYGINE_API_URL=|^PAYGINE_SECTOR=' "$f"
'@
$cmd = $cmd -replace "`r`n", "`n" -replace "`r", "`n"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 30
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { throw ("switch provider failed: {0}" -f $r.ExitStatus) }
Write-Host 'ESCROW_PROVIDER=paygine on VPS'
