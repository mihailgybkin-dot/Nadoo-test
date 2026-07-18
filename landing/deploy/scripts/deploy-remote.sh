#!/usr/bin/env bash
set -euo pipefail
APP_DIR=/opt/nadoo
rm -rf "$APP_DIR/infra" "$APP_DIR/backend"
mkdir -p "$APP_DIR"
unzip -o /root/nadoo-stack.zip -d "$APP_DIR"
unzip_status=$?
if [ "$unzip_status" -gt 1 ]; then
  echo "unzip failed with status $unzip_status"
  exit "$unzip_status"
fi
rm -f /root/nadoo-stack.zip
cd "$APP_DIR/infra"
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build postgres backend
echo 'Waiting for backend health (up to 15 min)...'
for i in $(seq 1 90); do
  if curl -sf http://127.0.0.1:8080/v1/actuator/health 2>/dev/null | grep -q UP; then
    echo 'Backend UP:'
    curl -s http://127.0.0.1:8080/v1/actuator/health
    exit 0
  fi
  sleep 10
done
docker compose -f docker-compose.yml -f docker-compose.prod.yml logs --tail 50 backend
exit 1
