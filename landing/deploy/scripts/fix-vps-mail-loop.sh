#!/bin/bash
# Route mail for @nadoo.ru to the existing hosting MX so Postfix does not loop.
# Outbound mail to other domains still leaves this VPS directly.
set -euo pipefail
cat > /etc/postfix/transport << 'EOF'
nadoo.ru smtp:[mx1.hosting.reg.ru]
EOF
postmap /etc/postfix/transport
postconf -e "transport_maps = hash:/etc/postfix/transport"
postfix reload
python3 - << 'PY'
import re
import smtplib
from pathlib import Path
text = Path("/opt/nadoo/infra/.env").read_text(encoding="utf-8")
pw = re.search(r"^SMTP_PASSWORD=(.*)$", text, re.M).group(1).strip()
body = (
    "From: Nadoo <noreply@nadoo.ru>\r\n"
    "To: noreply@nadoo.ru\r\n"
    "Subject: Nadoo: письмо ушло с VPS\r\n"
    "\r\n"
    "Это проверка. Письмо отправил сервер Nadoo, не почта REG.RU.\r\n"
    "Его можно удалить.\r\n"
)
smtp = smtplib.SMTP("127.0.0.1", 587, timeout=30)
smtp.ehlo("nadoo.ru")
smtp.starttls()
smtp.ehlo("nadoo.ru")
smtp.login("noreply@nadoo.ru", pw)
smtp.sendmail("noreply@nadoo.ru", ["noreply@nadoo.ru"], body)
smtp.quit()
print("QUEUED_OWN_DOMAIN")
ext = (
    "From: Nadoo <noreply@nadoo.ru>\r\n"
    "To: nadoo-vps-check-does-not-exist@gmail.com\r\n"
    "Subject: Nadoo VPS delivery check\r\n"
    "\r\n"
    "check\r\n"
)
smtp = smtplib.SMTP("127.0.0.1", 587, timeout=30)
smtp.ehlo("nadoo.ru")
smtp.starttls()
smtp.ehlo("nadoo.ru")
smtp.login("noreply@nadoo.ru", pw)
smtp.sendmail("noreply@nadoo.ru", ["nadoo-vps-check-does-not-exist@gmail.com"], ext)
smtp.quit()
print("QUEUED_GMAIL")
PY
sleep 8
echo "---log---"
journalctl -u postfix --since "2 min ago" -o cat | grep -E "status=|reject|defer|loops" | tail -n 20
echo "FIX_MAIL_OK"
