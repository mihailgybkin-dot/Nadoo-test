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
  'dig +short app.nadoo.ru @ns1.vdsina.ru',
  'dig +short app.nadoo.ru @8.8.8.8',
  'dig +short api.nadoo.ru @ns1.vdsina.ru',
  'dig +short nadoo.ru @ns1.vdsina.ru',
  'dig +short ANY nadoo.ru @ns1.vdsina.ru | head -20'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 30
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
  if (-not $r.Output) { Write-Host '(empty)' }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
