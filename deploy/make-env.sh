#!/usr/bin/env bash
# Creates .env with fresh random secrets, once. Never changes or removes a value already in .env (the keys encrypt data at rest):
# on an existing .env it only appends a key that a newer server needs and the file lacks. CI runs it before each deploy.
# Usage: ./make-env.sh <domain>     e.g. ./make-env.sh 203-0-113-7.sslip.io  (the domain is needed only when .env is created)
set -euo pipefail
cd "$(dirname "$0")"
key() { openssl rand -base64 32; }
pw() { openssl rand -base64 18 | tr -d '/+='; }
apppw() { openssl rand -hex 24; }
umask 077
if [ -e .env ]; then
  # Added after the first deployments: SHELFTAP_PII_KEY (CCCD at rest, migration V10; back up .env with the database) and
  # SHELFTAP_DB_APP_PASSWORD (the server's rows-only database role, config/AppDbRole.java).
  grep -q '^SHELFTAP_PII_KEY=.' .env || { echo "SHELFTAP_PII_KEY=$(key)" >> .env; echo "added SHELFTAP_PII_KEY to .env"; }
  grep -q '^SHELFTAP_DB_APP_PASSWORD=.' .env || { echo "SHELFTAP_DB_APP_PASSWORD=$(apppw)" >> .env; echo "added SHELFTAP_DB_APP_PASSWORD to .env"; }
  echo ".env exists, existing values left alone"
  exit 0
fi
domain="${1:?usage: make-env.sh <domain>}"
cat > .env <<EOF
SHELFTAP_DOMAIN=$domain
SHELFTAP_DB_PASSWORD=$(pw)
SHELFTAP_DB_APP_PASSWORD=$(apppw)
SHELFTAP_JWT_KEY=$(key)
SHELFTAP_MASTER_KEY=$(key)
SHELFTAP_GATE_KEY=$(key)
SHELFTAP_PII_KEY=$(key)
SHELFTAP_DEV_LIBRARIAN_PASSWORD=$(pw)
SHELFTAP_DEV_MEMBER_PASSWORD=$(pw)
EOF
echo ".env written for $domain"
