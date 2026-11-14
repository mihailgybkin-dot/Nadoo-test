# Быстрый деплой backend + frontend (без полного архива всего репо)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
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

function Pack-Zip($name, $buildFn) {
  $staging = Join-Path $env:TEMP "nadoo-$name-$([guid]::NewGuid().ToString('n').Substring(0,6))"
  New-Item -ItemType Directory -Force -Path $staging | Out-Null
  & $buildFn $staging
  $zip = Join-Path $env:TEMP "nadoo-$name.zip"
  if (Test-Path $zip) { Remove-Item -Force $zip }
  Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zip -Force
  Remove-Item -Recurse -Force $staging
  Write-Host "$name archive: $([math]::Round((Get-Item $zip).Length/1MB, 1)) MB" -ForegroundColor Cyan
  return $zip
}

Write-Host '=== Pack backend ===' -ForegroundColor Cyan
$backendZip = Pack-Zip 'backend' {
  param($root)
  Copy-Item (Join-Path $BackendDir 'pom.xml') $root
  Copy-Item (Join-Path $BackendDir 'Dockerfile') $root
  Copy-Item -Recurse -Force (Join-Path $BackendDir 'src') (Join-Path $root 'src')
}

Write-Host '=== Pack frontend ===' -ForegroundColor Cyan
$mapDir = Join-Path $FrontendDir 'public\map'
$modelsDir = Join-Path $FrontendDir 'public\models'
$frontendZip = Pack-Zip 'frontend' {
  param($root)
  robocopy $FrontendDir $root /E /XD node_modules dist .git .vite $mapDir $modelsDir /XF *.log /NFL /NDL /NJH /NJS /nc /ns /np | Out-Null
  if ($LASTEXITCODE -ge 8) { throw "robocopy failed: $LASTEXITCODE" }
}

Write-Host '=== Pack infra ===' -ForegroundColor Cyan
$infraZip = Pack-Zip 'infra' {
  param($root)
  foreach ($f in @('docker-compose.yml', 'docker-compose.prod.yml')) {
    Copy-Item (Join-Path $InfraDir $f) $root
  }
  Copy-Item -Force (Join-Path $InfraDir '.env.vps') (Join-Path $root '.env')
}

foreach ($zip in @($backendZip, $frontendZip, $infraZip)) {
  $name = Split-Path $zip -Leaf
  Write-Host "Upload $name ..." -ForegroundColor DarkGray
  $sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
  Set-SFTPItem -SessionId $sf.SessionId -Path $zip -Destination /root/ -Force
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
}

$steps = @(
  'mkdir -p /opt/nadoo/backend /opt/nadoo/frontend /opt/nadoo/infra',
  'PRESERVE=$(grep -E "^VKID_SERVICE_TOKEN=.+" /opt/nadoo/infra/.env 2>/dev/null || true); unzip -o /root/nadoo-infra.zip -d /opt/nadoo/infra-tmp && cp -a /opt/nadoo/infra-tmp/. /opt/nadoo/infra/ && rm -rf /opt/nadoo/infra-tmp; if [ -n "$PRESERVE" ] && ! grep -qE "^VKID_SERVICE_TOKEN=.+" /opt/nadoo/infra/.env; then echo "$PRESERVE" >> /opt/nadoo/infra/.env; echo preserved_VKID_SERVICE_TOKEN; fi',
  'unzip -o /root/nadoo-backend.zip -d /opt/nadoo/backend; test $? -le 1',
  'unzip -o /root/nadoo-frontend.zip -d /opt/nadoo/frontend; test $? -le 1',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build backend frontend',
  'docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml exec -T backend printenv SMS_STUB_MODE SMS_STUB_CODE SMS_ENABLED',
  'curl -sf http://127.0.0.1:8080/v1/actuator/health',
  'curl -sf -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 3600
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.ExitStatus -ne 0) { throw "Failed: $step" }
}

Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Deploy OK — test at https://app.nadoo.ru/app/auth/register-request' -ForegroundColor Green
