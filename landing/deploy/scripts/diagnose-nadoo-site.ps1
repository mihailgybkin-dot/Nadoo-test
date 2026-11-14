. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}
Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$cmds = @(
  'echo === nginx sites ===; ls -la /etc/nginx/sites-enabled/ 2>/dev/null; ls -la /etc/nginx/conf.d/ 2>/dev/null',
  'echo === nadoo.ru cert ===; ls /etc/letsencrypt/live/ 2>/dev/null',
  'echo === curl local ===; curl -sk -H "Host: nadoo.ru" https://127.0.0.1/ -o /dev/null -w "nadoo:%{http_code}\n"; curl -sk -H "Host: api.nadoo.ru" https://127.0.0.1/v1/actuator/health -w "\napi:%{http_code}\n"',
  'echo === landing dir ===; ls -la /var/www/nadoo/landing 2>/dev/null | head -5',
  'echo === docker ===; docker compose -f /opt/nadoo/infra/docker-compose.yml -f /opt/nadoo/infra/docker-compose.prod.yml ps --format "table {{.Name}}\t{{.Status}}" 2>/dev/null'
)
foreach ($c in $cmds) {
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $c -TimeOut 60
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
