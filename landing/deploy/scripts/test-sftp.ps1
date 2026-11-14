. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}
Get-Content (Join-Path $PSScriptRoot '..\deploy.env') | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$hostIp = $cfg['VPS_HOST']

$s = New-SSHSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command 'uname -a; ls -la /root'
$r.Output

$sf = New-SFTPSession -ComputerName $hostIp -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 30
$local = Join-Path $PSScriptRoot 'bootstrap-vps.sh'
Set-SFTPItem -SessionId $sf.SessionId -Path $local -Destination /root/
$r2 = Invoke-SSHCommand -SessionId $s.SessionId -Command 'ls -la /root/bootstrap-vps.sh'
$r2.Output

Remove-SFTPSession -SessionId $sf.SessionId | Out-Null
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'SFTP OK'
