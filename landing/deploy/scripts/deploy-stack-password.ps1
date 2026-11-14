# Deploy via SSH with password (Posh-SSH). Password in deploy.env: VPS_PASSWORD=
param(
  [switch] $SkipBootstrap
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop

$DeployRoot = Split-Path $PSScriptRoot -Parent
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'
$EnvFile = Join-Path $DeployRoot 'deploy.env'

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

$cfg = Read-EnvFile $EnvFile
$hostIp = $cfg['VPS_HOST']
$user = $cfg['VPS_USER']
$pass = $cfg['VPS_PASSWORD']
$appDir = if ($cfg['VPS_APP_DIR']) { $cfg['VPS_APP_DIR'] } else { '/opt/nadoo' }

if (-not $pass) { throw 'Set VPS_PASSWORD in deploy.env' }

& (Join-Path $PSScriptRoot 'ensure-infra-env.ps1')
$infraEnv = Join-Path $InfraDir '.env.vps'

$sec = ConvertTo-SecureString $pass -AsPlainText -Force
$cred = New-Object System.Management.Automation.PSCredential($user, $sec)

Write-Host "=== SSH $user@$hostIp ===" -ForegroundColor Cyan
$session = New-SSHSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
if (-not $session) { throw 'SSH session failed' }

function Invoke-Remote($cmd, [switch]$AllowFail) {
  $r = Invoke-SSHCommand -SessionId $session.SessionId -Command $cmd -TimeOut 3600
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor DarkYellow } }
  if ($r.ExitStatus -ne 0 -and -not $AllowFail) { throw "Remote failed ($($r.ExitStatus)): $cmd" }
  return $r
}

Invoke-Remote 'mkdir -p /tmp /opt/nadoo' | Out-Null

function Send-File($local, $remoteName) {
  Invoke-Remote "rm -f /root/$remoteName" -AllowFail | Out-Null
  $tmp = Join-Path $env:TEMP $remoteName
  $text = [IO.File]::ReadAllText($local) -replace "`r`n", "`n" -replace "`r", "`n"
  [IO.File]::WriteAllText($tmp, $text, [Text.UTF8Encoding]::new($false))
  $sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
  try {
    Set-SFTPItem -SessionId $sf.SessionId -Path $tmp -Destination /root/
  } finally {
    Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
    Remove-Item -Force $tmp -ErrorAction SilentlyContinue
  }
}

if (-not $SkipBootstrap) {
  Write-Host '=== Upload bootstrap ===' -ForegroundColor Cyan
  Send-File (Join-Path $DeployRoot 'scripts\bootstrap-vps.sh') 'bootstrap-vps.sh'
  Send-File (Join-Path $DeployRoot 'nginx\api.nadoo.ru.conf') 'api.nadoo.ru.conf'
  Invoke-Remote 'cp /root/api.nadoo.ru.conf /tmp/api.nadoo.ru.conf && cp /root/bootstrap-vps.sh /tmp/bootstrap-vps.sh && chmod +x /tmp/bootstrap-vps.sh && bash /tmp/bootstrap-vps.sh'
}

Write-Host '=== Pack and upload stack ===' -ForegroundColor Cyan
$staging = Join-Path $env:TEMP "nadoo-stack-$([guid]::NewGuid().ToString('n').Substring(0,8))"
$infraStage = Join-Path $staging 'infra'
$backendStage = Join-Path $staging 'backend'
New-Item -ItemType Directory -Force -Path $infraStage, $backendStage | Out-Null
foreach ($f in @('docker-compose.yml', 'docker-compose.prod.yml')) {
  Copy-Item (Join-Path $InfraDir $f) $infraStage
}
Copy-Item -Force $infraEnv (Join-Path $infraStage '.env')
Copy-Item (Join-Path $BackendDir 'pom.xml') $backendStage
Copy-Item (Join-Path $BackendDir 'Dockerfile') $backendStage
Copy-Item -Recurse -Force (Join-Path $BackendDir 'src') (Join-Path $backendStage 'src')
$zipPath = Join-Path $env:TEMP 'nadoo-stack.zip'
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipPath -Force
Remove-Item -Recurse -Force $staging

Invoke-Remote 'rm -f /root/nadoo-stack.zip /root/deploy-remote.sh' -AllowFail | Out-Null
$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 120
try {
  Set-SFTPItem -SessionId $sf.SessionId -Path $zipPath -Destination /root/
} finally {
  Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
}

Send-File (Join-Path $PSScriptRoot 'deploy-remote.sh') 'deploy-remote.sh'
Invoke-Remote 'rm -rf /opt/nadoo /opt/nadoo* ; mkdir -p /opt/nadoo' -AllowFail | Out-Null

Write-Host '=== Docker build (10-20 min) ===' -ForegroundColor Cyan
Invoke-Remote 'chmod +x /root/deploy-remote.sh && bash /root/deploy-remote.sh'

Remove-SSHSession -SessionId $session.SessionId | Out-Null
Write-Host "Done: https://api.nadoo.ru/v1/actuator/health (after DNS fix to $hostIp)" -ForegroundColor Green
