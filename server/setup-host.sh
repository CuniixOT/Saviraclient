#!/usr/bin/env bash
# One-time setup of a fresh Debian server for the Savira backend: updates, automatic security
# updates, fail2ban, firewall (SSH, HTTP, HTTPS only) and Docker with the Compose plugin.
# Safe to run again.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

apt-get update -q
apt-get upgrade -yq
apt-get install -yq ca-certificates curl gnupg ufw fail2ban unattended-upgrades cron

# Automatic security updates.
dpkg-reconfigure -f noninteractive unattended-upgrades

# fail2ban guards SSH with Debian's default jail; Debian 12+ logs to the journal.
cat > /etc/fail2ban/jail.d/savira.local <<'EOF'
[sshd]
enabled = true
backend = systemd
maxretry = 5
bantime = 1h
EOF
systemctl enable --now fail2ban
systemctl restart fail2ban

# Firewall. SSH first, so the running session stays open.
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

# Docker from Docker's own Debian repository.
if ! command -v docker >/dev/null; then
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/debian/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  . /etc/os-release
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/debian ${VERSION_CODENAME} stable" > /etc/apt/sources.list.d/docker.list
  apt-get update -q
  apt-get install -yq docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi
systemctl enable --now docker

# Docker publishes ports past ufw; only Caddy publishes any (80, 443), so that matches the rules.
mkdir -p /opt/savira /opt/savira-backups
echo "Fertig: $(docker --version), $(docker compose version)"
