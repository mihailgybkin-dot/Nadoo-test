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
  'cat /etc/nginx/sites-enabled/api.nadoo.ru 2>/dev/null | head -80',
  'docker inspect infra-backend-1 --format "{{range .NetworkSettings.Networks}}{{.NetworkID}}{{end}}"',
  'docker network inspect infra_default --format "{{range .Containers}}{{.Name}} {{end}}"'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 60
  $r.Output | ForEach-Object { Write-Host $_ }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
