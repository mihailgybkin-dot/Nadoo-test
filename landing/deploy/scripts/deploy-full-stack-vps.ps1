# Полный деплой: backend + frontend (админка) + nginx app.nadoo.ru
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot '_deploy-workdir.ps1')
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'
$FrontendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\frontend'

$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

Write-Host '=== Pack backend + frontend + infra ===' -ForegroundColor Cyan
$WorkDir = Get-NadooDeployWorkDir -DeployRoot $DeployRoot
Write-Host "Work dir: $WorkDir" -ForegroundColor DarkGray
# Compress-Archive использует %TEMP% — перенаправляем на диск проекта
$env:TEMP = $WorkDir
$env:TMP = $WorkDir
$staging = Join-Path $WorkDir "nadoo-full-$([guid]::NewGuid().ToString('n').Substring(0,8))"
$infraStage = Join-Path $staging 'infra'
$backendStage = Join-Path $staging 'backend'
$frontendStage = Join-Path $staging 'frontend'
New-Item -ItemType Directory -Force -Path $infraStage, $backendStage, $frontendStage | Out-Null

foreach ($f in @('docker-compose.yml', 'docker-compose.prod.yml')) {
  Copy-Item (Join-Path $InfraDir $f) $infraStage
}
Copy-Item -Force (Join-Path $InfraDir '.env.vps') (Join-Path $infraStage '.env')

Copy-Item (Join-Path $BackendDir 'pom.xml') $backendStage
Copy-Item (Join-Path $BackendDir 'Dockerfile') $backendStage
Copy-Item -Recurse -Force (Join-Path $BackendDir 'src') (Join-Path $backendStage 'src')

robocopy $FrontendDir $frontendStage /E /XD node_modules dist .git "public\map" "public\models" /XF *.log /NFL /NDL /NJH /NJS /nc /ns /np | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy frontend failed: $LASTEXITCODE" }

$zipPath = Join-Path $WorkDir 'nadoo-full-stack.zip'
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipPath -Force
Remove-Item -Recurse -Force $staging
Write-Host "Archive: $([math]::Round((Get-Item $zipPath).Length/1MB, 1)) MB" -ForegroundColor Cyan

Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /root/nadoo-full-stack.zip' | Out-Null
$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $zipPath -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

# nginx app.nadoo.ru
$appConf = Join-Path $WorkDir 'app.nadoo.ru.conf'
$text = [IO.File]::ReadAllText((Join-Path $DeployRoot 'nginx\app.nadoo.ru.conf')) -replace "`r`n", "`n" -replace "`r", "`n"
[IO.File]::WriteAllText($appConf, $text, [Text.UTF8Encoding]::new($false))
$sf2 = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf2.SessionId -Path $appConf -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf2.SessionId | Out-Null

$steps = @(
  'rm -rf /opt/nadoo/infra /opt/nadoo/backend /opt/nadoo/frontend',
  'mkdir -p /opt/nadoo',
  'unzip -o /root/nadoo-full-stack.zip -d /opt/nadoo; test $? -le 1',
  'cp /root/app.nadoo.ru.conf /etc/nginx/sites-available/app.nadoo.ru',
  'ln -sf /etc/nginx/sites-available/app.nadoo.ru /etc/nginx/sites-enabled/app.nadoo.ru',
  'nginx -t && systemctl reload nginx',
  'test -f /etc/letsencrypt/live/app.nadoo.ru/fullchain.pem || certbot --nginx -d app.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --redirect || true',
  'nginx -t && systemctl reload nginx',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build postgres backend frontend'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 3600
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
  if ($r.ExitStatus -ne 0 -and $step -notmatch 'certbot') { throw "Failed ($($r.ExitStatus)): $step" }
}

$wait = 'for i in $(seq 1 90); do H=$(curl -sf http://127.0.0.1:8080/v1/actuator/health 2>/dev/null); A=$(curl -sf -o /dev/null -w "%{http_code}" http://127.0.0.1:3000/ 2>/dev/null); if echo "$H" | grep -q UP && [ "$A" = "200" ]; then echo "$H"; echo "frontend:$A"; curl -sf -o /dev/null -w "app-nginx:%{http_code}\n" -H "Host: app.nadoo.ru" http://127.0.0.1/; exit 0; fi; sleep 10; done; docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml ps; exit 1'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $wait -TimeOut 900
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.ExitStatus -ne 0) { throw 'Health check failed' }

Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host ''
Write-Host 'Done:' -ForegroundColor Green
Write-Host '  Admin: https://app.nadoo.ru/app/admin'
Write-Host '  API:   https://api.nadoo.ru/v1/actuator/health'
