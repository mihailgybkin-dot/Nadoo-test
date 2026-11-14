. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$infra = @{}; Get-Content (Join-Path (Resolve-Path (Join-Path $DeployRoot '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $infra[$matches[1].Trim()] = $matches[2].Trim() }
}
$secret = $infra['EMAIL_RELAY_SECRET']
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$localConf = Join-Path $env:TEMP 'nadoo.ru.conf'
$text = [IO.File]::ReadAllText((Join-Path $DeployRoot 'nginx\nadoo.ru.conf')) -replace "`r`n","`n" -replace "`r","`n"
$text = $text -replace 'unix:/run/php/php-fpm.sock','unix:/run/php/php8.5-fpm.sock'
[IO.File]::WriteAllText($localConf, $text, [Text.UTF8Encoding]::new($false))
Set-SFTPItem -SessionId $sf.SessionId -Path $localConf -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$phpConfig = @"
<?php
return [
    'secret' => '$secret',
    'from' => 'noreply@nadoo.ru',
    'from_name' => 'Nadoo',
];
"@
$localPhp = Join-Path $env:TEMP 'email-config.php'
[IO.File]::WriteAllText($localPhp, $phpConfig, [Text.UTF8Encoding]::new($false))
$sf2 = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf2.SessionId -Path $localPhp -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf2.SessionId | Out-Null

$cmd = @"
cp /root/nadoo.ru.conf /etc/nginx/sites-available/nadoo.ru
cp /root/email-config.php /var/www/nadoo/landing/api/email-config.php
chown www-data:www-data /var/www/nadoo/landing/api/email-config.php
nginx -t && systemctl reload nginx
curl -sf https://nadoo.ru/ -o /dev/null -w 'landing:%{http_code}\n'
curl -sf https://nadoo.ru/api/send-verification-email.php; echo
"@
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 120
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Write-Host "Exit: $($r.ExitStatus)"
Remove-SSHSession -SessionId $s.SessionId | Out-Null
