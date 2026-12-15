#!/usr/bin/env bash
# One-time setup of a fresh Ubuntu 24.04 VPS for ShelfTap. Run as root, after your own SSH key works for root:
#   bash vps-setup.sh '<deploy user public key>'
# Installs Docker, makes the "deploy" user CI logs in as, opens only 22/80/443, turns off SSH passwords,
# adds 2 GB swap and a nightly database backup.
set -euo pipefail
pub="${1:?usage: vps-setup.sh '<deploy public key>'}"

export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -y -q docker.io docker-compose-v2 ufw openssl
systemctl enable --now docker

id deploy >/dev/null 2>&1 || useradd -m -s /bin/bash -G docker deploy
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
touch /home/deploy/.ssh/authorized_keys
grep -qxF "$pub" /home/deploy/.ssh/authorized_keys || echo "$pub" >> /home/deploy/.ssh/authorized_keys
chown deploy:deploy /home/deploy/.ssh/authorized_keys && chmod 600 /home/deploy/.ssh/authorized_keys
install -d -o deploy -g deploy /opt/shelftap /opt/shelftap/backups /opt/shelftap/site /opt/shelftap/site/download
chmod 700 /opt/shelftap/backups # dumps hold member data (CCCD, phone): deploy only

ufw allow OpenSSH && ufw allow 80/tcp && ufw allow 443/tcp && ufw allow 443/udp && ufw --force enable

printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin prohibit-password\n' > /etc/ssh/sshd_config.d/10-shelftap.conf
sshd -t && systemctl reload ssh

if ! swapon --show | grep -q .; then
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

cat > /etc/cron.d/shelftap-backup <<'EOF'
# Nightly database dump, 14 days kept, readable by deploy only (umask 077). Not encrypted and not off-site: see security/README.md.
30 2 * * * deploy cd /opt/shelftap && umask 077 && docker compose exec -T db pg_dump -U shelftap shelftap | gzip > backups/shelftap-$(date +\%F).sql.gz && find backups -name '*.sql.gz' -mtime +14 -delete
EOF
echo "vps-setup done"
