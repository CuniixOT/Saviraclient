#!/usr/bin/env bash
# Uploads the backend to the server and (re)starts it: bash scripts/deploy-server.sh [user@host]
# The first run creates /opt/savira/server/.env with a random database password; later runs keep
# it. Needs SSH access with a key (default ~/.ssh/savira_server).
set -euo pipefail
cd "$(dirname "$0")/.."
TARGET="${1:-root@45.93.250.147}"
KEY="${SAVIRA_SSH_KEY:-$HOME/.ssh/savira_server}"
SSH=(ssh -i "$KEY" -o BatchMode=yes "$TARGET")

tar czf - --exclude=node_modules --exclude=.env server/package.json server/package-lock.json server/src \
  server/Dockerfile server/docker-compose.yml server/Caddyfile server/.env.example server/backup.sh electron/season.cjs \
  | "${SSH[@]}" 'mkdir -p /opt/savira && tar xzf - -C /opt/savira'

"${SSH[@]}" bash -s <<'REMOTE'
set -euo pipefail
cd /opt/savira/server
if [ ! -f .env ]; then
  sed "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=$(openssl rand -hex 24)/" .env.example > .env
  chmod 600 .env
fi
chmod +x backup.sh
{ crontab -l 2>/dev/null | grep -v savira/server/backup.sh || true; echo '30 3 * * * /opt/savira/server/backup.sh >/dev/null 2>&1'; } | crontab -
docker compose up -d --build --remove-orphans
docker image prune -f >/dev/null
docker compose ps
REMOTE
