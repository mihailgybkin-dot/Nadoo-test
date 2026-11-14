Import-Module Posh-SSH
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'

$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$local = Join-Path $InfraDir 'docker-compose.prod.yml'
$tmp = Join-Path $env:TEMP 'docker-compose.prod.yml'
$text = [IO.File]::ReadAllText($local) -replace "`r`n", "`n" -replace "`r", "`n"
[IO.File]::WriteAllText($tmp, $text, [Text.UTF8Encoding]::new($false))

$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $tmp -Destination /opt/nadoo/infra/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$steps = @(
  'docker compose version',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml config | grep -A12 "^  frontend:"',
  'docker rm -f infra-frontend-1 2>/dev/null; true',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d frontend',
  'sleep 2',
  'docker ps --filter name=frontend',
  'curl -s -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/',
  'curl -s -o /dev/null -w "app-http:%{http_code}\n" -H "Host: app.nadoo.ru" http://127.0.0.1/',
  'curl -sk -o /dev/null -w "app-https:%{http_code}\n" https://app.nadoo.ru/app/admin || echo app-https:dns-or-ssl-pending'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 180
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.ExitStatus -ne 0 -and $step -notmatch 'curl.*https') { throw "Failed: $step" }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Done.' -ForegroundColor Green
