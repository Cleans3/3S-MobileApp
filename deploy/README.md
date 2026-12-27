# Deploy

One VPS runs everything with Docker Compose: PostgreSQL, the ShelfTap server and Caddy. Caddy gets the HTTPS
certificate from Let's Encrypt, forwards `/api/*` and `/actuator/health` to the server and serves the APK download
page (`site/`). A push to `main` only builds and tests. Deploying is a deliberate step: run the `CI` workflow on `main` from the Actions page, or `gh workflow run CI --ref main`; the `deploy` job in `.github/workflows/ci.yml` then deploys once the tests pass, through the `production` environment. A repository admin can add required reviewers to that environment (Settings → Environments → production), and the job then also waits for one of them to approve.

| File | What |
|---|---|
| `compose.yml` | The three services. The server listens on plain HTTP inside the private network only |
| `Dockerfile` | Server image around the jar CI builds (`./gradlew :server:bootJar`) |
| `Caddyfile` | HTTPS, routing (`/api/*`, `/staff/`), security headers, APK content type (mounted via `./caddy:/etc/caddy:ro` on the VPS and reloaded on deploy) |
| `make-env.sh` | Writes `.env` with random secrets, once; later runs (CI runs it before every deploy) only append a key a newer server needs, such as `SHELFTAP_PII_KEY` |
| `vps-setup.sh` | One-time host setup: Docker, `deploy` user, firewall (22/80/443), no SSH passwords, swap, nightly backup |
| `site/index.html` | Download page; CI fills in version, date, commit and the APK's SHA-256 |

## Demo mode

The stack runs the `dev` profile (`SHELFTAP_PROFILE` in `.env` overrides it): demo catalog, demo librarian
`librarian` and member `member@shelftap.test` with the random passwords in `.env`, and the simulated QR top-up. The top-up
confirmation is no longer public: only the member who made the order can confirm it, with a password or card-PIN session, up to
5 000 000 VND a day (`shelftap.wallet.dev-topup-daily-cap`). The server logs a WARN at every start while the dev profile is on.
Use made-up data only: reading history is sensitive personal data (Law 91/2025). For real users, switch to the
default profile, which creates no accounts and no catalog.

## First setup

1. VPS: Ubuntu 24.04, 2 GB RAM. Put your SSH key on root, then copy `vps-setup.sh` over and run
   `bash vps-setup.sh '<deploy public key>'`.
2. As `deploy`, in `/opt/shelftap`: copy `make-env.sh` and run `./make-env.sh <domain>`. Without a domain of your own,
   `<ip with dashes>.sslip.io` (for example `203-0-113-7.sslip.io`) resolves to the IP and gets a real certificate.
3. GitHub repository settings, Actions:
   - secrets: `DEPLOY_SSH_KEY` (deploy private key), `DEPLOY_KNOWN_HOSTS` (`ssh-keyscan <ip>`),
     `ANDROID_KEYSTORE_B64` (base64 of the release PKCS12), `ANDROID_KEYSTORE_PASSWORD`
   - variables: `DEPLOY_HOST` (IP), `SHELFTAP_DOMAIN`, `SHELFTAP_SIGNING_CERT_SHA256` (the API pins are in `deploy/api-pins.txt`)
4. Start the `CI` workflow on `main` (Actions page, or `gh workflow run CI --ref main`); a push alone only tests. The `deploy` job is skipped while `DEPLOY_HOST` is empty.

## Certificate pins

The release app pins the server's own key, not a CA (SEC-120). The pins live in `deploy/api-pins.txt` (public values, reviewed
with the code) and CI builds every release with them:

- the key of the live certificate. Caddy keeps it across renewals (`tls { key_type p256; reuse_private_keys }` in the
  `Caddyfile`), so a renewal every 60-90 days changes the certificate but not the pinned key;
- a backup key that has never been used, kept offline by the project owner (not on the VPS, not in the repo). Its only job is to
  let the server move to a new key without locking installed apps out.

A pin of a Let's Encrypt root, as before, trusted any Let's Encrypt certificate for the host; a pin of the server key only trusts
a certificate for that key. The cost is that the key must not be lost: it sits in the `caddy_data` volume
(`/data/caddy/certificates/acme-v02.api.letsencrypt.org-directory/<domain>/<domain>.key`).

Check the live pin: `openssl s_client -connect <domain>:443 -servername <domain> </dev/null | openssl x509 -pubkey -noout |
openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64`, or `curl --pinnedpubkey 'sha256//<pin>' https://<domain>/actuator/health`.

The volume is the compose volume `shelftap_caddy_data`. `docker compose down -v`, `docker volume rm shelftap_caddy_data` or a rebuilt VPS
destroys it, and the nightly backup (`backups/`) covers the database only, so the key has no copy on the VPS by design. Do not run `down -v`.

**Moving to the backup key** (the server key leaked, or the `caddy_data` volume is lost):

