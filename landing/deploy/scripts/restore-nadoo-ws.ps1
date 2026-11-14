$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = $null
foreach ($i in 1..4) {
  try {
    $s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60
    if ($s) { break }
  } catch {
    Write-Host "ssh retry $i : $($_.Exception.Message)"
    Start-Sleep -Seconds 4
  }
}
if (-not $s) { throw 'SSH session failed' }

$bytes = [IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'restore_nadoo_ws.py'))
$b64 = [Convert]::ToBase64String($bytes)
$cmd = "python3 -c `"import base64; open('/tmp/restore_nadoo_ws.py','wb').write(base64.b64decode('$b64'))`" && python3 /tmp/restore_nadoo_ws.py && nginx -t && systemctl reload nginx && curl -sS -o /dev/null -w site=%{http_code} --max-time 12 https://nadoo.ru/ && echo && grep -n c3ec18805ca2 /etc/nginx/sites-available/nadoo.ru"
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 50
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
Write-Host "exit=$($r.ExitStatus)"
if ($r.ExitStatus -ne 0) { throw "remote exit $($r.ExitStatus)" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
