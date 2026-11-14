. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}; Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'curl -s --connect-timeout 5 -m 10 -H "Host: nadoo.ru" http://31.31.196.17/api/send-verification-email.php; echo; curl -s --connect-timeout 5 -m 15 -X POST http://31.31.196.17/api/send-verification-email.php -H "Host: nadoo.ru" -H "Authorization: Bearer NadooRelay_k8xQm2pL9vRw4Z7nH3jF6sT1uY0" -H "Content-Type: application/json" -d ''{"to":"noreply@nadoo.ru","code":"123456"}''' -TimeOut 30
$r.Output | ForEach-Object { Write-Host $_ }
Write-Host "Exit: $($r.ExitStatus)"
Remove-SSHSession -SessionId $s.SessionId | Out-Null
