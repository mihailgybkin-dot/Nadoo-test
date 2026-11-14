#!/bin/bash
set -euo pipefail
python3 - << 'PY'
import re
import smtplib
from email.message import EmailMessage
from pathlib import Path
text = Path("/opt/nadoo/infra/.env").read_text(encoding="utf-8")
pw = re.search(r"^SMTP_PASSWORD=(.*)$", text, re.M).group(1).strip()

def send(to, subject, body):
    msg = EmailMessage()
    msg["From"] = "Nadoo <noreply@nadoo.ru>"
    msg["To"] = to
    msg["Subject"] = subject
    msg.set_content(body)
    smtp = smtplib.SMTP("127.0.0.1", 587, timeout=40)
    smtp.ehlo("nadoo.ru")
    smtp.starttls()
    smtp.ehlo("nadoo.ru")
    smtp.login("noreply@nadoo.ru", pw)
    smtp.send_message(msg)
    smtp.quit()

send(
    "noreply@nadoo.ru",
    "Nadoo VPS mail check",
    "This message was sent by the Nadoo VPS, not by REG.RU mail. You can delete it.",
)
print("QUEUED_OWN_DOMAIN")
send(
    "nadoo-vps-check-does-not-exist@gmail.com",
    "Nadoo VPS delivery check",
    "check",
)
print("QUEUED_GMAIL")
PY
sleep 12
echo "---log---"
journalctl -u postfix --since "3 min ago" -o cat | grep -E "status=|reject|defer|loops" | tail -n 30
echo "SEND_DONE"
