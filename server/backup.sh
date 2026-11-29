#!/usr/bin/env bash
# Nightly database dump (cron, see deploy-server.sh). Keeps 14 days in /opt/savira-backups.
# Copy these files off the server now and then: a backup on the same machine does not survive it.
set -euo pipefail
cd /opt/savira/server
file="/opt/savira-backups/savira-$(date +%F).sql.gz"
docker compose exec -T db pg_dump -U savira -d savira | gzip > "$file.tmp"
mv "$file.tmp" "$file"
find /opt/savira-backups -name 'savira-*.sql.gz' -mtime +14 -delete
