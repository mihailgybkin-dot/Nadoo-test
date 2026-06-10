#!/usr/bin/env bash
# Выставляет export VITE_API_BASE_URL=http://<LAN>:8080 если не задан в infra/.env
set -euo pipefail
THIS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$THIS_DIR/.." && pwd)"
ENV_FILE="$ROOT/infra/.env"

if [[ -f "$ENV_FILE" ]]; then
  LINE="$(grep -E '^VITE_API_BASE_URL=' "$ENV_FILE" | tail -1 || true)"
  if [[ -n "$LINE" ]]; then
    VAL="${LINE#VITE_API_BASE_URL=}"
    VAL="${VAL%\"}"
    VAL="${VAL#\"}"
    VAL="${VAL%\'}"
    VAL="${VAL#\'}"
    export VITE_API_BASE_URL="$VAL"
  fi
fi

if [[ -n "${VITE_API_BASE_URL:-}" ]]; then
  echo "=== VITE_API_BASE_URL already set: $VITE_API_BASE_URL ==="
  exit 0
fi

IP=""
if command -v ipconfig >/dev/null 2>&1; then
  IP="$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null || true)"
fi
if [[ -z "$IP" ]] && command -v hostname >/dev/null; then
  IP="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
fi
if [[ -z "$IP" ]]; then
  echo "=== Could not detect LAN IP; set VITE_API_BASE_URL in infra/.env ===" >&2
  exit 0
fi
export VITE_API_BASE_URL="http://${IP}:8080"
echo "=== VITE_API_BASE_URL (LAN): $VITE_API_BASE_URL ==="
