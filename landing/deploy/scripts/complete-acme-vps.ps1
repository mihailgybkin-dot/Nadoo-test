# Полная процедура ACME: nginx webroot + certbot для api/app.nadoo.ru
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

function Upload-NginxConf($localPath, $remoteName) {
  $tmp = Join-Path $env:TEMP $remoteName
  $text = [IO.File]::ReadAllText($localPath) -replace "`r`n", "`n" -replace "`r", "`n"
  [IO.File]::WriteAllText($tmp, $text, [Text.UTF8Encoding]::new($false))
  $sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
  Set-SFTPItem -SessionId $sf.SessionId -Path $tmp -Destination /root/ -Force
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
}

Write-Host '=== Upload nginx configs ===' -ForegroundColor Cyan
Upload-NginxConf (Join-Path $DeployRoot 'nginx\api.nadoo.ru.conf') 'api.nadoo.ru.conf'
Upload-NginxConf (Join-Path $DeployRoot 'nginx\app.nadoo.ru.conf') 'app.nadoo.ru.conf'

$steps = @(
  'mkdir -p /var/www/certbot/.well-known/acme-challenge && chmod -R 755 /var/www/certbot',
  'cp /root/api.nadoo.ru.conf /etc/nginx/sites-available/api.nadoo.ru',
  'cp /root/app.nadoo.ru.conf /etc/nginx/sites-available/app.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/api.nadoo.ru /etc/nginx/sites-enabled/api.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/app.nadoo.ru /etc/nginx/sites-enabled/app.nadoo.ru',
  'nginx -t && systemctl reload nginx',
  'echo test-acme-ok > /var/www/certbot/.well-known/acme-challenge/acme-selftest',
  'curl -s http://127.0.0.1/.well-known/acme-challenge/acme-selftest -H Host:api.nadoo.ru',
  'curl -s http://127.0.0.1/.well-known/acme-challenge/acme-selftest -H Host:app.nadoo.ru || echo app-dns-pending',
  'certbot certificates 2>&1',
  'certbot certonly --webroot -w /var/www/certbot -d api.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --keep-until-expiring 2>&1',
  'getent hosts app.nadoo.ru >/dev/null && certbot certonly --webroot -w /var/www/certbot -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email 2>&1 || echo "app.nadoo.ru: skip cert (no DNS)"',
  'test -f /etc/letsencrypt/live/app.nadoo.ru/fullchain.pem && certbot --nginx -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --redirect 2>&1 || true',
  'nginx -t && systemctl reload nginx',
  'certbot renew --dry-run 2>&1 | tail -5',
  'echo === health ===',
  'curl -sf https://api.nadoo.ru/v1/actuator/health',
  'curl -s -o /dev/null -w "api-acme-http:%{http_code}\n" http://api.nadoo.ru/.well-known/acme-challenge/acme-selftest',
  'curl -sk -o /dev/null -w "app-https:%{http_code}\n" https://app.nadoo.ru/app/admin 2>/dev/null || echo app-https:pending',
  'rm -f /var/www/certbot/.well-known/acme-challenge/acme-selftest'
)

foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 300
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
  if ($r.ExitStatus -ne 0 -and $step -match 'nginx -t|certonly.*api\.nadoo') {
    throw "Failed ($($r.ExitStatus)): $step"
  }
}

Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host ''
Write-Host 'Done. ACME webroot ready; api.nadoo.ru cert OK.' -ForegroundColor Green
Write-Host 'Re-run domain verification in REG.RU — should pass now.' -ForegroundColor Green
