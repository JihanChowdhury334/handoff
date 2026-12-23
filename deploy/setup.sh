#!/usr/bin/env bash
# Turns a new Ubuntu server with 2 GB of memory into a running Handoff on port 80.
# Safe to run again: it updates to the latest main branch and restarts what changed.
set -euxo pipefail
exec > >(tee -a /var/log/handoff-setup.log) 2>&1

# Building needs more memory than running does.
if [[ ! -f /swapfile ]]; then
  fallocate -l 4G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile
  swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y docker.io docker-buildx docker-compose-v2 git

# Without a limit, container logs would slowly fill the disk.
if [[ ! -f /etc/docker/daemon.json ]]; then
  echo '{"log-driver": "json-file", "log-opts": {"max-size": "10m", "max-file": "3"}}' > /etc/docker/daemon.json
  systemctl restart docker
fi

if [[ -d /opt/handoff ]]; then
  git -C /opt/handoff pull --ff-only
else
  git clone --depth 1 https://github.com/JihanChowdhury334/handoff.git /opt/handoff
fi
cd /opt/handoff
echo 'WEB_PORT=80' > .env

# One at a time, to keep memory use down. app-2 uses the same image as app-1.
for service in app-1 sim web; do
  docker compose build "$service"
done
docker compose up -d --no-build --remove-orphans
docker image prune -f
echo 'Handoff is running.'
