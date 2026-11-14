. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot '_deploy-workdir.ps1')
$RepoRoot = (Resolve-Path (Join-Path $DeployRoot '..\..')).Path
$InfraDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\infra'
$BackendDir = Join-Path $RepoRoot 'aidd_solve_help\7_Frontend\backend'
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$WorkDir = Get-NadooDeployWorkDir -DeployRoot $DeployRoot
$staging = Join-Path $WorkDir "nadoo-stack-$([guid]::NewGuid().ToString('n').Substring(0,8))"
$infraStage = Join-Path $staging 'infra'
$backendStage = Join-Path $staging 'backend'
New-Item -ItemType Directory -Force -Path $infraStage, $backendStage | Out-Null
foreach ($f in @('docker-compose.yml', 'docker-compose.prod.yml')) {
  Copy-Item (Join-Path $InfraDir $f) $infraStage
}
Copy-Item -Force (Join-Path $InfraDir '.env.vps') (Join-Path $infraStage '.env')
Copy-Item (Join-Path $BackendDir 'pom.xml') $backendStage
Copy-Item (Join-Path $BackendDir 'Dockerfile') $backendStage
Copy-Item -Recurse -Force (Join-Path $BackendDir 'src') (Join-Path $backendStage 'src')
$zipPath = Join-Path $WorkDir 'nadoo-stack.zip'
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipPath -Force
Remove-Item -Recurse -Force $staging

Invoke-SSHCommand -SessionId $s.SessionId -Command 'rm -f /root/nadoo-stack.zip' | Out-Null
$sf = New-SFTPSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Set-SFTPItem -SessionId $sf.SessionId -Path $zipPath -Destination /root/ -Force
Remove-SFTPSession -SessionId $sf.SessionId | Out-Null

$steps = @(
  'rm -rf /opt/nadoo/infra /opt/nadoo/backend',
  'mkdir -p /opt/nadoo',
  'unzip -o /root/nadoo-stack.zip -d /opt/nadoo; test $? -le 1',
  'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build postgres backend'
)
foreach ($step in $steps) {
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 3600
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
  if ($r.ExitStatus -ne 0) { Write-Host "Failed: $step (exit $($r.ExitStatus))"; exit $r.ExitStatus }
}

$wait = 'for i in $(seq 1 60); do if curl -sf http://127.0.0.1:8080/v1/actuator/health | grep -q UP; then curl -s http://127.0.0.1:8080/v1/actuator/health; grep SMTP_ /opt/nadoo/infra/.env | sed "s/PASSWORD=.*/PASSWORD=***/"; exit 0; fi; sleep 5; done; docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml logs --tail 60 backend; exit 1'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $wait -TimeOut 600
$r.Output | ForEach-Object { Write-Host $_ }
$r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow }
Write-Host "Exit: $($r.ExitStatus)"
Remove-SSHSession -SessionId $s.SessionId | Out-Null
if ($r.ExitStatus -ne 0) { exit $r.ExitStatus }
Write-Host 'Deploy OK' -ForegroundColor Green
