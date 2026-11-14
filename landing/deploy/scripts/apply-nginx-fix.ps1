. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}; Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$infra = @{}; Get-Content (Join-Path (Resolve-Path (Join-Path $DeployRoot '..\..\aidd_solve_help\7_Frontend\infra')).Path '.env.vps') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $infra[$matches[1].Trim()] = $matches[2].Trim() }
}
$secret = $infra['EMAIL_RELAY_SECRET']
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey

$r = Invoke-SSHCommand -SessionId $s.SessionId -Command "cp /root/nadoo.ru.conf /etc/nginx/sites-available/nadoo.ru && nginx -t 2>&1 && systemctl reload nginx && ls -la /var/www/nadoo/landing/api/" -TimeOut 60
$r.Output | ForEach-Object { Write-Host $_ }

$post = "curl -sf -X POST https://nadoo.ru/api/send-verification-email.php -H 'Authorization: Bearer $secret' -H 'Content-Type: application/json' -d '{`"to`":`"noreply@nadoo.ru`",`"code`":`"123456`"}'"
$r2 = Invoke-SSHCommand -SessionId $s.SessionId -Command "$post; echo; curl -sf https://nadoo.ru/api/send-verification-email.php; echo" -TimeOut 60
$r2.Output | ForEach-Object { Write-Host $_ }

Remove-SSHSession -SessionId $s.SessionId | Out-Null
