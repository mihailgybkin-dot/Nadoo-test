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
  'docker ps --filter name=frontend --format "{{.Names}} {{.Status}} {{.Ports}}"',
  'curl -sk -o /dev/null -w "local-https:%{http_code}\n" https://127.0.0.1/ -H Host:app.nadoo.ru',
  'curl -sk -o /dev/null -w "admin:%{http_code}\n" https://127.0.0.1/app/admin -H Host:app.nadoo.ru',
  'curl -sk -o /dev/null -w "public-https:%{http_code}\n" https://app.nadoo.ru/',
  'head -30 /etc/nginx/sites-enabled/app.nadoo.ru'
)
foreach ($step in $steps) {
  Write-Host ">> $step"
  $r = Invoke-SSHCommand -SessionId $s.SessionId -Command $step -TimeOut 60
  if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
