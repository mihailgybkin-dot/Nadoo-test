# Signed Register smoke: VPS via SNI to pay.best2pay.net. Does not print the password.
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
echo "=== backend register logs ==="
docker logs infra-backend-1 --since 2h 2>&1 | grep -iE "Paygine Register|Invalid signature|webapi/Register" | tail -30
echo "=== signed register via SNI ==="
python3 - <<'PY'
import hashlib, base64, os, subprocess, urllib.parse
env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line=line.strip()
    if not line or line.startswith("#") or "=" not in line:
        continue
    k,v=line.split("=",1)
    env[k.strip()]=v.strip()
sector=env.get("PAYGINE_SECTOR","")
password=env.get("PAYGINE_PASSWORD","")
print("sector_len", len(sector), "pass_len", len(password), "pass_alnum", password.isalnum())
amount="100"
currency=env.get("PAYGINE_CURRENCY","643")
raw=sector+amount+currency+password
hexd=hashlib.sha256(raw.encode()).hexdigest()
sig=base64.b64encode(hexd.encode()).decode()
body=urllib.parse.urlencode({
  "sector": sector,
  "amount": amount,
  "currency": currency,
  "description": "NADOO",
  "signature": sig,
})
open("/tmp/b2p_reg_body.txt","w").write(body)
print("concat_len", len(raw), "sig_prefix", sig[:12])
PY
timeout 15 curl -4 -sS -o /tmp/b2p_reg.xml -w "sni_http=%{http_code}\n" --connect-timeout 8 \
  --connect-to test.best2pay.net:443:pay.best2pay.net:443 \
  -X POST "https://test.best2pay.net/webapi/Register" \
  -H "Content-Type: application/x-www-form-urlencoded; charset=UTF-8" \
  --data @/tmp/b2p_reg_body.txt
echo "--- sni body ---"
sed -E "s#<signature>.*</signature>#<signature>hidden</signature>#" /tmp/b2p_reg.xml | head -c 500
echo
echo "=== md5-hex via SNI ==="
python3 - <<'PY'
import hashlib, base64, os, urllib.parse
env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line=line.strip()
    if not line or line.startswith("#") or "=" not in line: continue
    k,v=line.split("=",1); env[k.strip()]=v.strip()
raw=env["PAYGINE_SECTOR"]+"100"+env.get("PAYGINE_CURRENCY","643")+env["PAYGINE_PASSWORD"]
hexd=hashlib.md5(raw.encode()).hexdigest()
sig=base64.b64encode(hexd.encode()).decode()
body=urllib.parse.urlencode({"sector":env["PAYGINE_SECTOR"],"amount":"100","currency":env.get("PAYGINE_CURRENCY","643"),"description":"NADOO","signature":sig})
open("/tmp/b2p_reg_md5.txt","w").write(body)
PY
timeout 15 curl -4 -sS -o /tmp/b2p_reg_md5.xml -w "md5_http=%{http_code}\n" --connect-timeout 8 \
  --connect-to test.best2pay.net:443:pay.best2pay.net:443 \
  -X POST "https://test.best2pay.net/webapi/Register" \
  -H "Content-Type: application/x-www-form-urlencoded; charset=UTF-8" \
  --data @/tmp/b2p_reg_md5.txt
sed -E "s#<signature>.*</signature>#<signature>hidden</signature>#" /tmp/b2p_reg_md5.xml | head -c 400
echo
echo "=== docker env pass_len ==="
docker exec infra-backend-1 sh -c 'echo -n "$PAYGINE_PASSWORD" | wc -c; echo -n "$PAYGINE_SECTOR"'
echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 70
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host $_ -ForegroundColor Yellow } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
