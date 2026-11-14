# Ждёт появления app.nadoo.ru в DNS, затем выпускает SSL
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

$found = $false
foreach ($i in 1..12) {
  Write-Host "DNS check attempt $i/12..." -ForegroundColor Cyan
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'dig +short app.nadoo.ru @ns1.vdsina.ru' -TimeOut 30
  $ip = ($r.Output | Where-Object { $_ -match '\d+\.\d+\.\d+\.\d+' } | Select-Object -First 1)
  if ($ip -eq '138.16.177.169') {
    Write-Host "app.nadoo.ru -> $ip OK" -ForegroundColor Green
    $found = $true
    break
  }
  Write-Host "app.nadoo.ru not in DNS yet (got: $($r.Output -join ' '))"
  if ($i -lt 12) { Start-Sleep -Seconds 30 }
}

if (-not $found) {
  Remove-SSHSession -SessionId $s.SessionId | Out-Null
  Write-Host ''
  Write-Host 'Запись в панели VDSina есть, но на ns1.vdsina.ru её пока нет.' -ForegroundColor Yellow
  Write-Host 'Попробуйте: удалить запись app и создать заново (тип A, хост app, IP 138.16.177.169).' -ForegroundColor Yellow
  exit 1
}

$steps = @(
  'certbot certonly --webroot -w /var/www/certbot -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email 2>&1',
  'certbot --nginx -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --redirect 2>&1 || true',
  'nginx -t && systemctl reload nginx',
  'curl -sk -o /dev/null -w "app-https:%{http_code}\n" https://app.nadoo.ru/',
  'curl -sk -o /dev/null -w "admin:%{http_code}\n" https://app.nadoo.ru/app/admin'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 300
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}

Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'app.nadoo.ru SSL ready.' -ForegroundColor Green
