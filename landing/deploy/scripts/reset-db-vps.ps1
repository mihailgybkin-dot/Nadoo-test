. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}
Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Write-Host 'Reset Postgres volume and restart stack...' -ForegroundColor Cyan
$cmd = 'cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml down -v && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build postgres backend'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 3600
$r.Output | Select-Object -Last 30 | ForEach-Object { Write-Host $_ }
Write-Host "Exit: $($r.ExitStatus)"
Start-Sleep -Seconds 120
$cmd2 = 'curl -sf http://127.0.0.1:8080/v1/actuator/health || cd /opt/nadoo/infra && docker compose logs --tail 15 backend'
$r2 = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd2 -TimeOut 120
$r2.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
