#!/usr/bin/env bash
# Запуск на сервере из каталога infra/ (после git pull):
#   chmod +x rebuild-stack.sh && ./rebuild-stack.sh
#
# Backend в этом репозитории — Maven (не Gradle). Нужен Gradle — замените шаг «mvn» ниже.
set -euo pipefail

INFRA="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${INFRA}/.." && pwd)"
FRONTEND="${ROOT}/frontend"
BACKEND="${ROOT}/backend"

echo "==> npm install (frontend)"
cd "${FRONTEND}"
npm install

echo "==> Сборка backend (в репозитории — Maven; для Gradle см. комментарий в скрипте)"
cd "${BACKEND}"
mvn -B package -DskipTests
# Gradle вместо Maven (если перенесёте проект на Gradle):
# cd "${BACKEND}" && ./gradlew install --no-daemon

echo "==> docker compose: build frontend + backend"
cd "${INFRA}"
docker compose build frontend backend

echo "==> docker compose: перезапуск стека"
docker compose up -d

echo "Готово. UI: http://localhost:3000 (на машине, где запущен compose)."
