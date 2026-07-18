# Apply YooKassa keys on VPS and restart backend.
$ErrorActionPreference = 'Stop'
Import-Module Posh-SSH -ErrorAction Stop

$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$VpsEnv = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra\.env.vps'

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}

$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$hostIp = $cfg['VPS_HOST']

# Upload updated .env
$tmpEnv = Join-Path $env:TEMP 'nadoo-vps.env'
Copy-Item -Force $VpsEnv $tmpEnv
$s = New-SSHSession -ComputerName $hostIp -Credential $cred -AcceptKey -ConnectionTimeout 30
Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /root/nadoo-vps.env' -TimeOut 30 | Out-Null
$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -AcceptKey -ConnectionTimeout 60
try {
  Set-SFTPItem -SessionId $sf.SessionId -Path $tmpEnv -Destination /root/
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
  Remove-Item -Force $tmpEnv -ErrorAction SilentlyContinue
}

if (-not $s) {
  $s = New-SSHSession -ComputerName $hostIp -Credential $cred -AcceptKey -ConnectionTimeout 30
}
$cmd = 'cp /root/nadoo-vps.env /opt/nadoo/infra/.env && cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --force-recreate backend && sleep 50 && curl -sf http://127.0.0.1:8080/v1/actuator/health && echo && docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend printenv YUKASSA_SHOP_ID 2>/dev/null || true'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 300
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'YooKassa env applied on VPS' -ForegroundColor Green