1. As `deploy` in `/opt/shelftap`, with the backup key (PEM, `openssl ecparam -name prime256v1 -genkey -noout`) copied to `backup.key` next to
   `compose.yml` for the next minutes only (delete it afterwards, `shred -u backup.key`):
   ```
   D=$(grep '^SHELFTAP_DOMAIN=' .env | cut -d= -f2)
   P=/data/caddy/certificates/acme-v02.api.letsencrypt.org-directory/$D
   docker compose stop caddy
   docker compose run --rm --no-deps --entrypoint sh caddy -c "mkdir -p $P && rm -f $P/$D.crt $P/$D.json"
   docker compose cp backup.key caddy:$P/$D.key
   docker compose up -d caddy
   ```
   Caddy, with `reuse_private_keys`, takes the key it finds there and asks Let's Encrypt for a new certificate for it (a few
   minutes; Let's Encrypt allows 5 certificates a week for the same name, so do not repeat it in a loop). Installed apps keep
   working, because they pin it. Check with the pin command above. These steps were written from Caddy's behaviour and not rehearsed on the
   live server: rehearse them on a copy before relying on them.
2. Make a new offline backup key (`openssl ecparam -name prime256v1 -genkey -noout -out <file>`), put the old backup pin first and
   the new backup's pin second in `deploy/api-pins.txt`, push and deploy, so the next APK has a fresh spare.

If both keys are gone, the apps that are installed cannot reach the server until a new APK is installed from the download page
(the page itself is not pinned, browsers do not use the app's pins).

## Release signing

The release key is a PKCS12 file kept outside the repo (alias `shelftap`). `assembleRelease` signs with it when
`SHELFTAP_KEYSTORE` and `SHELFTAP_KEYSTORE_PASSWORD` are set, and leaves the APK unsigned otherwise. Losing the key
means installed apps can't be updated, only uninstalled and installed again.

## Operations

- Logs: `docker compose logs -f server` in `/opt/shelftap`.
- Backups: `/opt/shelftap/backups/shelftap-<date>.sql.gz`, nightly at 02:30, 14 days kept. Restore:
  `gunzip -c <file> | docker compose exec -T db psql -U shelftap shelftap` into an empty database.
- Rollback: re-run the deploy job of an older successful manually started `CI` run from the Actions page (a re-run deploys that run's commit). Runs started by a push have no deploy job to re-run.
- `.env` holds the JWT, master and gate keys, the database password and the dev account passwords. `SHELFTAP_PII_KEY` encrypts the member's CCCD in the database (migration V10) and the backups hold only that ciphertext; without the key no stored CCCD can be read again, so keep `.env` with the database backup. The other keys are not data-at-rest keys. Member date of birth and phone are still in clear in PostgreSQL and in the backups (security/README.md, KNOWN LIMIT SEC-79).
- Backups are written with `umask 077` into a directory only `deploy` can open. They are not encrypted and not copied off the VPS. A VPS that ran `vps-setup.sh` before 2026-12-15 needs `chmod 700 /opt/shelftap/backups` and the new cron line by hand.
- Mail goes through Gmail SMTP (preferred, free, any recipient) or Resend. `make-env.sh` adds `SHELFTAP_SMTP_USER=` (empty), `SHELFTAP_SMTP_PASSWORD=` (empty), `RESEND_API_KEY=` (empty), `SHELFTAP_MAIL_FROM` and `SHELFTAP_PUBLIC_URL` to `.env`; fill the values and run `docker compose up -d`. For Gmail, turn on 2-Step Verification on the Google account, create an app password (Google Account → Security → App passwords), put the Gmail address in `SHELFTAP_SMTP_USER` and the 16-character app password in `SHELFTAP_SMTP_PASSWORD` (spaces are stripped). Changing the Google account password revokes the app password. Gmail sends up to 500 mails a day from the Gmail address as `ShelfTap <SHELFTAP_SMTP_USER>` (`SHELFTAP_MAIL_FROM` is Resend-only). Secrets (`SHELFTAP_SMTP_PASSWORD`, `RESEND_API_KEY`) stay in `.env` only (never in the repository, CI or the compose file). If both SMTP values are set, Gmail SMTP is used; else if `RESEND_API_KEY` is set, Resend is used (its test sender `onboarding@resend.dev` delivers only to the Resend account owner until a domain is verified). Without SMTP values and `RESEND_API_KEY` the server only logs mails, and the `dev` profile logs the body too, so a demo can read a verification code from `docker compose logs server` (a demo-only weakness, `security/README.md`). `SHELFTAP_PUBLIC_URL` (default `https://<SHELFTAP_DOMAIN>`) is the base of the link in the password-changed mail; the Caddyfile routes `/account/*` to the server, which serves the recovery page.
- `SHELFTAP_WEB_ORIGIN` is set to `https://<SHELFTAP_DOMAIN>` by `compose.yml`: the staff web UI's cookie login accepts only that origin.
