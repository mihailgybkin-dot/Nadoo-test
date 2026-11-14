$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$steps = @(
  'curl -s -o /dev/null -w "http3000:%{http_code}\n" http://127.0.0.1:3000/',
  'curl -s -o /dev/null -w "http80:%{http_code}\n" -H "Host: app.nadoo.ru" http://127.0.0.1/',
  'curl -sk -o /dev/null -w "https443:%{http_code}\n" -H "Host: app.nadoo.ru" https://127.0.0.1/',
  'cat /etc/nginx/sites-enabled/app.nadoo.ru',
  'ls -la /etc/nginx/sites-enabled/',
  'nginx -T 2>/dev/null | grep -A80 "server_name app.nadoo.ru" | head -120'
)
foreach ($step in $steps) {
  Write-Host "=== $step ===" -ForegroundColor Cyan
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 120
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
