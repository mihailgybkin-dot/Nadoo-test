$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = 'd:\МИША\1ПРОЕКТ NADOO\landing\deploy'
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
$cmd = 'cd /opt/nadoo/infra; grep ^CORS_ORIGINS= .env; docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend printenv CORS_ORIGINS'
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 60
Write-Host 'OUT:' $r.Output
Write-Host 'ERR:' $r.Error
Remove-SSHSession -SessionId $s.SessionId | Out-Null
