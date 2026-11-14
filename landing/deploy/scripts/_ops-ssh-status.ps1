. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$steps = @(
  'k6 version 2>&1 || echo NO_K6',
  'ls -la /opt/nadoo/load-tests/ 2>&1',
  'docker ps --format "{{.Names}} {{.Status}}" | grep -E "prometheus|grafana|node"',
  'curl -sf -o /dev/null -w "prom:%{http_code}\n" http://127.0.0.1:8080/v1/actuator/prometheus',
  'curl -sf http://127.0.0.1:9090/-/healthy 2>&1 || echo NO_PROM'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 120
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
