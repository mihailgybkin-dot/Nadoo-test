#!/usr/bin/env bash
# Первичная настройка VPS Nadoo (Ubuntu): Docker, nginx, firewall, SSL для api.nadoo.ru
set -euo pipefail

API_DOMAIN="${API_DOMAIN:-api.nadoo.ru}"
APP_DIR="${APP_DIR:-/opt/nadoo}"
LANDING_DIR="${LANDING_DIR:-/var/www/nadoo/landing}"

echo "=== Nadoo VPS bootstrap ==="
echo "API domain: $API_DOMAIN"
echo "App dir:    $APP_DIR"

export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get upgrade -y -qq

apt-get install -y -qq curl git ufw nginx certbot python3-certbot-nginx unzip

if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sh
fi
systemctl enable docker
systemctl start docker

ufw --force reset
ufw default deny incoming
ufw default allow outgoing
ufw allow 22/tcp
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

mkdir -p "$APP_DIR" "$LANDING_DIR"

if [[ -f /tmp/api.nadoo.ru.conf ]]; then
  cp /tmp/api.nadoo.ru.conf /etc/nginx/sites-available/api.nadoo.ru
else
  echo "ERROR: /tmp/api.nadoo.ru.conf not found"
  exit 1
fi

rm -f /etc/nginx/sites-enabled/default
ln -sf /etc/nginx/sites-available/api.nadoo.ru /etc/nginx/sites-enabled/api.nadoo.ru
nginx -t
systemctl enable nginx
systemctl reload nginx

if getent hosts "$API_DOMAIN" >/dev/null 2>&1; then
  certbot --nginx -d "$API_DOMAIN" --non-interactive --agree-tos \
    --register-unsafely-without-email --redirect || \
    echo "WARN: certbot failed — run: certbot --nginx -d $API_DOMAIN"
else
  echo "WARN: $API_DOMAIN does not resolve on server — SSL skipped"
fi

echo ""
echo "=== Bootstrap done ==="
echo "Next: deploy stack to $APP_DIR"
echo "Check: curl -s https://$API_DOMAIN/v1/actuator/health"
