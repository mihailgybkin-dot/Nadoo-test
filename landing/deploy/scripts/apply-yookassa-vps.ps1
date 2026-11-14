# Apply YooKassa keys (+ payout gate) on VPS and restart backend.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop

$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$VpsEnv = Join-Path $InfraDir '.env.vps'
$ComposeFile = Join-Path $InfraDir 'docker-compose.yml'

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}

$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$hostIp = $cfg['VPS_HOST']

# Upload updated .env + compose (payout env vars must be in compose environment:)
$tmpEnv = Join-Path $env:TEMP 'nadoo-vps.env'
$tmpCompose = Join-Path $env:TEMP 'nadoo-docker-compose.yml'
Copy-Item -Force $VpsEnv $tmpEnv
Copy-Item -Force $ComposeFile $tmpCompose
$s = New-SSHSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /root/nadoo-vps.env /root/nadoo-docker-compose.yml' -TimeOut 30 | Out-Null
$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
try {
  Set-SFTPItem -SessionId $sf.SessionId -Path $tmpEnv -Destination /root/
  Set-SFTPItem -SessionId $sf.SessionId -Path $tmpCompose -Destination /root/
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
  Remove-Item -Force $tmpEnv, $tmpCompose -ErrorAction SilentlyContinue
}

if (-not $s) {
  $s = New-SSHSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
}
$cmd = @'
set -e
cp /root/nadoo-vps.env /opt/nadoo/infra/.env
cp /root/nadoo-docker-compose.yml /opt/nadoo/infra/docker-compose.yml
cd /opt/nadoo/infra
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --force-recreate backend
sleep 50
curl -sf http://127.0.0.1:8080/v1/actuator/health
echo
echo -n "SHOP_ID="
docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend printenv YUKASSA_SHOP_ID 2>/dev/null || true
echo -n "PAYOUT_GATE_ID="
docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend printenv YUKASSA_PAYOUT_GATE_ID 2>/dev/null || true
echo -n "PAYOUT_SECRET_SET="
docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend sh -c 'if [ -n "$YUKASSA_PAYOUT_SECRET_KEY" ]; then echo yes; else echo no; fi' 2>/dev/null || true
'@
$cmd = $cmd -replace "`r`n", "`n" -replace "`r", "`n"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 300
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'YooKassa env applied on VPS' -ForegroundColor Green
