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
  # Added with Gmail SMTP mail: the app password is a secret from Google that only a person can supply, so both are added empty.
  grep -q '^SHELFTAP_SMTP_USER=' .env || { echo "SHELFTAP_SMTP_USER=" >> .env; echo "added empty SHELFTAP_SMTP_USER to .env: set the Gmail address to send real mail"; }
  grep -q '^SHELFTAP_SMTP_PASSWORD=' .env || { echo "SHELFTAP_SMTP_PASSWORD=" >> .env; echo "added empty SHELFTAP_SMTP_PASSWORD to .env: paste the Google app password to send real mail"; }
  # Added with the email features: Resend settings. The key is a secret from resend.com that only a person can supply, so it is added empty.
  grep -q '^RESEND_API_KEY=' .env || { echo "RESEND_API_KEY=" >> .env; echo "added empty RESEND_API_KEY to .env: paste the key from resend.com to send real mail"; }
  grep -q '^SHELFTAP_MAIL_FROM=' .env || echo 'SHELFTAP_MAIL_FROM="ShelfTap <onboarding@resend.dev>"' >> .env
  grep -q '^SHELFTAP_PUBLIC_URL=' .env || echo "SHELFTAP_PUBLIC_URL=https://$(grep '^SHELFTAP_DOMAIN=' .env | cut -d= -f2)" >> .env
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
# Mail through Gmail SMTP (preferred, free, any recipient) or Resend. SHELFTAP_SMTP_PASSWORD is a Google app password (2-Step Verification required; changing the Google password revokes it).
# Without SMTP values and RESEND_API_KEY, mails are only logged (demo: codes show in docker logs).
SHELFTAP_SMTP_USER=
SHELFTAP_SMTP_PASSWORD=
RESEND_API_KEY=
SHELFTAP_MAIL_FROM="ShelfTap <onboarding@resend.dev>"
SHELFTAP_PUBLIC_URL=https://$domain
EOF
echo ".env written for $domain"
