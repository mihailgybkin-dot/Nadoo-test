"""Finish the deals the first pass did not split. Does not print secrets."""
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import six_kubyshka_deals as d


def page_url(oid, sd_ref):
    sig = d.sig(d.sector, oid, sd_ref)
    return (
        d.base + "/webapi/b2puser/sd-services/SDPayIn?sector=%s&id=%s&sd_ref=%s&signature=%s"
        % (d.sector, oid, sd_ref, sig)
    )


def finish_sbp(name, payer, out_kop, keep):
    sd = "nadoo-" + name
    print("===", name, flush=True)
    print("PAYIN", d.pay_sbp(sd, payer), flush=True)
    bal, info = d.balance(sd)
    print("BALANCE", bal, flush=True)
    if bal == "?" or bal == "0":
        return
    uk = name.replace("-", "")[:12]
    print("OUT", d.sbp_out(sd, out_kop, uk + "out2"), flush=True)
    print("KEEP", d.purchase(sd, keep, uk + "fee2"), flush=True)
    bal, info = d.balance(sd)
    print("LEFT", bal, flush=True)


def prepare_card(name, payer):
    sd = "nadoo-" + name
    oid, status, info = d.register(payer, sd)
    print("CARD_REG", name, "order=" + oid, info, flush=True)
    if not oid:
        return
    url = page_url(oid, sd)
    status, body = d.call("GET", "/webapi/b2puser/sd-services/SDPayIn", {
        "sector": d.sector, "id": oid, "sd_ref": sd, "signature": d.sig(d.sector, oid, sd),
    })
    title = re.search(r"<title>(.*?)</title>", body, re.S)
    text = re.sub(r"<[^>]+>", " ", body)
    text = re.sub(r"\s+", " ", text)
    out = Path(__file__).with_name("card-page-%s.txt" % name)
    out.write_text("order=%s status=%s title=%s\n%s\n" % (
        oid, status, title.group(1).strip()[:80] if title else "", text[:700]
    ), encoding="utf-8")
    print("CARD_PAGE", name, "order=" + oid, "status", status, "file", out.name, flush=True)


if __name__ == "__main__":
    finish_sbp("rent-100-sbp", 10500, 9000, 1500)
    prepare_card("rent-100-card", 12338)
    prepare_card("task-150-card", 16958)
    prepare_card("family-50-card", 8230)
