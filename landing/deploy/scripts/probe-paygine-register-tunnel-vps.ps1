# Signed Register through the VPS reverse tunnel (real test API). Password is not printed.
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
import hashlib, base64, urllib.parse
env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line=line.strip()
    if not line or line.startswith("#") or "=" not in line: continue
    k,v=line.split("=",1); env[k.strip()]=v.strip()
sector=env["PAYGINE_SECTOR"]; password=env["PAYGINE_PASSWORD"]; cur=env.get("PAYGINE_CURRENCY","643")
amount="100"
raw=sector+amount+cur+password
sig=base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()
body=urllib.parse.urlencode({
  "sector": sector,
  "amount": amount,
  "currency": cur,
  "description": "NADOO",
  "fiscal_positions": "1;100;6;NADOO",
  "signature": sig,
})
open("/tmp/b2p_tun_body.txt","w").write(body)
print("body_ready")
PY
timeout 15 curl -4 -sS -o /tmp/b2p_tun.xml -w "tun_http=%{http_code} connect=%{time_connect}\n" --connect-timeout 8 \
  --connect-to test.best2pay.net:443:172.17.0.1:9443 \
  -X POST "https://test.best2pay.net/webapi/Register" \
  -H "Content-Type: application/x-www-form-urlencoded; charset=UTF-8" \
  --data @/tmp/b2p_tun_body.txt
echo "--- body ---"
sed -E "s#<signature>.*</signature>#<signature>hidden</signature>#" /tmp/b2p_tun.xml | head -c 600
echo
docker exec infra-backend-1 printenv PAYGINE_CONNECT_HOST PAYGINE_CONNECT_PORT
timeout 8 wget -q -O - http://127.0.0.1:8080/v1/actuator/health 2>/dev/null || docker exec infra-backend-1 wget -q -O - http://127.0.0.1:8080/v1/actuator/health
echo
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 40
$r.Output | ForEach-Object { Write-Host $_ }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
