# Patch CORS_ORIGINS on VPS for Capacitor (https://localhost) and recreate backend.
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'vps-key-auth.ps1')
Import-Module Posh-SSH

$DeployRoot = Split-Path $PSScriptRoot -Parent
$cfg = @{}
Get-Content (Join-Path $DeployRoot 'deploy.env') -Encoding UTF8 | ForEach-Object {
  if ($_ -match '^([^#=]+)=(.*)$') { $cfg[$matches[1].Trim()] = $matches[2].Trim().Trim('"').Trim("'") }
}
if (-not $cfg['VPS_HOST'] -or -not $cfg['VPS_USER'] -or -not $cfg['VPS_PASSWORD']) {
  throw 'Missing VPS credentials in deploy.env'
}

$corsLine = 'CORS_ORIGINS=https://nadoo.ru,https://www.nadoo.ru,https://app.nadoo.ru,https://localhost,http://localhost,capacitor://localhost,ionic://localhost'
$sec = ConvertTo-SecureString $cfg['VPS_PASSWORD'] -AsPlainText -Force
$cred = New-Object PSCredential($cfg['VPS_USER'], $sec)

Write-Host '=== Patch CORS on VPS ===' -ForegroundColor Cyan
$s = New-SSHSession -ComputerName $cfg['VPS_HOST'] -Credential $cred -KeyFile $global:NadooDeployKey -AcceptKey -ConnectionTimeout 60

# Single-line remote to avoid CRLF issues from Windows.
$remote = @"
python3 - <<'PY'
from pathlib import Path
p = Path('/opt/nadoo/infra/.env')
text = p.read_text(encoding='utf-8')
line = '$corsLine'
lines = text.splitlines()
out = []
found = False
for ln in lines:
    if ln.startswith('CORS_ORIGINS='):
        out.append(line)
        found = True
    else:
        out.append(ln)
if not found:
    out.append(line)
p.write_text('\n'.join(out) + '\n', encoding='utf-8')
print(next(x for x in out if x.startswith('CORS_ORIGINS=')))
PY
cd /opt/nadoo/infra && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --force-recreate backend && for i in `$(seq 1 40); do docker compose -f docker-compose.yml -f docker-compose.prod.yml exec -T backend wget -q -O - http://localhost:8080/v1/actuator/health 2>/dev/null | grep -q UP && echo HEALTH_OK && exit 0; sleep 3; done; echo HEALTH_TIMEOUT; exit 1
"@

$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 300
Write-Host $r.Output
if ($r.ExitStatus -ne 0) {
  Write-Host $r.Error
  Remove-SSHSession -SessionId $s.SessionId | Out-Null
  throw "CORS patch failed: $($r.ExitStatus)"
}
Remove-SSHSession -SessionId $s.SessionId | Out-Null
Write-Host 'CORS patched OK' -ForegroundColor Green
