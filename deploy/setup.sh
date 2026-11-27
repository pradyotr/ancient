#!/usr/bin/env bash
# One-time setup on a fresh Ubuntu VM (Oracle Cloud Always Free, Ampere A1).
# Run as the default "ubuntu" user from this folder:  bash setup.sh
set -euo pipefail
cd "$(dirname "$0")"

# 1. Docker.
if ! command -v docker >/dev/null; then
  curl -fsSL https://get.docker.com | sudo sh
  sudo usermod -aG docker "$USER"
fi

# 2. Oracle's Ubuntu images block everything except SSH with iptables. Open 80 and 443.
if ! sudo iptables -C INPUT -p tcp --dport 443 -j ACCEPT 2>/dev/null; then
  sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80 -j ACCEPT
  sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
  sudo apt-get install -y iptables-persistent >/dev/null 2>&1 || true
  sudo netfilter-persistent save || true
fi

# 3. Settings: a random token and a free hostname from sslip.io (e.g. 140-238-1-2.sslip.io).
if [ ! -f .env ]; then
  IP=$(curl -fsS https://api.ipify.org)
  {
    echo "DOMAIN=${IP//./-}.sslip.io"
    echo "API_TOKEN=$(openssl rand -hex 24)"
    echo "OPENDOTA_API_KEY="
  } > .env
  chmod 600 .env
fi

mkdir -p data caddy
sudo docker compose pull
sudo docker compose up -d

echo
echo "Done. Enter these in the app (Settings):"
grep -E '^(DOMAIN|API_TOKEN)=' .env | sed 's/^DOMAIN=/Server:  https:\/\//; s/^API_TOKEN=/Token:   /'
