# Six test Kubyshka deals against test.best2pay.net.
# Reads sector, password and platform account from infra/.env.vps. Does not print them.
import base64
import hashlib
import re
import time
import urllib.parse
import urllib.request
from pathlib import Path

root = Path(__file__).resolve().parents[3]
env_path = root / "aidd_solve_help" / "7_Frontend" / "infra" / ".env.vps"
env = {}
for line in env_path.read_text(encoding="utf-8").splitlines():
    line = line.strip()
    if not line or line.startswith("#") or "=" not in line:
        continue
    k, v = line.split("=", 1)
    env[k.strip()] = v.strip().strip('"')

sector = env["PAYGINE_SECTOR"]
password = env["PAYGINE_PASSWORD"]
cur = env.get("PAYGINE_CURRENCY", "643")
acc = env.get("PAYGINE_PLATFORM_ACCOUNT", "")
base = "https://test.best2pay.net"
pan = "2200019999000007"
phone = env.get("PAYGINE_TEST_SBP_PHONE", "70115110123")
bank = env.get("PAYGINE_SBP_BANK_ID", "1crt88888881")


def sig(*parts):
    raw = "".join("" if p is None else str(p) for p in parts) + password
    return base64.b64encode(hashlib.sha256(raw.encode()).hexdigest().encode()).decode()


def call(method, path, form=None, timeout=40):
    data = urllib.parse.urlencode(form).encode() if form else None
    url = base + path
    if method == "GET" and data:
        url = url + "?" + data.decode()
        data = None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("User-Agent", "NADOO-probe/1.0")
    if data is not None:
        req.add_header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = resp.read(8000).decode("utf-8", "replace")
            return resp.status, body
    except urllib.error.HTTPError as e:
        body = e.read(8000).decode("utf-8", "replace")
        return e.code, body
    except Exception as e:
        return 0, type(e).__name__ + " " + str(e)[:160]


def oid_of(body):
    m = re.search(r"<id>(\d+)</id>", body) or re.search(r"^\s*(\d+)\s*$", body)
    return m.group(1) if m else ""


def brief(body):
    body = re.sub(r"<signature>.*?</signature>", "[sig]", body, flags=re.S)
    c = re.search(r"<code>([^<]+)</code>", body)
    d = re.search(r"<description>([^<]+)</description>", body)
    st = re.search(r"<state>([^<]+)</state>", body)
    bits = []
    if c:
        bits.append("code=" + c.group(1))
    if d:
        bits.append(d.group(1)[:90])
    if st:
        bits.append("state=" + st.group(1))
    if bits:
        return " ".join(bits)
    return re.sub(r"\s+", " ", body)[:140]


def register(amount_kop, sd_ref):
    status, body = call("POST", "/webapi/Register", {
        "sector": sector,
        "amount": str(amount_kop),
        "currency": cur,
        "description": "NADOO",
        "fiscal_positions": "1;%s;6;NADOO" % amount_kop,
        "sd_ref": sd_ref,
        "mode": "1",
        "signature": sig(sector, str(amount_kop), cur),
    })
    return oid_of(body), status, brief(body)


def balance(sd_ref):
    status, body = call("POST", "/webapi/b2puser/sd-services/SDGetBalance", {
        "sector": sector, "sd_ref": sd_ref, "signature": sig(sector, sd_ref),
    })
    m = re.search(r"<balance>(\d+)</balance>", body) or re.search(r"<available_balance>(\d+)</available_balance>", body)
    return (m.group(1) if m else "?"), brief(body)


def pay_card(sd_ref, payer_kop):
    oid, status, info = register(payer_kop, sd_ref)
    if not oid:
        return "payin-fail " + info
    status, body = call("POST", "/webapi/b2puser/sd-services/SDPayIn", {
        "sector": sector, "id": oid, "sd_ref": sd_ref, "pan": pan,
        "month": "12", "year": "2030", "cvc": "123", "holder": "NADOO TEST",
        "signature": sig(sector, oid, pan, sd_ref),
    })
    time.sleep(2)
    status2, ob = call("POST", "/webapi/Order", {"sector": sector, "id": oid, "signature": sig(sector, oid)})
    state = re.search(r"<state>([^<]+)</state>", ob)
    return "order=%s payin=%s order_state=%s %s" % (oid, status, state.group(1) if state else "?", brief(body))


