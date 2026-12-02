# Six Kubyshka test deals through the VPS reverse tunnel.
# Password and sector are read on the server and are not printed.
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
import hashlib, base64, urllib.parse, re, ssl, socket, time, http.client

env = {}
for line in open("/opt/nadoo/infra/.env", encoding="utf-8"):
    line = line.strip()
    if not line or line.startswith("#") or "=" not in line:
        continue
    k, v = line.split("=", 1)
    env[k.strip()] = v.strip().strip('"')
sector = env["PAYGINE_SECTOR"]
password = env["PAYGINE_PASSWORD"]
cur = env.get("PAYGINE_CURRENCY", "643")
acc = env.get("PAYGINE_PLATFORM_ACCOUNT") or env.get("SBER_IP_ACCOUNT_NUMBER") or ""
pan = "2200019999000007"
phone = env.get("PAYGINE_TEST_SBP_PHONE", "70115110123")
bank = env.get("PAYGINE_SBP_BANK_ID", "1crt88888881")

def sig(*parts):
    raw = "".join("" if p is None else str(p) for p in parts) + password
    return base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()

def call(method, path, form=None):
    ctx = ssl.create_default_context()
    sock = socket.create_connection(("172.17.0.1", 9443), timeout=25)
    sock.settimeout(25)
    tls = ctx.wrap_socket(sock, server_hostname="test.best2pay.net")
    conn = http.client.HTTPSConnection("test.best2pay.net", timeout=40)
    conn.sock = tls
    body = urllib.parse.urlencode(form) if form else None
    headers = {"Host": "test.best2pay.net", "User-Agent": "NADOO-probe/1.0"}
    if method == "POST":
        headers["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
        conn.request("POST", path, body=body, headers=headers)
    else:
        conn.request("GET", path + ("?" + body if body else ""), headers=headers)
    r = conn.getresponse()
    data = r.read().decode("utf-8", "replace")
    conn.close()
    return r.status, data

def preview(t, n=220):
    t = re.sub(r"<signature>.*?</signature>", "[sig]", t, flags=re.S)
    t = re.sub(r"password=[^&]+", "password=***", t)
    t = re.sub(r"\s+", " ", t)
    return t[:n]

def oid_of(body):
    m = re.search(r"<id>(\d+)</id>", body) or re.search(r"^\s*(\d+)\s*$", body)
    return m.group(1) if m else ""

def err_of(body):
    c = re.search(r"<code>([^<]+)</code>", body)
    d = re.search(r"<description>([^<]+)</description>", body)
    st = re.search(r"<state>([^<]+)</state>", body)
    bits = []
    if c: bits.append("code=" + c.group(1))
    if d: bits.append(d.group(1)[:80])
    if st: bits.append("state=" + st.group(1))
    return " ".join(bits) or preview(body, 140)

def register(amount_kop, sd_ref, desc):
    form = {
        "sector": sector, "amount": str(amount_kop), "currency": cur, "description": desc,
        "fiscal_positions": "1;%s;6;NADOO" % amount_kop, "sd_ref": sd_ref, "mode": "1",
        "signature": sig(sector, str(amount_kop), cur),
    }
    st, body = call("POST", "/webapi/Register", form)
    return oid_of(body), st, err_of(body)

def balance(sd_ref):
    st, body = call("POST", "/webapi/b2puser/sd-services/SDGetBalance", {
        "sector": sector, "sd_ref": sd_ref, "signature": sig(sector, sd_ref),
    })
    m = re.search(r"<balance>(\d+)</balance>", body) or re.search(r"<available_balance>(\d+)</available_balance>", body)
    return (m.group(1) if m else "?"), err_of(body)

def pay_card(sd_ref, payer_kop):
    oid, st, info = register(payer_kop, sd_ref, "NADOO")
    if not oid:
        return "payin-fail " + info
    form = {
        "sector": sector, "id": oid, "sd_ref": sd_ref, "pan": pan,
        "month": "12", "year": "2030", "cvc": "123", "holder": "NADOO TEST",
        "signature": sig(sector, oid, pan, sd_ref),
    }
    st, body = call("POST", "/webapi/b2puser/sd-services/SDPayIn", form)
    time.sleep(2)
    st2, ob = call("POST", "/webapi/Order", {"sector": sector, "id": oid, "signature": sig(sector, oid)})
    state = re.search(r"<state>([^<]+)</state>", ob)
    return "order=%s payin=%s order_state=%s %s" % (oid, st, state.group(1) if state else "?", err_of(body))

def pay_sbp(sd_ref, payer_kop):
    oid, st, info = register(payer_kop, sd_ref, "NADOO")
    if not oid:
        return "payin-fail " + info
    st, body = call("GET", "/webapi/b2puser/sd-services/SDPayInSBP", {
        "sector": sector, "id": oid, "sd_ref": sd_ref, "mode": "1",
        "signature": sig(sector, oid, sd_ref),
    })
    st, body = call("POST", "/test/SBPTestCase", {
        "sector": sector, "order_id": oid, "case_id": "150", "mode": "1",
        "signature": sig(sector, "150", oid),
    })
    time.sleep(4)
    st2, ob = call("POST", "/webapi/Order", {"sector": sector, "id": oid, "signature": sig(sector, oid)})
    state = re.search(r"<state>([^<]+)</state>", ob)
    return "order=%s sbp=%s order_state=%s" % (oid, err_of(body), state.group(1) if state else "?")

def card_out(sd_ref, amount_kop, uk):
    oid, st, info = register(amount_kop, sd_ref, "NADOO")
    if not oid:
        return "reg-fail " + info
    form = {
        "sector": sector, "id": oid, "pan": pan, "amount": str(amount_kop), "currency": cur,
        "sd_ref": sd_ref, "unique_key": uk,
        "signature": sig(sector, oid, pan, str(amount_kop), cur, sd_ref, uk),
    }
    st, body = call("POST", "/webapi/b2puser/sd-services/SDPayOut", form)
    return "order=%s %s" % (oid, err_of(body))

def sbp_out(sd_ref, amount_kop, uk):
    oid, st, info = register(amount_kop, sd_ref, "NADOO")
    if not oid:
        return "reg-fail " + info
    st, body = call("POST", "/webapi/b2puser/sd-services/SDPayOutSBPPrecheck", {
        "sector": sector, "id": oid, "sd_ref": sd_ref, "phone": phone, "bank_id": bank,
        "amount": str(amount_kop), "currency": cur, "description": "NADOO",
        "signature": sig(sector, oid, phone, bank, str(amount_kop), cur),
    })
    pre = re.search(r"<precheck_id>([^<]+)</precheck_id>", body)
    if not pre:
        return "precheck-fail order=%s %s" % (oid, err_of(body))
    st, body = call("POST", "/webapi/b2puser/sd-services/SDPayOutSBP", {
        "sector": sector, "id": oid, "precheck_id": pre.group(1), "sd_ref": sd_ref, "unique_key": uk,
        "signature": sig(sector, oid, sd_ref, pre.group(1), uk),
    })
    return "order=%s %s" % (oid, err_of(body))

def purchase(sd_ref, amount_kop, uk):
    if not acc:
        return "no-platform-account"
    oid, st, info = register(amount_kop, sd_ref, "NADOO")
    if not oid:
        return "reg-fail " + info
    fd = ('{"type":1,"customerContact":"nadoohelp@mail.ru","items":[{"itemId":1,"quantity":1,"price":%d,"tax":6,'
          '"text":"NADOO","paymentMethodType":4,"paymentSubjectType":4}],'
          '"receiptClose":{"taxationSystem":1,"payments":[{"type":2,"amount":%d}]}}') % (amount_kop, amount_kop)
    form = {
        "sector": sector, "id": oid, "amount": str(amount_kop), "currency": cur,
        "sd_ref": sd_ref, "description": "NADOO", "unique_key": uk,
        "fiscaldata": fd, "acc_number": acc,
        "signature": sig(sector, oid, str(amount_kop), cur, sd_ref, uk),
    }
    st, body = call("POST", "/webapi/b2puser/sd-services/SDPurchase", form)
    return "order=%s %s" % (oid, err_of(body))

deals = [
    ("rent-100-card", True, 12338, 9000, 3338),
    ("rent-100-sbp", False, 10500, 9000, 1500),
    ("task-150-card", True, 16958, 13500, 3458),
    ("task-150-sbp", False, 15750, 13500, 2250),
    ("family-50-card", True, 8230, 5000, 3230),
    ("family-50-sbp", False, 5300, 5000, 300),
]
print("ACC_LAST4", acc[-4:] if len(acc) >= 4 else "missing")
for name, card, payer, out_kop, keep in deals:
    sd = "nadoo-" + name
    print("===", name, "sd_ref="+sd, "pay_kop="+str(payer), "out_kop="+str(out_kop), "keep_kop="+str(keep))
    print("PAYIN", pay_card(sd, payer) if card else pay_sbp(sd, payer))
    bal, binfo = balance(sd)
    print("BALANCE_AFTER_PAYIN", bal, binfo)
    print("OUT", card_out(sd, out_kop, name.replace("-", "")[:12] + "out") if card else sbp_out(sd, out_kop, name.replace("-", "")[:12] + "out"))
    print("KEEP", purchase(sd, keep, name.replace("-", "")[:12] + "fee"))
    bal, binfo = balance(sd)
    print("BALANCE_LEFT", bal)
PY
'@
$cmd = $cmd -replace "`r", ""
$r = Invoke-SSHCommand -SessionId $s.SessionId -Command $cmd -TimeOut 240
$r.Output | ForEach-Object { Write-Host $_ }
if ($r.Error) { $r.Error | ForEach-Object { Write-Host "ERR: $_" } }
Remove-SSHSession -SessionId $s.SessionId | Out-Null
