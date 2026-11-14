# Signed Register / Order / SBPTestCase via pay.best2pay.net TCP + test SNI. Password is not printed.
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
echo "=== direct test (12s) ==="
timeout 12 curl -4 -sS -o /dev/null -w "direct_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 10 https://test.best2pay.net/webapi/Register
echo "=== signed register via pay SNI ==="
python3 - <<'PY'
import hashlib, base64, urllib.parse, re
env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line=line.strip()
    if not line or line.startswith("#") or "=" not in line: continue
    k,v=line.split("=",1); env[k.strip()]=v.strip()
sector=env["PAYGINE_SECTOR"]; password=env["PAYGINE_PASSWORD"]; cur=env.get("PAYGINE_CURRENCY","643")

def sig(*parts):
    raw="".join(parts)+password
    return base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()

amount="100"
body=urllib.parse.urlencode({
  "sector": sector,
  "amount": amount,
  "currency": cur,
  "description": "NADOO",
  "fiscal_positions": "1;100;6;NADOO",
  "sd_ref": "nadoo-sni-probe",
  "signature": sig(sector, amount, cur),
})
open("/tmp/b2p_sni_reg.txt","w").write(body)
open("/tmp/b2p_sni_meta.py","w").write("sector=%r\npassword_len=%d\n" % (sector, len(password)))
print("reg_body_ready sector", sector)
PY
CURL_SNI='--connect-to test.best2pay.net:443:pay.best2pay.net:443'
timeout 15 curl -4 -sS -o /tmp/b2p_sni_reg.xml -w "sni_reg_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 8 \
  $CURL_SNI \
  -X POST "https://test.best2pay.net/webapi/Register" \
  -H "Content-Type: application/x-www-form-urlencoded; charset=UTF-8" \
  --data @/tmp/b2p_sni_reg.txt
echo "--- register ---"
sed -E "s#<signature>.*</signature>#<signature>hidden</signature>#" /tmp/b2p_sni_reg.xml | head -c 700
echo
python3 - <<'PY'
import hashlib, base64, urllib.parse, re
env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line=line.strip()
    if not line or line.startswith("#") or "=" not in line: continue
    k,v=line.split("=",1); env[k.strip()]=v.strip()
sector=env["PAYGINE_SECTOR"]; password=env["PAYGINE_PASSWORD"]
xml=open("/tmp/b2p_sni_reg.xml",encoding="utf-8",errors="replace").read()
m=re.search(r"<id>(\d+)</id>", xml)
oid=m.group(1) if m else "14206898"
print("order_id_for_followup", oid)
def sig(*parts):
    raw="".join(parts)+password
    return base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()
open("/tmp/b2p_sni_ord.txt","w").write(urllib.parse.urlencode({
  "sector": sector, "id": oid, "signature": sig(sector, oid)
}))
open("/tmp/b2p_sni_case.txt","w").write(urllib.parse.urlencode({
  "sector": sector, "id": oid, "case_id": "150", "signature": sig(sector, oid, "150")
}))
open("/tmp/b2p_sni_oid.txt","w").write(oid)
PY
echo "=== Order ==="
timeout 15 curl -4 -sS -o /tmp/b2p_sni_ord.xml -w "sni_ord_http=%{http_code}\n" --connect-timeout 8 \
  $CURL_SNI \
  -X POST "https://test.best2pay.net/webapi/Order" \
  -H "Content-Type: application/x-www-form-urlencoded; charset=UTF-8" \
  --data @/tmp/b2p_sni_ord.txt
sed -E "s#<signature>.*</signature>#<signature>hidden</signature>#" /tmp/b2p_sni_ord.xml | head -c 500
echo
echo "=== SBPTestCase ==="
timeout 15 curl -4 -sS -o /tmp/b2p_sni_case.xml -w "sni_case_http=%{http_code}\n" --connect-timeout 8 \
  $CURL_SNI \
  -X POST "https://test.best2pay.net/webapi/test/SBPTestCase" \
  -H "Content-Type: application/x-www-form-urlencoded; charset=UTF-8" \
  --data @/tmp/b2p_sni_case.txt
sed -E "s#<signature>.*</signature>#<signature>hidden</signature>#" /tmp/b2p_sni_case.xml | head -c 700
echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 70
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
