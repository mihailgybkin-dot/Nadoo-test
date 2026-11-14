. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$cfg = @{}; Get-Content (Join-Path $PSScriptRoot '..\deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$infra = @{}; Get-Content (Join-Path (Resolve-Path (Join-Path (Split-Path $PSScriptRoot -Parent) '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $infra[$matches[1].Trim()] = $matches[2].Trim() }
}
$pass = $infra['SMTP_PASSWORD'] -replace '\$\$', '$'
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey
$cmd = "DEBIAN_FRONTEND=noninteractive apt-get install -y -qq swaks 2>/dev/null; swaks --to noreply@nadoo.ru --from noreply@nadoo.ru --server mail.hosting.reg.ru:587 --auth-user noreply@nadoo.ru --auth-password '$pass' --tls --header 'Subject: Nadoo SMTP test' --body 'Test from VPS' 2>&1 | tail -15"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 120
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
