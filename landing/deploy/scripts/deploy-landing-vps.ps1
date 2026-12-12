# Деплой лендинга + PHP email-релея на VPS (nadoo.ru → VPS).
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$LandingRoot = Split-Path $DeployRoot -Parent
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
$infra = Read-EnvFile $InfraEnv
$secret = $infra['EMAIL_RELAY_SECRET']
if (-not $secret) { throw 'EMAIL_RELAY_SECRET missing in infra/.env.vps' }

$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60

$include = @('index.html', 'styles.css', 'legal.css', 'script.js', 'robots.txt', 'sitemap.xml', '404.html', 'cookie-consent.js', 'favicon.ico', 'assets', 'legal', 'api')
$stage = Join-Path $env:TEMP "nadoo-landing-$([guid]::NewGuid().ToString('n').Substring(0,8))"
New-Item -ItemType Directory -Force -Path $stage | Out-Null
foreach ($item in $include) {
  $src = Join-Path $LandingRoot $item
  if (Test-Path $src) { Copy-Item $src (Join-Path $stage $item) -Recurse -Force }
}

# email-config генерируется на сервере; в архив — только send-verification-email.php
if (-not (Test-Path (Join-Path $stage 'api/send-verification-email.php'))) {
  throw 'Missing landing/api/send-verification-email.php'
}

$zipPath = Join-Path $env:TEMP 'nadoo-landing.zip'
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
Compress-Archive -Path (Join-Path $stage '*') -DestinationPath $zipPath -Force
Remove-Item -Recurse -Force $stage

Write-Host '=== Upload landing + nginx ===' -ForegroundColor Cyan
$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
try {
  foreach ($item in @(
    @{ Local = $zipPath; Remote = 'nadoo-landing.zip' },
    @{ Local = (Join-Path $DeployRoot 'nginx\nadoo.ru.conf'); Remote = 'nadoo.ru.conf' },
    @{ Local = (Join-Path $DeployRoot 'nginx\nadoo.ru.http.conf'); Remote = 'nadoo.ru.http.conf' },
    @{ Local = (Join-Path $DeployRoot 'nginx\snippets\nadoo-sec-headers.conf'); Remote = 'nadoo-sec-headers.conf' },
    @{ Local = (Join-Path $DeployRoot 'nginx\snippets\nadoo-hsts.conf'); Remote = 'nadoo-hsts.conf' },
    @{ Local = (Join-Path $DeployRoot 'nginx\snippets\nadoo-app-headers.conf'); Remote = 'nadoo-app-headers.conf' },
    @{ Local = (Join-Path $DeployRoot 'nginx\snippets\nadoo-csp-report-only.conf'); Remote = 'nadoo-csp-report-only.conf' },
    @{ Local = (Join-Path $DeployRoot 'nginx\conf.d\nadoo-limits.conf'); Remote = 'nadoo-limits.conf' },
    @{ Local = (Join-Path $PSScriptRoot 'setup-nadoo-landing-vps.sh'); Remote = 'setup-nadoo-landing-vps.sh' }
  )) {
    $tmp = Join-Path $env:TEMP $item.Remote
    if ($item.Local.EndsWith('.sh') -or $item.Local.EndsWith('.conf')) {
      $text = [IO.File]::ReadAllText($item.Local) -replace "`r`n", "`n" -replace "`r", "`n"
      [IO.File]::WriteAllText($tmp, $text, [Text.UTF8Encoding]::new($false))
      $uploadPath = $tmp
    } elseif ((Resolve-Path $item.Local).Path -eq (Resolve-Path $tmp -ErrorAction SilentlyContinue).Path) {
      $uploadPath = $item.Local
    } else {
      Copy-Item $item.Local $tmp -Force
      $uploadPath = $tmp
    }
    Invoke-SSHCommand -SessionId $s.SessionId -Command "rm -f /root/$($item.Remote)" | Out-Null
    Set-SFTPItem -SessionId $sf.SessionId -Path $uploadPath -Destination /root/ -Force
    if ($uploadPath -ne $item.Local) { Remove-Item -Force $uploadPath -ErrorAction SilentlyContinue }
  }
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
}

$cmd = "chmod +x /root/setup-nadoo-landing-vps.sh && RELAY_SECRET='$secret' bash /root/setup-nadoo-landing-vps.sh"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 600
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
if ($r.ExitStatus -ne 0) { throw "Setup failed: $($r.ExitStatus)" }

$test = @'
echo === HTTPS tests ===
curl -sf https://nadoo.ru/ -o /dev/null -w "landing:%{http_code}\n" || echo landing:FAIL
curl -sf https://nadoo.ru/api/send-verification-email.php | head -c 80; echo
curl -sf -X POST https://nadoo.ru/api/send-verification-email.php \
  -H "Authorization: Bearer '"$RELAY_SECRET"'" \
  -H "Content-Type: application/json" \
  -d '{"to":"noreply@nadoo.ru","code":"123456"}' | head -c 120; echo
'@
$r2 = Invoke-SSHCommand -SessionId $s.SessionId -Command "RELAY_SECRET='$secret'; $test" -TimeOut 120
if ($r2.Output) { $r2.Output | ForEach-Object { Write-Host $_ } }

Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Done: https://nadoo.ru/' -ForegroundColor Green