def pay_sbp(sd_ref, payer_kop):
    oid, status, info = register(payer_kop, sd_ref)
    if not oid:
        return "payin-fail " + info
    call("GET", "/webapi/b2puser/sd-services/SDPayInSBP", {
        "sector": sector, "id": oid, "sd_ref": sd_ref, "mode": "1",
        "signature": sig(sector, oid, sd_ref),
    })
    status, body = call("POST", "/test/SBPTestCase", {
        "sector": sector, "order_id": oid, "case_id": "150", "mode": "1",
        "signature": sig(sector, "150", oid),
    })
    time.sleep(4)
    status2, ob = call("POST", "/webapi/Order", {"sector": sector, "id": oid, "signature": sig(sector, oid)})
    state = re.search(r"<state>([^<]+)</state>", ob)
    return "order=%s sbp=%s order_state=%s" % (oid, brief(body), state.group(1) if state else "?")


def card_out(sd_ref, amount_kop, uk):
    oid, status, info = register(amount_kop, sd_ref)
    if not oid:
        return "reg-fail " + info
    status, body = call("POST", "/webapi/b2puser/sd-services/SDPayOut", {
        "sector": sector, "id": oid, "pan": pan, "amount": str(amount_kop), "currency": cur,
        "sd_ref": sd_ref, "unique_key": uk,
        "signature": sig(sector, oid, pan, str(amount_kop), cur, sd_ref, uk),
    })
    return "order=%s %s" % (oid, brief(body))


def sbp_out(sd_ref, amount_kop, uk):
    oid, status, info = register(amount_kop, sd_ref)
    if not oid:
        return "reg-fail " + info
    status, body = call("POST", "/webapi/b2puser/sd-services/SDPayOutSBPPrecheck", {
        "sector": sector, "id": oid, "sd_ref": sd_ref, "phone": phone, "bank_id": bank,
        "amount": str(amount_kop), "currency": cur, "description": "NADOO",
        "signature": sig(sector, oid, phone, bank, str(amount_kop), cur),
    })
    pre = re.search(r"<precheck_id>([^<]+)</precheck_id>", body)
    if not pre:
        return "precheck-fail order=%s %s" % (oid, brief(body))
    status, body = call("POST", "/webapi/b2puser/sd-services/SDPayOutSBP", {
        "sector": sector, "id": oid, "precheck_id": pre.group(1), "sd_ref": sd_ref, "unique_key": uk,
        "signature": sig(sector, oid, sd_ref, pre.group(1), uk),
    })
    return "order=%s %s" % (oid, brief(body))


def purchase(sd_ref, amount_kop, uk):
    if not acc:
        return "no-platform-account"
    oid, status, info = register(amount_kop, sd_ref)
    if not oid:
        return "reg-fail " + info
    status, body = call("POST", "/webapi/b2puser/sd-services/SDPurchase", {
        "sector": sector, "id": oid, "amount": str(amount_kop), "currency": cur,
        "sd_ref": sd_ref, "description": "NADOO", "unique_key": uk,
        "fiscal_positions": "1;%s;6;NADOO" % amount_kop, "acc_number": acc,
        "signature": sig(sector, oid, str(amount_kop), cur, sd_ref, uk),
    })
    return "order=%s %s" % (oid, brief(body))


def main():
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
        print("===", name, "sd_ref=" + sd, "pay_kop=" + str(payer), "out_kop=" + str(out_kop), "keep_kop=" + str(keep), flush=True)
        print("PAYIN", pay_card(sd, payer) if card else pay_sbp(sd, payer), flush=True)
        bal, binfo = balance(sd)
        print("BALANCE_AFTER_PAYIN", bal, binfo, flush=True)
        uk = name.replace("-", "")[:12]
        print("OUT", card_out(sd, out_kop, uk + "out") if card else sbp_out(sd, out_kop, uk + "out"), flush=True)
        print("KEEP", purchase(sd, keep, uk + "fee"), flush=True)
        bal, binfo = balance(sd)
        print("BALANCE_LEFT", bal, flush=True)


if __name__ == "__main__":
    main()
