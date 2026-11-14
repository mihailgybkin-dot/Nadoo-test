# Обновляет ключи 2GIS в /opt/nadoo/infra/.env на VPS и пересобирает backend+frontend.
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

$key = $cfg['VITE_2GIS_KEY']
if (-not $key) { $key = $cfg['VITE_2GIS_MAPS_API_KEY'] }
if (-not $key) { throw 'Задайте VITE_2GIS_KEY в deploy.env. Ключ в репозиторий не кладём.' }
$cmd = @"
cd /opt/nadoo/infra && sed -i '/^TWO_GIS_API_KEY=/d;/^VITE_2GIS_KEY=/d;/^VITE_2GIS_MAPS_API_KEY=/d' .env && printf '%s\n' 'TWO_GIS_API_KEY=$key' 'VITE_2GIS_KEY=$key' 'VITE_2GIS_MAPS_API_KEY=$key' >> .env && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build backend frontend && curl -sf http://127.0.0.1:8080/v1/actuator/health && curl -sf -o /dev/null -w 'frontend:%{http_code}\n' http://127.0.0.1:3000/
"@

$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 3600
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
if ($r.ExitStatus -ne 0) { throw "VPS patch failed ($($r.ExitStatus))" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host '2GIS keys synced on VPS' -ForegroundColor Green
