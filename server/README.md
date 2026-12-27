# ShelfTap server

Spring Boot 4.1 (Java 21) REST API on PostgreSQL. The wire contract is [`API.md`](API.md); the product rules are `SPEC.md` §6. The security mechanisms are listed in `security/README.md`.

## Run it (dev)

All commands run from `server/`, with Docker and JDK 21 installed.

```bash
# 1. Secrets: copy the template and fill every value (each with `openssl rand -base64 32`). server/.env is gitignored.
cp .env.example .env
set -a; . ./.env; set +a

# 2. Dev TLS keystore (self-signed, SAN localhost, 127.0.0.1, 10.0.2.2; pass a LAN IP to add it)
scripts/dev-tls.sh            # writes dev-tls/shelftap-dev.p12 and dev-tls/shelftap-dev.crt (gitignored)

# 3. PostgreSQL
docker compose --env-file .env up -d

# 4. Server on https://localhost:8443 (Flyway migrates, the dev profile seeds the demo catalog and two accounts)
../gradlew :server:bootRun --args='--spring.profiles.active=dev'
curl --cacert dev-tls/shelftap-dev.crt 'https://localhost:8443/api/titles?size=2'
```

From the Android emulator the server is `https://10.0.2.2:8443`. Clients must trust `dev-tls/shelftap-dev.crt`.

## Running without Docker

On a machine that cannot run Docker, install PostgreSQL (17, or 15 and later) directly and point the server at it. Skip step 3 above and keep the other steps.

```bash
# 1. Create the role and the database `shelftap` (as the `postgres` admin account; on Windows use "SQL Shell (psql)" or psql.exe in PostgreSQL's bin folder)
psql -U postgres -c "CREATE ROLE shelftap LOGIN PASSWORD 'same-as-SHELFTAP_DB_PASSWORD';"
psql -U postgres -c "CREATE DATABASE shelftap OWNER shelftap ENCODING 'UTF8';"

# 2. Point the server at that database (in server/.env, or exported before running)
SHELFTAP_DB_URL=jdbc:postgresql://localhost:5432/shelftap
SHELFTAP_DB_USER=shelftap
SHELFTAP_DB_PASSWORD=same-as-above

# 3. Run the server as in step 4 above; Flyway creates the tables on startup
../gradlew :server:bootRun --args='--spring.profiles.active=dev'

# Look at the data
psql -U shelftap -d shelftap -c "select card_id, member_id, status, issued_at from card;"
psql -U shelftap -d shelftap -c "select at, actor_type, action, target, outcome from audit_log order by id desc limit 20;"
```

In PowerShell, set a variable with `$env:SHELFTAP_DB_URL = "jdbc:postgresql://localhost:5432/shelftap"` (the same for the others). The database must be owned by the role `shelftap`, because Flyway creates the tables and the `audit_log` trigger as that role. The server tests (`./gradlew :server:test`) still need Docker, because Testcontainers starts its own PostgreSQL for each run.

## Settings

Everything is an env var or a `shelftap.*` property (`config/ShelfTapProperties.java`). There are no defaults for secrets, and the server **refuses to start** when one is missing, not Base64, or under 32 bytes.

