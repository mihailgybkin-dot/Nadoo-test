. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}
Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$cmd = 'curl -sf https://api.nadoo.ru/v1/actuator/health; echo; ufw status; ss -tlnp | grep -E ":443|:80|:8080"; docker compose -f /opt/nadoo/infra/docker-compose.yml ps'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
