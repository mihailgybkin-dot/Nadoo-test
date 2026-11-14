#!/bin/bash
# Send-only mail on the VPS: Postfix + OpenDKIM, From noreply@nadoo.ru.
# Does not print the SMTP password.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

ENV_FILE=/opt/nadoo/infra/.env
BACKUP="${ENV_FILE}.bak-before-localmail"
HELO_NAME="$(hostname -f)"
if [ -z "$HELO_NAME" ]; then
  HELO_NAME="$(hostname)"
fi

echo "postfix postfix/mailname string nadoo.ru" | debconf-set-selections
echo "postfix postfix/main_mailer_type select Internet Site" | debconf-set-selections
apt-get update -qq
apt-get install -y postfix opendkim opendkim-tools sasl2-bin libsasl2-modules

install -d -m 750 -o opendkim -g opendkim /etc/opendkim /etc/opendkim/keys /etc/opendkim/keys/nadoo.ru
if [ ! -f /etc/opendkim/keys/nadoo.ru/nadoo.private ]; then
  opendkim-genkey -b 2048 -d nadoo.ru -s nadoo -D /etc/opendkim/keys/nadoo.ru
fi
chown -R opendkim:opendkim /etc/opendkim
chmod 700 /etc/opendkim/keys/nadoo.ru
chmod 600 /etc/opendkim/keys/nadoo.ru/nadoo.private

cat > /etc/opendkim/key.table << 'EOF'
nadoo._domainkey.nadoo.ru nadoo.ru:nadoo:/etc/opendkim/keys/nadoo.ru/nadoo.private
EOF
cat > /etc/opendkim/signing.table << 'EOF'
*@nadoo.ru nadoo._domainkey.nadoo.ru
EOF
cat > /etc/opendkim/trusted.hosts << 'EOF'
127.0.0.1
localhost
172.16.0.0/12
138.16.177.169
EOF
chown opendkim:opendkim /etc/opendkim/key.table /etc/opendkim/signing.table /etc/opendkim/trusted.hosts

cat > /etc/opendkim.conf << EOF
Syslog yes
SyslogSuccess yes
Canonicalization relaxed/relaxed
Mode s
SubDomains no
OversignHeaders From
AutoRestart yes
AutoRestartRate 10/1h
UMask 007
UserID opendkim:opendkim
Socket inet:8891@127.0.0.1
PidFile /run/opendkim/opendkim.pid
KeyTable refile:/etc/opendkim/key.table
SigningTable refile:/etc/opendkim/signing.table
ExternalIgnoreList refile:/etc/opendkim/trusted.hosts
InternalHosts refile:/etc/opendkim/trusted.hosts
EOF

if [ -f /etc/default/opendkim ]; then
  sed -i 's|^SOCKET=.*|SOCKET="inet:8891@127.0.0.1"|' /etc/default/opendkim
  grep -q '^SOCKET=' /etc/default/opendkim || echo 'SOCKET="inet:8891@127.0.0.1"' >> /etc/default/opendkim
fi
install -d -m 755 -o opendkim -g opendkim /run/opendkim

if ! grep -q '^NADOO_SUBMISSION' /etc/postfix/master.cf; then
  cat >> /etc/postfix/master.cf << 'EOF'
# NADOO_SUBMISSION
submission inet n       -       n       -       -       smtpd
  -o syslog_name=postfix/submission
  -o smtpd_tls_security_level=encrypt
  -o smtpd_sasl_auth_enable=yes
  -o smtpd_sasl_type=cyrus
  -o smtpd_sasl_path=smtpd
  -o smtpd_sasl_security_options=noanonymous
  -o smtpd_tls_cert_file=/etc/letsencrypt/live/nadoo.ru/fullchain.pem
  -o smtpd_tls_key_file=/etc/letsencrypt/live/nadoo.ru/privkey.pem
  -o smtpd_relay_restrictions=permit_sasl_authenticated,reject
  -o smtpd_recipient_restrictions=permit_sasl_authenticated,reject
  -o milter_macro_daemon_name=ORIGINATING
EOF
fi

install -d -m 755 /etc/postfix/sasl
cat > /etc/postfix/sasl/smtpd.conf << 'EOF'
pwcheck_method: auxprop
auxprop_plugin: sasldb
mech_list: PLAIN LOGIN
sasldb_path: /etc/sasldb2
EOF

PW_FILE=/root/nadoo-smtp-pw.txt
if [ ! -s "$PW_FILE" ]; then
  python3 - << 'PY'
import secrets, pathlib
pathlib.Path("/root/nadoo-smtp-pw.txt").write_text(secrets.token_hex(24) + "\n")
PY
  chmod 600 "$PW_FILE"
fi
SMTP_PW="$(tr -d '\n' < "$PW_FILE")"
echo "$SMTP_PW" | saslpasswd2 -p -c -u nadoo.ru noreply
chgrp postfix /etc/sasldb2
chmod 640 /etc/sasldb2

if getent group ssl-cert >/dev/null; then
  usermod -aG ssl-cert postfix
fi

