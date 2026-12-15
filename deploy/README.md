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
   - variables: `DEPLOY_HOST` (IP), `SHELFTAP_DOMAIN`, `SHELFTAP_API_PINS`, `SHELFTAP_SIGNING_CERT_SHA256`
4. Push to `main`. The `deploy` job is skipped while `DEPLOY_HOST` is empty.

## Certificate pins

The release app pins Let's Encrypt root keys, not the server's own key, so certificate renewals (new key every 60-90
days) don't lock the app out. The live chain (checked 2026-12-15) is leaf, YE1, Root YE (cross-signed by X2), ISRG
Root X2 (cross-signed by X1). OkHttp checks the chain up to the first root the phone trusts, so all three are pinned:
phones that trust X1 or X2 today, and phones that will trust Root YE once Android adds it:

```
sha256/C5+lpZ7tcVwmwQIMcRtPbsQtWLABXhQzejna0wHFr8M=   ISRG Root X1
sha256/diGVwiVYbubAI3RW4hB9xU8e/CH2GnkuvVFZE8zmgzI=   ISRG Root X2
sha256/sCkq5UWXjg+7mKu9lMhhYF5bGLsy7VI/UNW3tccdR7w=   ISRG Root YE
```

This trusts any Let's Encrypt certificate for the host, which is weaker than a leaf-key pin. That is why the
Caddyfile allows Let's Encrypt only. Caddy uses an ECDSA key, so the chain goes through Root YE; an RSA key would go through Root YR, which is not pinned.
If Let's Encrypt moves to a new root, update `SHELFTAP_API_PINS` and ship a new
APK before the switch.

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
- `SHELFTAP_WEB_ORIGIN` is set to `https://<SHELFTAP_DOMAIN>` by `compose.yml`: the staff web UI's cookie login accepts only that origin.
