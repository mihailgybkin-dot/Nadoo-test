#!/usr/bin/env bash
# Лендинг nadoo.ru + PHP email-релей на VPS (когда DNS nadoo.ru → VPS).
set -euo pipefail

LANDING_DIR="${LANDING_DIR:-/var/www/nadoo/landing}"
DOMAIN="${DOMAIN:-nadoo.ru}"
RELAY_SECRET="${RELAY_SECRET:?RELAY_SECRET required}"

echo "=== Setup nadoo.ru landing on VPS ==="

export DEBIAN_FRONTEND=noninteractive
apt-get install -y -qq php-fpm php-cli php-mbstring

PHP_SOCK="$(find /run/php -maxdepth 1 -name 'php*-fpm.sock' 2>/dev/null | head -1 || true)"
if [[ -z "$PHP_SOCK" ]]; then
  echo "ERROR: php-fpm socket not found"
  exit 1
fi
echo "PHP-FPM socket: $PHP_SOCK"

mkdir -p "$LANDING_DIR/api"
unzip -o /root/nadoo-landing.zip -d "$LANDING_DIR" || test $? -le 1

# Если архив содержит вложенную папку — поднять файлы на уровень landing
if [[ -f "$LANDING_DIR/landing/index.html" ]]; then
  shopt -s dotglob
  mv "$LANDING_DIR/landing/"* "$LANDING_DIR/"
  rmdir "$LANDING_DIR/landing" 2>/dev/null || true
fi

cat > "$LANDING_DIR/api/email-config.php" <<EOF
<?php
return [
    'secret' => '${RELAY_SECRET}',
    'from' => 'noreply@nadoo.ru',
    'from_name' => 'Nadoo',
];
EOF

chown -R www-data:www-data "$LANDING_DIR"
find "$LANDING_DIR" -type d -exec chmod 755 {} \;
find "$LANDING_DIR" -type f -exec chmod 644 {} \;

if [[ -f /root/nadoo.ru.conf ]]; then
  sed "s|unix:/run/php/php-fpm.sock|unix:${PHP_SOCK}|g" /root/nadoo.ru.http.conf \
    > /etc/nginx/sites-available/nadoo.ru
  ln -sf /etc/nginx/sites-available/nadoo.ru /etc/nginx/sites-enabled/nadoo.ru
  nginx -t
  systemctl reload nginx
fi

if ! [[ -f "/etc/letsencrypt/live/${DOMAIN}/fullchain.pem" ]]; then
  certbot --nginx -d "$DOMAIN" -d "www.${DOMAIN}" --non-interactive --agree-tos \
    --register-unsafely-without-email --redirect || \
    echo "WARN: certbot for $DOMAIN failed — check DNS points to this server"
fi

if [[ -f /root/nadoo.ru.conf ]] && [[ -f "/etc/letsencrypt/live/${DOMAIN}/fullchain.pem" ]]; then
  sed "s|unix:/run/php/php-fpm.sock|unix:${PHP_SOCK}|g" /root/nadoo.ru.conf \
    > /etc/nginx/sites-available/nadoo.ru
  nginx -t
  systemctl reload nginx
fi

systemctl reload nginx
echo "=== Landing deployed ==="
curl -sf "http://127.0.0.1/" -H "Host: ${DOMAIN}" -o /dev/null && echo "HTTP landing OK" || echo "WARN: HTTP check failed"
curl -sf "http://127.0.0.1/api/send-verification-email.php" -H "Host: ${DOMAIN}" | head -c 120 || true
echo ""
