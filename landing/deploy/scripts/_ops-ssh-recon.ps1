. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ErrorAction Stop
$steps = @(
  'curl -sf https://api.nadoo.ru/v1/actuator/health',
  'curl -sk -o /dev/null -w "prometheus_ext:%{http_code}\n" https://api.nadoo.ru/v1/actuator/prometheus',
  'curl -sk -o /dev/null -w "app:%{http_code}\n" https://app.nadoo.ru/',
  'docker ps --format "{{.Names}} {{.Status}} {{.Ports}}"',
  'free -h | head -3',
  'nproc',
  'df -h / | tail -1',
  'docker stats --no-stream 2>/dev/null || docker stats --no-stream',
  'curl -sf http://127.0.0.1:8080/v1/actuator/prometheus -o /dev/null -w "prometheus_int:%{http_code}\n" || curl -sf http://localhost:8080/v1/actuator/prometheus -o /dev/null -w "prometheus_local:%{http_code}\n"',
  'docker network ls',
  'ls -la /opt/nadoo/infra/',
  'grep -E "rate|RATE" /opt/nadoo/infra/.env 2>/dev/null; true',
  'curl -sf "https://api.nadoo.ru/v1/rental-listings?lat_min=55.6&lat_max=55.9&lon_min=37.4&lon_max=37.8" | wc -c',
  'curl -sf "https://api.nadoo.ru/v1/task-listings?lat_min=55.6&lat_max=55.9&lon_min=37.4&lon_max=37.8" | wc -c',
  'which k6 || echo k6_not_installed'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 90
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
