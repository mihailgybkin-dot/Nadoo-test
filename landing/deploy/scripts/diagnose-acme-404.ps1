. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$token = '9-1kj-XkxeMFrwWppiMcM_SPPK800lVoH6XkXy7AniQ'
$steps = @(
  "cat /etc/nginx/sites-enabled/api.nadoo.ru",
  "ls -la /var/www/certbot/.well-known/acme-challenge/ 2>/dev/null || echo empty",
  "curl -sv http://127.0.0.1/.well-known/acme-challenge/$token -H 'Host: api.nadoo.ru' 2>&1 | tail -5",
  "curl -sv http://api.nadoo.ru/.well-known/acme-challenge/$token 2>&1 | tail -5",
  "getent hosts app.nadoo.ru; getent hosts api.nadoo.ru"
)
foreach ($step in $steps) {
  Write-Host "=== $step ===" -ForegroundColor Cyan
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 60
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
