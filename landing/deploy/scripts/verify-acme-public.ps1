. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$steps = @(
  'echo probe > /var/www/certbot/.well-known/acme-challenge/acme-selftest',
  'curl -s -o /dev/null -w "local-http:%{http_code}\n" http://api.nadoo.ru/.well-known/acme-challenge/acme-selftest',
  'curl -sk -o /dev/null -w "local-https:%{http_code}\n" https://api.nadoo.ru/.well-known/acme-challenge/acme-selftest',
  'curl -sk -o /dev/null -w "ext-https:%{http_code}\n" --resolve api.nadoo.ru:443:138.16.177.169 https://api.nadoo.ru/.well-known/acme-challenge/acme-selftest',
  'certbot certonly --webroot -w /var/www/certbot -d api.nadoo.ru --dry-run --non-interactive --agree-tos --register-unsafely-without-email 2>&1 | tail -8',
  'rm -f /var/www/certbot/.well-known/acme-challenge/acme-selftest'
)
foreach ($step in $steps) {
  Write-Host ">> $step" -ForegroundColor DarkGray
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 180
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
