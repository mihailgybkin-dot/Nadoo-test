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
  'getent hosts app.nadoo.ru || nslookup app.nadoo.ru 2>/dev/null || true',
  'ls -la /etc/letsencrypt/live/app.nadoo.ru/ 2>/dev/null || echo no-cert',
  'cat /etc/nginx/sites-enabled/app.nadoo.ru 2>/dev/null | head -40',
  'certbot --nginx -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --redirect 2>&1 || true',
  'nginx -t && systemctl reload nginx',
  'curl -sk -o /dev/null -w "app-https:%{http_code}\n" https://app.nadoo.ru/app/admin || true'
)
foreach ($step in $steps) {
  Write-Host "=== $step ===" -ForegroundColor Cyan
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 180
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
