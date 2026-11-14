# Исправление 404 на https://app.nadoo.ru — добавляет SSL server block и выпускает сертификат.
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

$appConf = Join-Path $env:TEMP 'app.nadoo.ru.conf'
$text = [IO.File]::ReadAllText((Join-Path $DeployRoot 'nginx\app.nadoo.ru.conf')) -replace "`r`n", "`n" -replace "`r", "`n"
[IO.File]::WriteAllText($appConf, $text, [Text.UTF8Encoding]::new($false))
$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $appConf -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$steps = @(
  'mkdir -p /var/www/certbot',
  'cp /root/app.nadoo.ru.conf /etc/nginx/sites-available/app.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/app.nadoo.ru /etc/nginx/sites-enabled/app.nadoo.ru',
  'test -f /etc/letsencrypt/live/app.nadoo.ru/fullchain.pem || certbot certonly --webroot -w /var/www/certbot -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email',
  'nginx -t && systemctl reload nginx',
  'curl -sk -o /dev/null -w "https:%{http_code}\n" https://app.nadoo.ru/',
  'curl -sk -o /dev/null -w "admin:%{http_code}\n" https://app.nadoo.ru/app/admin'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor Cyan
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 300
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
  if ($r.ExitStatus -ne 0 -and $step -notmatch 'certbot') { throw "Failed: $step" }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'app.nadoo.ru HTTPS fixed.' -ForegroundColor Green
