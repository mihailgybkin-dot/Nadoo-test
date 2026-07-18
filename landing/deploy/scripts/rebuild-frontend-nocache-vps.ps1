$ErrorActionPreference = 'Stop'
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -AcceptKey
$cmd = 'cd /opt/nadoo/infra; docker compose -f docker-compose.yml -f docker-compose.prod.yml build --no-cache frontend; docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d frontend; curl -sf -o /dev/null -w "frontend:%{http_code}\n" http://127.0.0.1:3000/'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 3600
$r.Output | Select-Object -Last 20 | ForEach-Object { Write-Host $_ }
if ($r.ExitStatus -ne 0) { throw "rebuild failed ($($r.ExitStatus))" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'Frontend rebuilt without cache' -ForegroundColor Green