| Env var | What |
|---|---|
| `SHELFTAP_JWT_KEY` | HS256 key that signs access tokens |
| `SHELFTAP_MASTER_KEY` | `K_master`: derives each card's admin key (`card-spec.md` §2) |
| `SHELFTAP_GATE_KEY` | Shared secret of the gate, sent as `X-Gate-Key` |
| `SHELFTAP_SMTP_USER` | Optional. Gmail address used to send mails through `smtp.gmail.com:587` (STARTTLS required, 500 mails/day limit). Sender address is this Gmail address as `ShelfTap <SHELFTAP_SMTP_USER>`. Must be set together with `SHELFTAP_SMTP_PASSWORD` |
| `SHELFTAP_SMTP_PASSWORD` | Optional secret (.env only). Google app password for `SHELFTAP_SMTP_USER` (requires 2-Step Verification; changing the Google password revokes it). Whitespace is stripped. When both SMTP values are set, Gmail SMTP is used over Resend |
| `RESEND_API_KEY` | Optional secret (.env only). Key of the Resend fallback used when SMTP values are not both set. Without SMTP values and `RESEND_API_KEY`, a log mailer only logs recipient and subject, and in profile `dev` the body too (a demo-only convenience: codes and initial passwords are readable in the server log) |
| `SHELFTAP_MAIL_FROM` | Optional (Resend only). Sender of Resend mails, default `ShelfTap <onboarding@resend.dev>` (Resend's test sender delivers only to the Resend account owner; verify a domain to mail others). Ignored for Gmail SMTP |
| `SHELFTAP_PUBLIC_URL` | Optional. Base URL of the links in mails (the `/account/recover` recovery link), default `SHELFTAP_WEB_ORIGIN` |
| `SHELFTAP_WEB_ORIGIN` | Optional. The one origin the staff web UI is served from, for example `https://library.example`. Cookie-mode login (`X-ShelfTap-Client: web`) answers 403 without it |
| `SHELFTAP_PII_KEY` | Encrypts each member's CCCD at rest and keys its blind index (`member/PiiCipher.java`). Back it up with the database: without it no stored CCCD can be read again, and changing it needs a re-encryption migration |
| `SHELFTAP_TLS_KEYSTORE`, `SHELFTAP_TLS_KEYSTORE_PASSWORD` | PKCS12 keystore for the only listener, 8443, TLS 1.2+ |
| `SHELFTAP_DB_URL`, `SHELFTAP_DB_USER`, `SHELFTAP_DB_PASSWORD` | PostgreSQL. `SHELFTAP_DB_USER` is the owner: Flyway migrates as it |
| `SHELFTAP_DB_APP_USER`, `SHELFTAP_DB_APP_PASSWORD` | Optional locally, set by the deployment. The role the running server connects as; after each migrate the server creates or updates it and lets it change rows only (`config/AppDbRole.java`), so a SQL flaw cannot drop a table or switch off the audit trigger. Password 16+ characters. The owner needs `CREATEROLE` for this (`ALTER ROLE shelftap CREATEROLE;`). Unset, the server runs as the owner and logs a warning |
| `SHELFTAP_DEV_LIBRARIAN_PASSWORD`, `SHELFTAP_DEV_MEMBER_PASSWORD` | Profile `dev` only: demo account passwords |

Policy (`shelftap.loan.*`): `days` 14, `max-loans` 5, `max-renewals` 1, `fine-per-day-vnd` 1000, `reservation-hold` P3D. Auth (`shelftap.auth.*`): `max-failed-logins` 5 per account and address, `max-failed-logins-per-account` 50, `lockout-window` PT15M, `staff-refresh-idle` PT12H, `staff-refresh-absolute` PT24H, `staff-step-up-age` PT5M, `password-change-interval` P10D (a member changes the password at most this often). Email codes: 6 digits, 10 minutes, 5 wrong tries, 1 send a minute and 5 an hour per email and purpose (not configurable); the self-registration and recovery routes have their own per-address buckets (20 a minute). `shelftap.rate-limit.*`: one bucket per route group and IP: 20 requests per minute for member login, staff login, refresh and card challenge/auth, `gate-max-requests` 300 and `public-max-requests` 120. `shelftap.web-origin` (env `SHELFTAP_WEB_ORIGIN`): the staff web UI's origin, empty = cookie mode off. `shelftap.wallet.dev-topup-daily-cap`: 5000000 (profile dev only). `shelftap.privacy.history-retention`: P365D. `shelftap.request-log.retention`: P30D (the admin request log, `API.md`).

## Dev data (profile `dev`)

- Librarian: username `librarian`. Member: `member@shelftap.test`. Passwords are the two `SHELFTAP_DEV_*` values.
- Five sample members without cards, for the desktop search and card-issue screens: Nguyễn Văn An, Trần Thị Bình, Lê Hoàng Cường, Phạm Thu Dung and Võ Minh Đức (`an.nguyen@shelftap.test`, `binh.tran@`, `cuong.le@`, `dung.pham@`, `duc.vo@`, all `@shelftap.test`). They log in with the member password. Every dev row is created only when missing, so restarting the server adds nothing twice.
- 13 titles (Vietnamese and English) with 24 copies. Copy *n* (1 to 24) has tag ID `0000000000` + two-hex *n* + `04E0` (copy 1 is `00000000000104E0`) and barcode `SHELF-000n`. Copy 6 of "Chí Phèo" is withdrawn.

## Tests

`./gradlew :server:test` needs Docker: one PostgreSQL 17 Testcontainer serves the whole run, and keys are random per run. The card login test issues the real applet in jCardSim (in its own class loader, because jCardSim bundles an old BouncyCastle).

## Not done yet

- The rate limiters (per address for credentials, per signed-in caller for everything else) are in memory, so they hold for one server instance. Behind a proxy every client shares the proxy's IP unless the two settings commented in `application.yml` (`forward-headers-strategy: native` and `tomcat.remoteip.internal-proxies`) are set; that setup has not been tried.
