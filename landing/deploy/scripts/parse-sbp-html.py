from pathlib import Path
import os, re
p = Path(os.environ["TEMP"]) / "nadoo-sbp-probe" / "sdpayinsbp.html"
c = p.read_text(encoding="utf-8", errors="replace")
print("len", len(c))
for k in ["SBPTestCase", "case_id", "webapi/test", "payload", "nspk", "bank_id", "qrcId", "QRC", "paymentData", "orderId", "sector", "qr-code", "data-qr"]:
    n = c.lower().count(k.lower())
    if n:
        print(f"count {k}={n}")
print("--- js ---")
for m in re.findall(r'src="(/[^"]+\.js)"', c):
    print(m)
print("--- img ---")
for m in re.findall(r'<img[^>]+src="([^"]+)"', c):
    print(m[:160])
print("--- data attrs sample ---")
attrs = re.findall(r'data-[\w-]+=("[^"]{0,80}"|[^\s>]+)', c)
print("nattrs", len(attrs))
for a in attrs[:40]:
    print(a[:120])
print("--- snippet around nspk ---")
i = c.lower().find("nspk")
if i >= 0:
    print(c[max(0, i-200):i+400])
print("--- snippet around QRC ---")
i = c.find("QRC")
if i >= 0:
    print(c[max(0, i-200):i+400])