postconf -e "myhostname = ${HELO_NAME}"
postconf -e "myorigin = nadoo.ru"
postconf -e "mydestination = ${HELO_NAME}, localhost.localdomain, localhost"
postconf -e "inet_interfaces = all"
postconf -e "inet_protocols = ipv4"
postconf -e "mynetworks = 127.0.0.0/8 172.16.0.0/12"
postconf -e "smtpd_relay_restrictions = permit_mynetworks, permit_sasl_authenticated, reject_unauth_destination"
postconf -e "smtpd_recipient_restrictions = permit_mynetworks, permit_sasl_authenticated, reject_unauth_destination"
postconf -e "smtpd_sasl_auth_enable = no"
postconf -e "smtp_tls_security_level = may"
postconf -e "smtpd_tls_security_level = may"
postconf -e "smtp_helo_name = ${HELO_NAME}"
postconf -e "milter_default_action = accept"
postconf -e "milter_protocol = 6"
postconf -e "smtpd_milters = inet:127.0.0.1:8891"
postconf -e "non_smtpd_milters = inet:127.0.0.1:8891"
postconf -e "disable_vrfy_command = yes"

install -d /etc/letsencrypt/renewal-hooks/deploy
cat > /etc/letsencrypt/renewal-hooks/deploy/reload-postfix.sh << 'EOF'
#!/bin/sh
systemctl reload postfix || true
EOF
chmod 755 /etc/letsencrypt/renewal-hooks/deploy/reload-postfix.sh

if command -v ufw >/dev/null && ufw status | grep -q 'Status: active'; then
  ufw allow 587/tcp >/dev/null || true
fi

systemctl enable opendkim postfix
systemctl restart opendkim
systemctl restart postfix
postfix check

python3 - << 'PY'
import smtplib, pathlib
pw = pathlib.Path("/root/nadoo-smtp-pw.txt").read_text().strip()
body = (
    "From: Nadoo <noreply@nadoo.ru>\r\n"
    "To: noreply@nadoo.ru\r\n"
    "Subject: Nadoo VPS mail test\r\n"
    "\r\n"
    "Test from VPS Postfix. Safe to delete.\r\n"
)
smtp = smtplib.SMTP("nadoo.ru", 587, timeout=30)
smtp.ehlo("nadoo.ru")
smtp.starttls()
smtp.ehlo("nadoo.ru")
smtp.login("noreply@nadoo.ru", pw)
smtp.sendmail("noreply@nadoo.ru", ["noreply@nadoo.ru"], body)
smtp.quit()
print("LOCAL_SMTP_OK")
PY

# Prove the backend container can open the submission port before we switch it.
if docker exec infra-backend-1 wget -S -O- --timeout=12 --no-check-certificate https://nadoo.ru:587/ >/tmp/nadoo-mail-probe.txt 2>&1; then
  true
fi
if grep -q 'connected' /tmp/nadoo-mail-probe.txt; then
  echo "CONTAINER_PORT_OK"
else
  echo "CONTAINER_PORT_FAIL"
  sed -n '1,20p' /tmp/nadoo-mail-probe.txt
  exit 1
fi

cp -a "$ENV_FILE" "$BACKUP"
chmod 600 "$BACKUP"
python3 - << 'PY'
import pathlib, re
env_path = pathlib.Path("/opt/nadoo/infra/.env")
pw = pathlib.Path("/root/nadoo-smtp-pw.txt").read_text().strip()
text = env_path.read_text(encoding="utf-8")
def upsert(text, key, value):
    line = f"{key}={value}"
    if re.search(rf"^{re.escape(key)}=", text, re.M):
        return re.sub(rf"^{re.escape(key)}=.*$", line, text, count=1, flags=re.M)
    if not text.endswith("\n"):
        text += "\n"
    return text + line + "\n"
text = upsert(text, "SMTP_HOST", "nadoo.ru")
text = upsert(text, "SMTP_PORT", "587")
text = upsert(text, "SMTP_USER", "noreply@nadoo.ru")
text = upsert(text, "SMTP_PASSWORD", pw)
text = upsert(text, "SMTP_FROM", "noreply@nadoo.ru")
text = upsert(text, "EMAIL_RELAY_URL", "false")
env_path.write_text(text, encoding="utf-8")
env_path.chmod(0o600)
print("ENV_UPDATED")
PY

cd /opt/nadoo/infra
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --no-deps --force-recreate backend

ok=0
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24; do
  if curl -sf http://127.0.0.1:8080/v1/actuator/health | grep -q UP; then
    ok=1
    break
  fi
  sleep 5
done
if [ "$ok" != 1 ]; then
  echo "BACKEND_HEALTH_FAIL"
  cp -a "$BACKUP" "$ENV_FILE"
  docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --no-deps --force-recreate backend
  exit 1
fi

echo "BACKEND_UP"
docker exec infra-backend-1 sh -c 'printenv SMTP_HOST SMTP_PORT SMTP_FROM EMAIL_RELAY_URL; if [ -n "$SMTP_USER" ]; then echo SMTP_USER=set; fi; if [ -n "$SMTP_PASSWORD" ]; then echo SMTP_PASSWORD=set; fi'

echo "DNS_DKIM_BEGIN"
sed 's/[[:space:]][[:space:]]*/ /g' /etc/opendkim/keys/nadoo.ru/nadoo.txt
echo "DNS_DKIM_END"
echo "HELO=${HELO_NAME}"
echo "MAIL_SETUP_OK"
