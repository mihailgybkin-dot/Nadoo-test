# Применить SMTP-настройки на VPS и перезапустить backend.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$InfraEnv = Join-Path (Resolve-Path (Join-Path $DeployRoot '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps'
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $InfraEnv -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$steps = @(
  'cp /root/.env.vps /opt/nadoo/infra/.env',
  'timeout 8 bash -c "echo >/dev/tcp/mail.hosting.reg.ru/587" && echo smtp587:OK || echo smtp587:FAIL',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build backend',
  'for i in $(seq 1 60); do if curl -sf http://127.0.0.1:8080/v1/actuator/health | grep -q UP; then curl -s http://127.0.0.1:8080/v1/actuator/health; docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml exec -T backend printenv SMTP_HOST SMTP_PORT SMTP_USER SMTP_FROM; exit 0; fi; sleep 5; done; exit 1'
)
foreach ($step in $steps) {
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 900
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
  if ($r.ExitStatus -ne 0) { throw "Failed ($($r.ExitStatus)): $step" }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'SMTP config applied.' -ForegroundColor Green
