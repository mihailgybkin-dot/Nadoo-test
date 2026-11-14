$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$InfraEnv = Join-Path (Resolve-Path (Join-Path $DeployRoot '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps'

function Read-EnvFile($path) {
  $map = @{}
  Get-Content $path -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $map[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim().Trim('"').Trim("'")
  }
  $map
}

$cfg = Read-EnvFile (Join-Path $DeployRoot 'deploy.env')
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$remote = @'
set +e
php -v | head -1
php -r '$c=require "/var/www/nadoo/landing/api/email-config.php"; echo "host=".$c["smtp_host"]." port=".$c["smtp_port"]." user=".$c["smtp_user"]." passlen=".strlen($c["smtp_password"])."\n";'
php <<'PHP'
<?php
$e=0; $es='';
$fp=@stream_socket_client('tcp://mail.hosting.reg.ru:587', $e, $es, 10);
echo $fp ? "tcp_ok\n" : "tcp_fail $e $es\n";
if (!$fp) exit(0);
stream_set_timeout($fp, 10);
echo fgets($fp);
fwrite($fp, "EHLO nadoo.ru\r\n");
while ($l = fgets($fp)) { echo $l; if (preg_match('/^\d{3} /', $l)) break; }
fwrite($fp, "STARTTLS\r\n");
echo fgets($fp);
$ok = @stream_socket_enable_crypto($fp, true, STREAM_CRYPTO_METHOD_TLS_CLIENT);
echo $ok ? "tls_ok\n" : "tls_fail\n";
if (!$ok) exit(0);
fwrite($fp, "EHLO nadoo.ru\r\n");
while ($l = fgets($fp)) { echo $l; if (preg_match('/^\d{3} /', $l)) break; }
$c = require '/var/www/nadoo/landing/api/email-config.php';
fwrite($fp, "AUTH LOGIN\r\n");
echo fgets($fp);
fwrite($fp, base64_encode($c['smtp_user'])."\r\n");
echo fgets($fp);
fwrite($fp, base64_encode($c['smtp_password'])."\r\n");
echo fgets($fp);
PHP
'@
$remote = $remote -replace "`r`n", "`n" -replace "`r", "`n"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
