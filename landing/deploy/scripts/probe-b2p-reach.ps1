$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH -ErrorAction Stop
$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim() }
}
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 20
$cmd = @'
python3 - <<'PY'
import socket, ssl, time
t = time.time()
sock = socket.create_connection(("172.17.0.1", 9443), timeout=20)
sock.settimeout(60)
print("tcp", round(time.time()-t, 2))
ctx = ssl.create_default_context()
try:
    tls = ctx.wrap_socket(sock, server_hostname="test.best2pay.net")
    print("tls", tls.version(), round(time.time()-t, 2))
    tls.close()
except Exception as e:
    print("tls_fail", type(e).__name__, str(e)[:120], "after", round(time.time()-t, 2))
PY
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 40
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
