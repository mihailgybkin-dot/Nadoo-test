. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$steps = @(
  'docker rm -f infra-frontend-1 2>/dev/null; true',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d frontend 2>&1',
  'sleep 3',
  'docker ps -a --filter name=frontend',
  'docker inspect infra-frontend-1 --format "{{.State.Status}} {{.State.Error}}"',
  'curl -s -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/ || true'
)
foreach ($step in $steps) {
  Write-Host ">>> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 300
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
