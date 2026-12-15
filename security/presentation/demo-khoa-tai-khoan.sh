#!/usr/bin/env bash
# Demo kẻ tấn công số 1 trên server demo: sáu lần đăng nhập sai vào cùng một email.
# Lần 1 đến 5 trả 401 INVALID_CREDENTIALS, lần 6 trả 423 ACCOUNT_LOCKED (SEC-04; SEC-02: email không tồn tại cũng bị khoá như email có thật).
# Email mặc định là email bịa, mới cho mỗi lần chạy, nên không khoá tài khoản của ai. Chạy: bash demo-khoa-tai-khoan.sh [email]
set -u
HOST=${SHELFTAP_DEMO_HOST:-https://103-188-242-182.sslip.io}
EMAIL=${1:-ke-doan-mat-khau-$(date +%H%M%S)@shelftap.test}
BODY_FILE=$(mktemp)
trap 'rm -f "$BODY_FILE"' EXIT
echo "Máy chủ: $HOST"
echo "Email:   $EMAIL"
for i in 1 2 3 4 5 6; do
  code=$(curl -s -o "$BODY_FILE" -w '%{http_code}' -H 'Content-Type: application/json' \
    --data "{\"email\":\"$EMAIL\",\"password\":\"doan-thu-lan-$i\",\"deviceId\":\"7b1c6a0e-3f52-4a8e-9d1b-2c4e5f6a7b8c\"}" \
    "$HOST/api/auth/login")
  echo "Lần $i: HTTP $code $(grep -o '"code":"[A-Z_]*"' "$BODY_FILE")"
done
