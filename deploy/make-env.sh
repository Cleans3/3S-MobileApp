#!/usr/bin/env bash
# Creates .env with fresh random secrets, once. Never overwrites an existing .env (the keys encrypt data at rest).
# Usage: ./make-env.sh <domain>     e.g. ./make-env.sh 203-0-113-7.sslip.io
set -euo pipefail
cd "$(dirname "$0")"
[ -e .env ] && { echo ".env exists, leaving it alone"; exit 0; }
domain="${1:?usage: make-env.sh <domain>}"
key() { openssl rand -base64 32; }
pw() { openssl rand -base64 18 | tr -d '/+='; }
umask 077
cat > .env <<EOF
SHELFTAP_DOMAIN=$domain
SHELFTAP_DB_PASSWORD=$(pw)
SHELFTAP_JWT_KEY=$(key)
SHELFTAP_MASTER_KEY=$(key)
SHELFTAP_GATE_KEY=$(key)
SHELFTAP_DEV_LIBRARIAN_PASSWORD=$(pw)
SHELFTAP_DEV_MEMBER_PASSWORD=$(pw)
EOF
echo ".env written for $domain"
