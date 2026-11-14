# Patch VPS compose + recreate backend to use Paygine TCP tunnel.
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
from pathlib import Path
p = Path("/opt/nadoo/infra/docker-compose.yml")
t = p.read_text()
needle = "PAYGINE_CURRENCY: ${PAYGINE_CURRENCY:-643}"
add = needle + "\n      PAYGINE_CONNECT_HOST: ${PAYGINE_CONNECT_HOST:-}\n      PAYGINE_CONNECT_PORT: ${PAYGINE_CONNECT_PORT:-443}"
if "PAYGINE_CONNECT_HOST" not in t:
    if needle not in t:
        raise SystemExit("compose needle missing")
    p.write_text(t.replace(needle, add, 1))
    print("compose_patched")
else:
    print("compose_ok")
PY
grep -n "PAYGINE_CONNECT" /opt/nadoo/infra/docker-compose.yml | head -n 5
grep "^PAYGINE_CONNECT" /opt/nadoo/infra/.env || true
'@
$cmd = $cmd -replace "`r",""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 40
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
