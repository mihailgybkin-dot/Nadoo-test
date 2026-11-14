# Обновляет PHP email-релей на VPS: SMTP AUTH вместо mail().
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$LandingApi = Join-Path (Split-Path $DeployRoot -Parent) 'api'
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
function Escape-PhpSingle([string]$s) {
  if ($null -eq $s) { return '' }
  return (($s -replace '\\', '\\') -replace "'", "\'")
}

$cfg = Read-EnvFile (Join-Path $DeployRoot 'deploy.env')
$infra = Read-EnvFile $InfraEnv
$secret = $infra['EMAIL_RELAY_SECRET']
if (-not $secret) { throw 'EMAIL_RELAY_SECRET missing' }
$smtpHost = [string]$infra['SMTP_HOST']
$smtpUser = [string]$infra['SMTP_USER']
# В .env часто пишут $$ вместо литерала $ (как в test-smtp-send.ps1)
$smtpPass = ([string]$infra['SMTP_PASSWORD']) -replace '\$\$', '$'
$smtpPort = 587
if ($infra['SMTP_PORT'] -and ($infra['SMTP_PORT'] -as [int])) { $smtpPort = [int]$infra['SMTP_PORT'] }
if (-not $smtpHost -or -not $smtpUser -or -not $smtpPass) { throw 'SMTP_HOST/USER/PASSWORD required in .env.vps' }
Write-Host ("SMTP user={0} passlen={1}" -f $smtpUser, $smtpPass.Length) -ForegroundColor DarkGray

$phpSrc = Join-Path $LandingApi 'send-verification-email.php'
if (-not (Test-Path $phpSrc)) { throw "Missing $phpSrc" }

$configPhp = @"
<?php
return [
    'secret' => '$(Escape-PhpSingle $secret)',
    'from' => 'noreply@nadoo.ru',
    'from_name' => 'Nadoo',
    'smtp_host' => '$(Escape-PhpSingle $smtpHost)',
    'smtp_port' => $smtpPort,
    'smtp_user' => '$(Escape-PhpSingle $smtpUser)',
    'smtp_password' => '$(Escape-PhpSingle $smtpPass)',
];
"@

$tmpDir = Join-Path $env:TEMP ("nadoo-relay-" + [guid]::NewGuid().ToString('n').Substring(0, 8))
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null
Copy-Item $phpSrc (Join-Path $tmpDir 'send-verification-email.php') -Force
[IO.File]::WriteAllText((Join-Path $tmpDir 'email-config.php'), $configPhp, [Text.UTF8Encoding]::new($false))

$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$hostIp = $cfg['VPS_HOST']

$s = New-SSHSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
try {
  Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /root/send-verification-email.php /root/email-config.php' -TimeOut 30 | Out-Null
  Set-SFTPItem -SessionId $sf.SessionId -Path (Join-Path $tmpDir 'send-verification-email.php') -Destination /root/ -Force
  Set-SFTPItem -SessionId $sf.SessionId -Path (Join-Path $tmpDir 'email-config.php') -Destination /root/ -Force
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
  Remove-Item -Recurse -Force $tmpDir -ErrorAction SilentlyContinue
}

$remote = @'
set -e
mkdir -p /var/www/nadoo/landing/api
cp /root/send-verification-email.php /var/www/nadoo/landing/api/send-verification-email.php
cp /root/email-config.php /var/www/nadoo/landing/api/email-config.php
chown www-data:www-data /var/www/nadoo/landing/api/send-verification-email.php /var/www/nadoo/landing/api/email-config.php
chmod 640 /var/www/nadoo/landing/api/email-config.php
chmod 644 /var/www/nadoo/landing/api/send-verification-email.php
# smoke: GET must be 405
curl -s -o /tmp/relay_get.txt -w "%{http_code}" https://nadoo.ru/api/send-verification-email.php
echo
# smoke: SMTP send to noreply
CODE=$(php -r 'echo str_pad((string)random_int(0,999999),6,"0",STR_PAD_LEFT);')
HTTP=$(curl -s -o /tmp/relay_post.txt -w "%{http_code}" -X POST https://nadoo.ru/api/send-verification-email.php \
  -H "Authorization: Bearer __SECRET__" \
  -H "Content-Type: application/json" \
  -d "{\"to\":\"noreply@nadoo.ru\",\"code\":\"$CODE\"}")
echo "POST_HTTP=$HTTP"
cat /tmp/relay_post.txt; echo
grep -q '"ok":true' /tmp/relay_post.txt
'@
$remote = $remote.Replace('__SECRET__', $secret)
$remote = $remote -replace "`r`n", "`n" -replace "`r", "`n"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 120
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { throw "Email relay apply failed: $($r.ExitStatus)" }
Write-Host 'Email relay SMTP applied on VPS' -ForegroundColor Green
