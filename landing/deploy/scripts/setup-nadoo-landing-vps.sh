#!/usr/bin/env bash
# Лендинг nadoo.ru + PHP email-релей на VPS (когда DNS nadoo.ru → VPS).
set -euo pipefail

LANDING_DIR="${LANDING_DIR:-/var/www/nadoo/landing}"
DOMAIN="${DOMAIN:-nadoo.ru}"
RELAY_SECRET="${RELAY_SECRET:?RELAY_SECRET required}"
SMTP_HOST="${SMTP_HOST:-}"
SMTP_PORT="${SMTP_PORT:-587}"
SMTP_USER="${SMTP_USER:-}"
SMTP_PASSWORD="${SMTP_PASSWORD:-}"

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

# Escape single quotes for PHP single-quoted string
php_escape() { printf "%s" "$1" | sed "s/'/'\\\\''/g"; }
export RELAY_SECRET SMTP_HOST SMTP_PORT SMTP_USER SMTP_PASSWORD
php -r '
$cfg = [
  "secret" => getenv("RELAY_SECRET") ?: "",
  "from" => "noreply@nadoo.ru",
  "from_name" => "Nadoo",
  "smtp_host" => getenv("SMTP_HOST") ?: "",
  "smtp_port" => (int)(getenv("SMTP_PORT") ?: 587),
  "smtp_user" => getenv("SMTP_USER") ?: "",
  "smtp_password" => getenv("SMTP_PASSWORD") ?: "",
];
$path = getenv("LANDING_DIR") ?: "/var/www/nadoo/landing";
$path .= "/api/email-config.php";
file_put_contents($path, "<?php\nreturn " . var_export($cfg, true) . ";\n");
'

chown -R www-data:www-data "$LANDING_DIR"
find "$LANDING_DIR" -type d -exec chmod 755 {} \;
find "$LANDING_DIR" -type f -exec chmod 644 {} \;

# nginx snippets and rate-limit zone: required by the nadoo.ru / api.nadoo.ru / app.nadoo.ru site configs (nginx -t fails without them)
mkdir -p /etc/nginx/snippets /etc/nginx/conf.d
for f in nadoo-sec-headers.conf nadoo-hsts.conf nadoo-app-headers.conf nadoo-csp-report-only.conf; do
  if [[ -f "/root/$f" ]]; then
    cp "/root/$f" "/etc/nginx/snippets/$f"
  fi
done
if [[ -f /root/nadoo-limits.conf ]]; then
  cp /root/nadoo-limits.conf /etc/nginx/conf.d/nadoo-limits.conf
fi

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
