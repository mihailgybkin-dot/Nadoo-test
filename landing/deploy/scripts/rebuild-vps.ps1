. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
# Только пересборка на VPS (архивы уже в /root)
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$steps = @(
  'unzip -o /root/nadoo-backend.zip -d /opt/nadoo/backend; test $? -le 1',
  'unzip -o /root/nadoo-frontend.zip -d /opt/nadoo/frontend; test $? -le 1',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build backend frontend',
  'docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml exec -T backend printenv SMS_STUB_MODE SMS_STUB_CODE SMS_ENABLED',
  'curl -sf http://127.0.0.1:8080/v1/actuator/health',
  'curl -sf -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 3600
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.ExitStatus -ne 0) { throw "Failed: $step" }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Rebuild OK' -ForegroundColor Green
