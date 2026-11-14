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

$remote = @'
python3 - <<'PY'
from pathlib import Path
p = Path("/etc/nginx/sites-available/nadoo.ru")
t = p.read_text(encoding="utf-8")
if "proxy_pass http://78.17.115.173:10087" in t and "grpc_pass" not in t.split("/c3ec18805ca2h")[1][:400]:
    print("already-proxy")
elif "location ^~ /c3ec18805ca2h" not in t:
    raise SystemExit("xhttp location missing")
else:
    start = t.find("    location ^~ /c3ec18805ca2h")
    end = t.find("    location ^~ /assets/", start)
    if end < 0:
        end = t.find("    # Статика лендинга", start)
    if start < 0 or end < 0:
        raise SystemExit("needles missing")
    new = """    location ^~ /c3ec18805ca2h {
        proxy_pass http://78.17.115.173:10087;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header Connection "";
        proxy_read_timeout 7d;
        proxy_send_timeout 7d;
        proxy_buffering off;
        proxy_request_buffering off;
        client_max_body_size 0;
    }

"""
    p.write_text(t[:start] + new + t[end:], encoding="utf-8")
    print("patched-proxy")
PY
nginx -t && systemctl reload nginx
curl -sS -o /dev/null -w "site=%{http_code}\n" --max-time 12 https://nadoo.ru/
grep -n "c3ec18805ca2h\|proxy_pass http://78.17.115.173:10087\|grpc_pass" /etc/nginx/sites-available/nadoo.ru | head
'@

$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $remote -TimeOut 60
if ($r.Output) { $r.Output | ForEach-Object { Write-Host $_ } }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ } }
if ($r.ExitStatus -ne 0) { throw "remote exit $($r.ExitStatus)" }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
