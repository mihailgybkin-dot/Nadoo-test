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
  'df -h / /tmp',
  'rm -f /tmp/k6-*.json /tmp/k6-*.log /tmp/nadoo-k6-*.json /tmp/k6.tgz 2>/dev/null; df -h /tmp',
  'grep RATE_LIMIT /opt/nadoo/infra/.env || echo no_rate_lines',
  'curl -sf -o /dev/null -w "health:%{http_code}\n" https://api.nadoo.ru/v1/actuator/health'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 60
  $r.Output | ForEach-Object { Write-Host $_ }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
