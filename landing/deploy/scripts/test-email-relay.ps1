. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}; Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$cmd = 'curl -s https://nadoo.ru/api/send-verification-email.php; echo; curl -s -X POST https://nadoo.ru/api/send-verification-email.php -H "Authorization: Bearer NadooRelay_k8xQm2pL9vRw4Z7nH3jF6sT1uY0" -H "Content-Type: application/json" -d ''{"to":"noreply@nadoo.ru","code":"123456"}''; echo; curl -s -o /dev/null -w "php:%{http_code}\n" https://nadoo.ru/api/send-verification-email.php'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
