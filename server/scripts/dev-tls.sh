#!/usr/bin/env bash
# Makes a local dev CA (dev-tls/shelftap-dev.crt, accepted by Android 14 as a user CA) and signs the dev server TLS
# keystore (dev-tls/shelftap-dev.p12) for https://localhost:8443 and the Android emulator (10.0.2.2).
# Usage: SHELFTAP_TLS_KEYSTORE_PASSWORD=... scripts/dev-tls.sh [extra-LAN-IP]
# Output goes to server/dev-tls/ (gitignored): shelftap-dev.p12 for the server, shelftap-dev.crt for clients to trust.
set -euo pipefail

: "${SHELFTAP_TLS_KEYSTORE_PASSWORD:?set SHELFTAP_TLS_KEYSTORE_PASSWORD first (see .env.example)}"
cd "$(dirname "$0")/.."

san="dns:localhost,ip:127.0.0.1,ip:10.0.2.2"
if [ -n "${1:-}" ]; then
  san="$san,ip:$1"
fi

mkdir -p dev-tls
rm -f dev-tls/shelftap-dev.p12 dev-tls/shelftap-dev.crt dev-tls/ca.p12 dev-tls/server.csr dev-tls/server.crt dev-tls/chain.pem

# 1. Local dev CA so Android 14 accepts shelftap-dev.crt as a User CA (BasicConstraints CA:TRUE, keyCertSign).
keytool -genkeypair -alias shelftap-dev-ca -keyalg RSA -keysize 2048 -sigalg SHA256withRSA -validity 3650 \
  -storetype PKCS12 -keystore dev-tls/ca.p12 -storepass:env SHELFTAP_TLS_KEYSTORE_PASSWORD \
  -dname "CN=ShelfTap Dev CA, O=ShelfTap dev" \
  -ext "BasicConstraints:critical=ca:true" \
  -ext "KeyUsage:critical=keyCertSign,cRLSign"

keytool -exportcert -rfc -alias shelftap-dev-ca -keystore dev-tls/ca.p12 \
  -storepass:env SHELFTAP_TLS_KEYSTORE_PASSWORD -file dev-tls/shelftap-dev.crt

# 2. Server leaf key + CSR, signed by the dev CA, imported as full chain [leaf, CA] into shelftap-dev.p12.
keytool -genkeypair -alias shelftap-dev -keyalg RSA -keysize 2048 -sigalg SHA256withRSA -validity 365 \
  -storetype PKCS12 -keystore dev-tls/shelftap-dev.p12 -storepass:env SHELFTAP_TLS_KEYSTORE_PASSWORD \
  -dname "CN=localhost, O=ShelfTap dev"

keytool -certreq -alias shelftap-dev -keystore dev-tls/shelftap-dev.p12 \
  -storepass:env SHELFTAP_TLS_KEYSTORE_PASSWORD -file dev-tls/server.csr

keytool -gencert -rfc -alias shelftap-dev-ca -keystore dev-tls/ca.p12 \
  -storepass:env SHELFTAP_TLS_KEYSTORE_PASSWORD -infile dev-tls/server.csr -outfile dev-tls/server.crt \
  -validity 365 \
  -ext "BasicConstraints:critical=ca:false" \
  -ext "KeyUsage:critical=digitalSignature,keyEncipherment" \
  -ext "ExtendedKeyUsage=serverAuth" \
  -ext "SubjectAlternativeName=$san"

cat dev-tls/server.crt dev-tls/shelftap-dev.crt > dev-tls/chain.pem
keytool -importcert -noprompt -alias shelftap-dev -keystore dev-tls/shelftap-dev.p12 \
  -storepass:env SHELFTAP_TLS_KEYSTORE_PASSWORD -file dev-tls/chain.pem

rm -f dev-tls/ca.p12 dev-tls/server.csr dev-tls/server.crt dev-tls/chain.pem

echo "keystore: dev-tls/shelftap-dev.p12   CA certificate to trust: dev-tls/shelftap-dev.crt   SAN: $san"
