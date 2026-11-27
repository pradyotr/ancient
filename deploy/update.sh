#!/usr/bin/env bash
# Pulls the newest server image (built by GitHub Actions) and restarts it.
set -euo pipefail
cd "$(dirname "$0")"
sudo docker compose pull ancient
sudo docker compose up -d ancient
sudo docker image prune -f >/dev/null
sudo docker compose logs --tail 5 ancient
