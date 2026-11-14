. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}; Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml exec -T backend sh -c "timeout 5 wget -qO- http://127.0.0.1:8080/v1/actuator/health"; docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml exec -T backend sh -c "timeout 5 nc -zv mail.hosting.reg.ru 587 2>&1 || true"; docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml logs --tail 20 backend 2>&1 | grep -iE "mail|smtp|email|Started"' -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
