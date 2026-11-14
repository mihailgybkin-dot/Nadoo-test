# Применить ACME location для api.nadoo.ru (проверка владения доменом REG.RU)
param(
  [string]$Token,
  [string]$Content
)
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

$local = Join-Path $DeployRoot 'nginx\api.nadoo.ru.conf'
$tmp = Join-Path $env:TEMP 'api.nadoo.ru.conf'
$text = [IO.File]::ReadAllText($local) -replace "`r`n", "`n" -replace "`r", "`n"
[IO.File]::WriteAllText($tmp, $text, [Text.UTF8Encoding]::new($false))

$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $tmp -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$steps = @(
  'mkdir -p /var/www/certbot/.well-known/acme-challenge',
  'cp /root/api.nadoo.ru.conf /etc/nginx/sites-available/api.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/api.nadoo.ru /etc/nginx/sites-enabled/api.nadoo.ru',
  'nginx -t && systemctl reload nginx'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 60
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.ExitStatus -ne 0) { throw "Failed: $step" }
}

if ($Token -and $Content) {
  $safeToken = $Token -replace '[^a-zA-Z0-9_-]', ''
  $safeContent = $Content -replace "'", "'\\''"
  $write = "printf '%s' '$safeContent' > /var/www/certbot/.well-known/acme-challenge/$safeToken"
  Write-Host ">> Writing challenge file" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $write -TimeOut 30
  if ($r.ExitStatus -ne 0) { throw 'Failed to write challenge file' }
}

$testUrl = 'https://api.nadoo.ru/.well-known/acme-challenge/test'
if ($Token) { $testUrl = "https://api.nadoo.ru/.well-known/acme-challenge/$Token" }
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command "curl -sk -o /dev/null -w '%{http_code}' '$testUrl'; echo" -TimeOut 30
Write-Host "Challenge URL status: $($r.Output -join '')" -ForegroundColor Cyan
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Nginx updated. Re-run domain verification in REG.RU panel.' -ForegroundColor Green
