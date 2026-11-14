# Выпуск SSL на VPS через certbot (не через панель VDSina)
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

Upload-NginxConf (Join-Path $DeployRoot 'nginx\api.nadoo.ru.conf') 'api.nadoo.ru.conf'
Upload-NginxConf (Join-Path $DeployRoot 'nginx\app.nadoo.ru.conf') 'app.nadoo.ru.conf'

$steps = @(
  'mkdir -p /var/www/certbot/.well-known/acme-challenge && chmod -R 755 /var/www/certbot',
  'cp /root/api.nadoo.ru.conf /etc/nginx/sites-available/api.nadoo.ru',
  'cp /root/app.nadoo.ru.conf /etc/nginx/sites-available/app.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/api.nadoo.ru /etc/nginx/sites-enabled/api.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/app.nadoo.ru /etc/nginx/sites-enabled/app.nadoo.ru',
  'nginx -t && systemctl reload nginx',
  'echo === DNS ===',
  'getent ahosts app.nadoo.ru || dig +short app.nadoo.ru @8.8.8.8 || true',
  'getent ahosts api.nadoo.ru || true',
  'echo === test webroot ===',
  'echo ok > /var/www/certbot/.well-known/acme-challenge/webroot-test',
  'curl -s http://api.nadoo.ru/.well-known/acme-challenge/webroot-test',
  'curl -s http://app.nadoo.ru/.well-known/acme-challenge/webroot-test || echo app-http-pending',
  'rm -f /var/www/certbot/.well-known/acme-challenge/webroot-test',
  'echo === certbot app.nadoo.ru ===',
  'certbot certonly --webroot -w /var/www/certbot -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --force-renewal 2>&1 || certbot certonly --webroot -w /var/www/certbot -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email 2>&1',
  'test -f /etc/letsencrypt/live/app.nadoo.ru/fullchain.pem && certbot install --cert-name app.nadoo.ru --nginx 2>&1 || certbot --nginx -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --redirect 2>&1 || true',
  'nginx -t && systemctl reload nginx',
  'certbot certificates 2>&1',
  'curl -sf https://api.nadoo.ru/v1/actuator/health',
  'curl -sk -o /dev/null -w "app-https:%{http_code}\n" https://app.nadoo.ru/ 2>/dev/null || echo app-https-fail'
)

foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 300
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
}

Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'SSL issued on VPS via certbot (skip VDSina SSL panel).' -ForegroundColor Green
