#!/usr/bin/env bash
# Установка edge reverse-proxy на «белом» VPS (Yandex Cloud / Timeweb / Beget / Selectel).
# Использование:
#   ORIGIN_IP=138.16.177.169 bash setup-edge-proxy.sh
# После установки в DNS (VDSINA) смените A-записи nadoo.ru / www / app / api
# на публичный IP ЭТОГО сервера.

set -euo pipefail

ORIGIN_IP="${ORIGIN_IP:-138.16.177.169}"
DOMAINS=(nadoo.ru www.nadoo.ru app.nadoo.ru api.nadoo.ru)
EMAIL="${CERTBOT_EMAIL:-admin@nadoo.ru}"

export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y nginx certbot python3-certbot-nginx curl

mkdir -p /var/www/certbot /etc/nginx/sites-available /etc/nginx/sites-enabled

# TCPMSS — иногда помогает на LTE с низким MTU (поверх whitelist-прокси)
if ! grep -q 'TCPMSS' /etc/ufw/before.rules 2>/dev/null; then
  iptables -t mangle -C POSTROUTING -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null \
    || iptables -t mangle -A POSTROUTING -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu || true
fi

CONF_SRC="$(dirname "$0")/../nginx/edge-proxy.conf"
if [[ ! -f "$CONF_SRC" ]]; then
  CONF_SRC="/tmp/edge-proxy.conf"
fi
sed "s/ORIGIN_IP/${ORIGIN_IP}/g" "$CONF_SRC" > /etc/nginx/sites-available/nadoo-edge.conf
ln -sfn /etc/nginx/sites-available/nadoo-edge.conf /etc/nginx/sites-enabled/nadoo-edge.conf
rm -f /etc/nginx/sites-enabled/default

# Временный HTTP-only, чтобы выпустить сертификаты
cat > /etc/nginx/sites-available/nadoo-edge-http.conf <<EOF
server {
    listen 80 default_server;
    listen [::]:80 default_server;
    server_name ${DOMAINS[*]};
    location ^~ /.well-known/acme-challenge/ {
        root /var/www/certbot;
        default_type "text/plain";
        try_files \$uri =404;
    }
    location / { return 200 'edge-ok\n'; add_header Content-Type text/plain; }
}
EOF
ln -sfn /etc/nginx/sites-available/nadoo-edge-http.conf /etc/nginx/sites-enabled/nadoo-edge-http.conf
rm -f /etc/nginx/sites-enabled/nadoo-edge.conf
nginx -t && systemctl reload nginx

echo "=== ВАЖНО: сейчас переключите DNS A-записи на IP этого сервера ==="
echo "    nadoo.ru, www.nadoo.ru, app.nadoo.ru, api.nadoo.ru → $(curl -4 -s --max-time 5 ifconfig.me || hostname -I | awk '{print $1}')"
echo "    Origin остаётся ${ORIGIN_IP} (прокси ходит туда по HTTPS)."
echo "После обновления DNS нажмите Enter..."
read -r _

certbot certonly --webroot -w /var/www/certbot \
  -d nadoo.ru -d www.nadoo.ru \
  --email "$EMAIL" --agree-tos --non-interactive || true
certbot certonly --webroot -w /var/www/certbot \
  -d app.nadoo.ru \
  --email "$EMAIL" --agree-tos --non-interactive || true
certbot certonly --webroot -w /var/www/certbot \
  -d api.nadoo.ru \
  --email "$EMAIL" --agree-tos --non-interactive || true

# SSL options / dhparam если нет
[[ -f /etc/letsencrypt/options-ssl-nginx.conf ]] || curl -fsSL https://raw.githubusercontent.com/certbot/certbot/master/certbot-nginx/certbot_nginx/_internal/tls_configs/options-ssl-nginx.conf -o /etc/letsencrypt/options-ssl-nginx.conf
[[ -f /etc/letsencrypt/ssl-dhparams.pem ]] || openssl dhparam -out /etc/letsencrypt/ssl-dhparams.pem 2048

rm -f /etc/nginx/sites-enabled/nadoo-edge-http.conf
ln -sfn /etc/nginx/sites-available/nadoo-edge.conf /etc/nginx/sites-enabled/nadoo-edge.conf
nginx -t && systemctl reload nginx

echo "Edge proxy ready. Test from mobile LTE: https://nadoo.ru https://app.nadoo.ru"
