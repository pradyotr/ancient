#!/usr/bin/env bash
# One-time setup on a fresh Ubuntu VM (Oracle Cloud Ampere A1 or Google Cloud e2-micro).
# Run as the default "ubuntu" user from this folder:  bash setup.sh
set -euo pipefail
cd "$(dirname "$0")"

# 1. Docker.
if ! command -v docker >/dev/null; then
  curl -fsSL https://get.docker.com | sudo sh
  sudo usermod -aG docker "$USER"
fi

# 2. Oracle's Ubuntu images block everything except SSH with iptables. Open 80 and 443.
#    Other clouds (Google Cloud) use an external firewall and have no such rules; skip there.
if sudo iptables -S INPUT 2>/dev/null | grep -q -- '-j REJECT' &&
   ! sudo iptables -C INPUT -p tcp --dport 443 -j ACCEPT 2>/dev/null; then
  sudo iptables -I INPUT 1 -m state --state NEW -p tcp --dport 80 -j ACCEPT
  sudo iptables -I INPUT 1 -m state --state NEW -p tcp --dport 443 -j ACCEPT
  sudo apt-get install -y iptables-persistent >/dev/null 2>&1 || true
  sudo netfilter-persistent save || true
fi

# 2b. Small VMs (Google Cloud e2-micro has 1 GB): add 2 GB swap so replay parsing can't run out of memory.
MEM_MB=$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)
if [ "$MEM_MB" -lt 2048 ] && ! swapon --show | grep -q /swapfile; then
  sudo fallocate -l 2G /swapfile
  sudo chmod 600 /swapfile
  sudo mkswap /swapfile >/dev/null
  sudo swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab >/dev/null
fi

# 3. Settings: a random token and a free hostname from sslip.io (e.g. 140-238-1-2.sslip.io).
if [ ! -f .env ]; then
  IP=$(curl -fsS https://api.ipify.org)
  {
    echo "DOMAIN=${IP//./-}.sslip.io"
    echo "API_TOKEN=$(openssl rand -hex 24)"
    echo "OPENDOTA_API_KEY="
    # One replay at a time on small VMs.
    if [ "$MEM_MB" -lt 2048 ]; then echo "REPLAY_WORKERS=1"; fi
  } > .env
  chmod 600 .env
fi

mkdir -p data caddy
sudo docker compose pull
sudo docker compose up -d

echo
echo "Done. Enter these in the app (Settings):"
grep -E '^(DOMAIN|API_TOKEN)=' .env | sed 's/^DOMAIN=/Server:  https:\/\//; s/^API_TOKEN=/Token:   /'
