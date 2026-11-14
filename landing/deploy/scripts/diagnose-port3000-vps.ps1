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
  'ss -tlnp | grep 3000 || true',
  'ss -tlnp | grep 5173 || true',
  'lsof -i :3000 2>/dev/null || true',
  'fuser -v 3000/tcp 2>&1 || true',
  'ps aux | grep docker-proxy | grep 3000 || true',
  'docker ps -a --format "{{.Names}} {{.Ports}}" | grep 3000 || true',
  'iptables -t nat -L DOCKER -n 2>/dev/null | grep 3000 || true'
)
foreach ($step in $steps) {
  Write-Host "=== $step ===" -ForegroundColor Cyan
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 60
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
