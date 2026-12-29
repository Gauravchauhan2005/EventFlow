#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# EventFlow - Single-Command Free Cloud VM Bootstrap (Ubuntu / Debian)
# Works on Oracle Cloud Always Free (Ampere ARM 4 OCPU / 24GB RAM), AWS EC2, GCP.
# ==============================================================================

REPO_URL="${REPO_URL:-https://github.com/Gauravchauhan2005/EventFlow.git}"
APP_DIR="${APP_DIR:-$HOME/EventFlow}"
PUBLIC_PORT="${FRONTEND_DOCKER_PORT:-80}"

echo "[eventflow-vm] Checking Docker..."
if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sh
  sudo usermod -aG docker "$USER" || true
fi

if [ ! -d "$APP_DIR/.git" ]; then
  git clone "$REPO_URL" "$APP_DIR"
else
  git -C "$APP_DIR" pull --ff-only
fi

cd "$APP_DIR"
[ -f .env ] || cp .env.example .env

echo "[eventflow-vm] Building and starting all 7 containers on port ${PUBLIC_PORT}..."
FRONTEND_DOCKER_PORT="$PUBLIC_PORT" sudo -E docker compose --profile full up -d --build --wait

PUBLIC_IP="$(curl -fsSL https://checkip.amazonaws.com 2>/dev/null || echo 'YOUR_VM_PUBLIC_IP')"
echo ""
echo "[eventflow-vm] Deployment COMPLETE!"
echo "[eventflow-vm] Open: http://${PUBLIC_IP}$([ "$PUBLIC_PORT" != "80" ] && echo ":${PUBLIC_PORT}")"
