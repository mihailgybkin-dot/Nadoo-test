. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}
Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'nginx -t 2>&1; ls -la /var/www/nadoo/landing/api/; ls /etc/nginx/sites-enabled/; cat /etc/nginx/sites-available/nadoo.ru 2>/dev/null | head -40' -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
