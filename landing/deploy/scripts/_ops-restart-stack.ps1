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
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml restart backend frontend',
  'sleep 45',
  'curl -sf https://api.nadoo.ru/v1/actuator/health || curl -sf http://127.0.0.1:8080/v1/actuator/health',
  'curl -sk -o /dev/null -w "app:%{http_code}\n" https://app.nadoo.ru/',
  'docker ps --format "{{.Names}} {{.Status}}" | head -6'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 300
  $r.Output | ForEach-Object { Write-Host $_ }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
