#!/usr/bin/env bash
# Сборка и открытие Xcode на macOS. На Windows установить на iPhone нельзя (нужны Xcode + подпись).
set -euo pipefail
THIS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$THIS_DIR/.." && pwd)"
cd "$ROOT"

echo "=== npm install (root) ==="
npm install

echo "=== VITE_API_BASE_URL ==="
# shellcheck source=/dev/null
source "$THIS_DIR/ensure-capacitor-api-url.sh"

echo "=== web build ==="
npm run web:build

echo "=== cap sync ios ==="
npx cap sync ios

cd "$ROOT/ios/App"
echo "=== pod install ==="
pod install

echo "Откройте workspace в Xcode, выберите физический iPhone, Product → Run."
open App.xcworkspace
