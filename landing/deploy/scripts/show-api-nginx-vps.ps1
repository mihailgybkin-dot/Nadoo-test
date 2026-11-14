. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'cat /etc/nginx/sites-enabled/api.nadoo.ru; echo ===; ls -la /var/www/certbot/.well-known/acme-challenge/ 2>/dev/null || ls -la /var/www/html/.well-known/acme-challenge/ 2>/dev/null || echo no-acme-dir' -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
