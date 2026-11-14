# Direct from VPS (egress 138.16.177.169) to test.best2pay.net — no reverse tunnel.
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
set +e
echo "=== egress ==="
timeout 8 curl -4 -sS --connect-timeout 5 https://api.ipify.org; echo
echo "=== tcp test ip ==="
timeout 10 bash -c 'echo >/dev/tcp/185.53.22.110/443' && echo tcp_test_ok || echo tcp_test_fail
echo "=== direct curl test.best2pay.net ==="
timeout 15 curl -4 -sS -o /tmp/b2p_dir_home.txt -w "home_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 10 https://test.best2pay.net/ | tail -1
python3 - <<'PY'
import hashlib, base64, urllib.parse, re, subprocess, os
env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line=line.strip()
    if not line or line.startswith("#") or "=" not in line: continue
    k,v=line.split("=",1); env[k.strip()]=v.strip()
sector=env["PAYGINE_SECTOR"]; password=env["PAYGINE_PASSWORD"]; cur=env.get("PAYGINE_CURRENCY","643")

def sig(*parts):
    raw="".join(parts)+password
    return base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()

def curl(url, data=None, extra=None):
    cmd=["curl","-4","-sS","-o","/tmp/b2p_dir_out.txt","-w","%{http_code}",
         "--connect-timeout","12", "-X", "POST" if data else "GET", url,
         "-H","Content-Type: application/x-www-form-urlencoded; charset=UTF-8"]
    if extra:
        cmd += extra
    if data is not None:
        open("/tmp/b2p_dir_body.txt","w").write(data)
        cmd += ["--data", "@/tmp/b2p_dir_body.txt"]
    p=subprocess.run(cmd, capture_output=True, text=True, timeout=25)
    body=""
    if os.path.exists("/tmp/b2p_dir_out.txt"):
        body=open("/tmp/b2p_dir_out.txt", encoding="utf-8", errors="replace").read()
    err=(p.stderr or "").strip().replace("\n"," ")[:180]
    return p.stdout.strip(), body, err

reg=urllib.parse.urlencode({
  "sector": sector, "amount": "100", "currency": cur, "description": "NADOO",
  "fiscal_positions": "1;100;6;NADOO", "sd_ref": "nadoo-vps-direct",
  "signature": sig(sector, "100", cur),
})
print("--- DIRECT (VPS IP -> test.best2pay.net) ---")
code, body, err = curl("https://test.best2pay.net/webapi/Register", reg)
print("direct_register_http", code, "err", err)
print("direct_register_preview", re.sub(r"(?s)<signature>.*?</signature>","[sig]", body).replace("\n"," ")[:250])
m=re.search(r"<id>(\d+)</id>", body)
oid=m.group(1) if m else "14210073"
case=urllib.parse.urlencode({"sector": sector, "id": oid, "case_id": "150", "signature": sig(sector, oid, "150")})
code, body, err = curl("https://test.best2pay.net/webapi/test/SBPTestCase", case)
print("direct_case_http", code, "err", err)
print("direct_case_preview", re.sub(r"\s+"," ", body)[:220])
print("--- TUNNEL (PC IP -> test.best2pay.net) ---")
code, body, err = curl("https://test.best2pay.net/webapi/test/SBPTestCase", case,
                       extra=["--connect-to","test.best2pay.net:443:172.17.0.1:9443"])
print("tun_case_http", code, "err", err)
print("tun_case_preview", re.sub(r"\s+"," ", body)[:220])
PY
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 80
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
