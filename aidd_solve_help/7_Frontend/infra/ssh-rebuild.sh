#!/usr/bin/env bash
# Локальный запуск: подключиться по SSH и выполнить пересборку на удалённой машине.
#
# Перед первым запуском скопируйте на сервер каталог репозитория (или сделайте git pull там).
#
# Примеры:
#   export SSH_HOST=user@example.com
#   export REMOTE_INFRA=/opt/aidd_solve_help/7_Frontend/infra
#   ./ssh-rebuild.sh
#
# Одной строкой:
#   SSH_HOST=user@host REMOTE_INFRA=/path/to/7_Frontend/infra ./ssh-rebuild.sh
#
set -euo pipefail

SSH_HOST="${SSH_HOST:?Укажите SSH_HOST, например: export SSH_HOST=user@server}"
REMOTE_INFRA="${REMOTE_INFRA:?Укажите REMOTE_INFRA — абсолютный путь к каталогу infra на сервере}"

ssh -t "${SSH_HOST}" "cd '${REMOTE_INFRA}' && chmod +x rebuild-stack.sh 2>/dev/null; bash ./rebuild-stack.sh"
