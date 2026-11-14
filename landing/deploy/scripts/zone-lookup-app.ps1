. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'dig AXFR nadoo.ru @ns1.vdsina.ru 2>&1 | grep -i app || dig @ns1.vdsina.ru nadoo.ru ANY +noall +answer; echo ---; dig @ns1.vdsina.ru app.nadoo.ru.nadoo.ru A +short; dig @ns1.vdsina.ru app.nadoo.ru A +trace 2>&1 | tail -15' -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
