# Full Anna SBP test chain through the VPS reverse tunnel (Register -> SDPayInSBP -> /test/SBPTestCase -> Order).
# Runs on the VPS with the same credentials the backend uses (/opt/nadoo/infra/.env). Password is not printed.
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
python3 - <<'PY'
import hashlib, base64, urllib.parse, urllib.request, re, ssl, socket, time, http.client

env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line = line.strip()
    if not line or line.startswith("#") or "=" not in line: continue
    k, v = line.split("=", 1); env[k.strip()] = v.strip()
sector = env["PAYGINE_SECTOR"]; password = env["PAYGINE_PASSWORD"]; cur = env.get("PAYGINE_CURRENCY", "643")

def sig(*parts):
    raw = "".join(parts) + password
    return base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()

def call(method, path, form=None):
    # TCP to the tunnel (172.17.0.1:9443), TLS SNI + Host = test.best2pay.net — same as the backend does
    ctx = ssl.create_default_context()
    sock = socket.create_connection(("172.17.0.1", 9443), timeout=20)
    tls = ctx.wrap_socket(sock, server_hostname="test.best2pay.net")
    conn = http.client.HTTPSConnection("test.best2pay.net", timeout=20)
    conn.sock = tls
    body = urllib.parse.urlencode(form) if form else None
    headers = {"Host": "test.best2pay.net", "User-Agent": "NADOO-probe/1.0"}
    if method == "POST":
        headers["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
        conn.request("POST", path, body=body, headers=headers)
    else:
        conn.request("GET", path + ("?" + body if body else ""), headers=headers)
    r = conn.getresponse(); data = r.read().decode("utf-8", "replace"); conn.close()
    return r.status, data

def preview(t, n=260):
    t = re.sub(r"<signature>.*?</signature>", "[sig]", t, flags=re.S)
    t = re.sub(r"\s+", " ", t)
    return t[:n]

sd_ref = "nadoo-tunnel-probe"
st, body = call("POST", "/webapi/Register", {"sector": sector, "amount": "100", "currency": cur, "description": "NADOO",
    "fiscal_positions": "1;100;6;NADOO", "sd_ref": sd_ref, "mode": "1", "signature": sig(sector, "100", cur)})
print("REGISTER", st, preview(body))
m = re.search(r"<id>(\d+)</id>", body) or re.search(r"^\s*(\d+)\s*$", body)
if not m:
    raise SystemExit("no order id")
oid = m.group(1)
st, body = call("GET", "/webapi/b2puser/sd-services/SDPayInSBP", {"sector": sector, "id": oid, "sd_ref": sd_ref, "mode": "1", "signature": sig(sector, oid, sd_ref)})
t = re.search(r"<title>(.*?)</title>", body, re.S)
print("SDPAYINSBP", st, "bytes=%d" % len(body), "title=%r" % (t.group(1).strip() if t else ""))
st, body = call("POST", "/test/SBPTestCase", {"sector": sector, "order_id": oid, "case_id": "150", "mode": "1", "signature": sig(sector, "150", oid)})
print("SBPTESTCASE", st, preview(body))
time.sleep(5)
st, body = call("POST", "/webapi/Order", {"sector": sector, "id": oid, "signature": sig(sector, oid)})
state = re.search(r"<state>([^<]+)</state>", body)
op = re.search(r"<operation>.*?<type>([^<]+)</type>.*?<state>([^<]+)</state>", body, re.S)
print("ORDER", st, "id=%s state=%s operation=%s" % (oid, state.group(1) if state else "?", op.groups() if op else None))
PY
echo "--- backend env / health ---"
docker exec infra-backend-1 printenv PAYGINE_CONNECT_HOST PAYGINE_CONNECT_PORT PAYGINE_API_URL 2>/dev/null
docker exec infra-backend-1 wget -q -O - http://127.0.0.1:8080/v1/actuator/health 2>/dev/null
echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 90
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
