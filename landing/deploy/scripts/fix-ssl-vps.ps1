. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}
Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
Write-Host 'Running certbot for api.nadoo.ru...' -ForegroundColor Cyan
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'certbot --nginx -d api.nadoo.ru --non-interactive --agree-tos --register-unsafely-without-email --redirect' -TimeOut 300
$r.Output | ForEach-Object { Write-Host $_ }
$r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow }
Write-Host "Exit: $($r.ExitStatus)"
Remove-SSHSession -SessionId $s.SessionId | Out-Null
