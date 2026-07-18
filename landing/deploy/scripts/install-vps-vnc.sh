#!/usr/bin/env bash
# Полная установка Nadoo API на VPS — вставьте в консоль VDSina (VNC → Access → VNC).
# После выполнения: https://api.nadoo.ru/v1/actuator/health
set -euo pipefail

API_DOMAIN="${API_DOMAIN:-api.nadoo.ru}"
APP_DIR="${APP_DIR:-/opt/nadoo}"
REPO_URL="${REPO_URL:-https://gitlab.com/mihailgybkin/nadoo.git}"
BRANCH="${BRANCH:-main}"

echo "=== Nadoo VPS install (VNC) ==="

export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get upgrade -y -qq
apt-get install -y -qq curl git ufw nginx certbot python3-certbot-nginx unzip openssh-server

systemctl enable ssh
systemctl start ssh
ufw --force reset || true
ufw default deny incoming
ufw default allow outgoing
ufw allow 22/tcp
ufw allow 80/tcp
ufw allow 443/tcp
echo "y" | ufw enable || ufw --force enable

if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sh
fi
systemctl enable docker
systemctl start docker

mkdir -p "$APP_DIR"
if [[ ! -d "$APP_DIR/.git" ]]; then
  if [[ -n "${GITLAB_TOKEN:-}" ]]; then
    git clone -b "$BRANCH" "https://oauth2:${GITLAB_TOKEN}@gitlab.com/mihailgybkin/nadoo.git" "$APP_DIR"
  else
    echo "WARN: GITLAB_TOKEN not set — clone manually or upload stack zip to $APP_DIR"
    echo "  export GITLAB_TOKEN=... && curl -fsSL .../install-vps-vnc.sh | bash"
  fi
fi

INFRA="$APP_DIR/aidd_solve_help/7_Frontend/infra"
if [[ ! -d "$INFRA" ]]; then
  echo "ERROR: $INFRA missing — upload project or set GITLAB_TOKEN and re-run"
  exit 1
fi

if [[ ! -f "$INFRA/.env" ]]; then
  JWT=$(openssl rand -base64 48 | tr -d '\n')
  DB=$(openssl rand -base64 24 | tr -d '\n/=+' | head -c 24)
  cat > "$INFRA/.env" << EOF
SPRING_PROFILES_ACTIVE=prod
JWT_SECRET=${JWT}
POSTGRES_USER=platform
POSTGRES_PASSWORD=${DB}
POSTGRES_DB=platform
SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/platform
SPRING_DATASOURCE_USERNAME=platform
SPRING_DATASOURCE_PASSWORD=${DB}
FRONTEND_URL=https://nadoo.ru
BASE_URL=https://${API_DOMAIN}
CORS_ORIGINS=https://nadoo.ru,https://www.nadoo.ru,https://app.nadoo.ru,capacitor://localhost,ionic://localhost
GOOGLE_CLIENT_ID=disabled
GOOGLE_CLIENT_SECRET=disabled
TWO_GIS_API_KEY=85df4b5c-4aa6-413d-ac70-64c2fb36b776
VITE_API_BASE_URL=https://${API_DOMAIN}
EOF
  chmod 600 "$INFRA/.env"
fi

cat > /etc/nginx/sites-available/api.nadoo.ru << 'NGINX'
upstream nadoo_api {
    server 127.0.0.1:8080;
    keepalive 8;
}
server {
    listen 80;
    listen [::]:80;
    server_name api.nadoo.ru;
    client_max_body_size 64m;
    location / {
        proxy_pass http://nadoo_api;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 300s;
    }
}
NGINX

rm -f /etc/nginx/sites-enabled/default
ln -sf /etc/nginx/sites-available/api.nadoo.ru /etc/nginx/sites-enabled/
nginx -t && systemctl reload nginx

cd "$INFRA"
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build postgres backend

certbot --nginx -d "$API_DOMAIN" --non-interactive --agree-tos \
  --register-unsafely-without-email --redirect || true

echo "Waiting for backend..."
for i in $(seq 1 90); do
  if curl -sf http://127.0.0.1:8080/v1/actuator/health 2>/dev/null | grep -q UP; then
    curl -s http://127.0.0.1:8080/v1/actuator/health
    echo ""
    echo "=== Done: https://${API_DOMAIN}/v1/actuator/health ==="
    exit 0
  fi
  sleep 10
done
docker compose -f docker-compose.yml -f docker-compose.prod.yml logs --tail 50 backend
exit 1
