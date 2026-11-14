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
  'for ns in ns1 ns2 ns3 ns4; do echo -n "$ns: "; dig +short app.nadoo.ru @${ns}.vdsina.ru; done',
  'dig A app.nadoo.ru @ns1.vdsina.ru +noall +answer',
  'dig A api.nadoo.ru @ns1.vdsina.ru +noall +answer',
  'host app.nadoo.ru ns1.vdsina.ru',
  'host -a nadoo.ru ns1.vdsina.ru 2>&1 | grep -E "app|api" || true'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 30
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
