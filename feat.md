# ShelfTap — Feature Demo & Verification Guide

Black-box feature inventory and local demo-stack runbook for **ShelfTap** (Java Card smart library card, Spring Boot + PostgreSQL API, JavaFX desktop librarian desk & ATM-style kiosk, React staff web portal `/staff/`, and Android member app). Every step below is written for a tester running the system without reading source code.

> **Language note:** Desktop, Staff Web (`/staff/`), and Android UI labels are in Vietnamese (with English `values-en` fallback on Android). API error codes are uppercase ASCII (`problem+json` `code` field).

---

## Demo environment

### Ports & services

| Service | Address / Port | Notes |
|---|---|---|
| PostgreSQL 17 (Docker) | `127.0.0.1:5432` | Container `shelftap-db-1`, DB `shelftap`, user `shelftap` |
| ShelfTap Server (Spring Boot, `dev` profile) | `https://localhost:8443` | TLS 1.2/1.3 only (no plain HTTP); Android emulator reaches it at `https://10.0.2.2:8443` |
| Staff Web UI (Vite dev server) | `http://localhost:5173/staff/` | Proxies `/api/*` to `https://localhost:8443` |
| Desktop App (JavaFX: `desk` & `kiosk`) | GUI window | Talks to `https://localhost:8443` using `server/dev-tls/shelftap-dev.crt` + jCardSim (`SHELFTAP_CARD=sim`) |
| Android Emulator (`test34`) | `emulator-5554` (gRPC `127.0.0.1:8554`) | Talks to `https://10.0.2.2:8443/` |

### Prerequisites

- JDK 21, Docker + Docker Compose v2, Node.js + npm, `openssl`, `curl`, `jq`
- Android SDK at `ANDROID_HOME=/home/cleanse/Android/Sdk` with AVD `test34`

### 1. Local full stack from a clean checkout

Run all commands from the repository root unless noted otherwise.

#### Step 1 — Create dev secrets (`server/.env`) and dev TLS certificate

`server/.env` and `server/dev-tls/` are gitignored. Never commit real secrets.

```bash
cat > server/.env <<EOF
SHELFTAP_DB_PASSWORD=$(openssl rand -base64 24 | tr -d '/+=')
SHELFTAP_JWT_KEY=$(openssl rand -base64 32)
SHELFTAP_MASTER_KEY=$(openssl rand -base64 32)
SHELFTAP_GATE_KEY=$(openssl rand -base64 32)
SHELFTAP_PII_KEY=$(openssl rand -base64 32)
SHELFTAP_TLS_KEYSTORE_PASSWORD=$(openssl rand -base64 24 | tr -d '/+=')
SHELFTAP_DEV_LIBRARIAN_PASSWORD=shelftap-dev-librarian-2026
SHELFTAP_DEV_MEMBER_PASSWORD=shelftap-dev-member-2026
SHELFTAP_WEB_ORIGIN=http://localhost:5173
EOF
chmod 600 server/.env

(set -a; . server/.env; set +a; bash server/scripts/dev-tls.sh)
```

Expected output: `server/dev-tls/shelftap-dev.crt` (dev Root CA with `BasicConstraints:critical=ca:true`, `KeyUsage:critical=keyCertSign,cRLSign`, `CN=ShelfTap Dev CA`) and `server/dev-tls/shelftap-dev.p12` (2-cert chain `[leaf, CA]`, leaf `CN=localhost` with `KeyUsage:critical=digitalSignature,keyEncipherment`, `ExtendedKeyUsage=serverAuth`, and SAN `dns:localhost,ip:127.0.0.1,ip:10.0.2.2`).

#### Step 2 — Start PostgreSQL and the ShelfTap server (`dev` profile)

```bash
docker compose --env-file server/.env -f server/compose.yaml up -d --wait
```

In a dedicated terminal (keep running):

```bash
set -a; . server/.env; set +a
./gradlew :server:bootRun --args='--spring.profiles.active=dev'
```

Verify the server is healthy and seeded:

```bash
curl -s --cacert server/dev-tls/shelftap-dev.crt https://localhost:8443/actuator/health
curl -s --cacert server/dev-tls/shelftap-dev.crt 'https://localhost:8443/api/titles?size=2'
```

Expected: `{"groups":["liveness","readiness"],"status":"UP"}` and JSON with `"total":13`.

#### Step 3 — (Optional) Seed a local `ADMIN` staff account

The `dev` seeder creates `librarian` (`LIBRARIAN`) only. To test `ADMIN` features (`Quản trị` tab / `/staff/admin` / `/api/staff/**`) against the real server, insert an `admin` row sharing the librarian dev password:

```bash
docker compose --env-file server/.env -f server/compose.yaml exec -T db psql -U shelftap -d shelftap -c \
  "insert into staff (id, username, password_hash, role, active, created_at, must_change_password) select gen_random_uuid(), 'admin', password_hash, 'ADMIN', true, now(), false from staff where username = 'librarian' on conflict do nothing;"
```

#### Step 4 — Start Staff Web (`/staff/`)

In a dedicated terminal:

```bash
npm --prefix web ci
npm --prefix web run dev -- --port 5173
```

Open `http://localhost:5173/staff/` in Chromium/Firefox (localhost is treated as a trustworthy origin, so `Secure` `HttpOnly` refresh cookies work across reloads).

#### Step 5 — Start Desktop App (Librarian Desk & Kiosk with jCardSim)

- **Librarian desk mode** (opens staff login directly; in a separate terminal):
  ```bash
  SHELFTAP_MODE=desk ./gradlew :desktop:run
  ```
- **Kiosk mode** (default ATM-style waiting screen; in a separate terminal):
  ```bash
  ./gradlew :desktop:run
  ```
- **Simulated card & tag hardware:** Defaults are `SHELFTAP_CARD=sim` (jCardSim 2.2.2) and `SHELFTAP_TAG=sim` (24 sample book tags picker), and `server/dev-tls/shelftap-dev.crt` is auto-trusted for `https://localhost:8443`. Each desktop process holds its own in-memory jCardSim blank card (`Thẻ trắng mới` resets it); click **Sang kiosk** (on desk) or **Về máy thủ thư** (on kiosk) in the `Giả lập` bar to move that card between stations in the same process (`F-02`, `F-18`, `F-26`).
- **UI-only offline mode (no server/DB needed, preloaded with overdue/fee-due/fine test fixtures):**
  ```bash
  SHELFTAP_API=fake SHELFTAP_MODE=desk ./gradlew :desktop:run
  # or kiosk:
  SHELFTAP_API=fake ./gradlew :desktop:run
  ```

#### Step 6 — Start Android Emulator (`test34`) and install the debug APK

```bash
export ANDROID_HOME=/home/cleanse/Android/Sdk
ADB="$ANDROID_HOME/platform-tools/adb"

"$ANDROID_HOME/emulator/emulator" -avd test34 -no-snapshot-save &
"$ADB" wait-for-device
until [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done

# Push dev Root CA certificate to /sdcard/ (note: /sdcard/Download/ fails with Operation not permitted on API 34)
"$ADB" push server/dev-tls/shelftap-dev.crt /sdcard/shelftap-dev.crt
```

One-time trust setup on `test34` (required so the debug build trusts `https://10.0.2.2:8443/`):
1. On the emulator, open **Settings → Security & privacy → More security & privacy → Encryption & credentials → Install a certificate → CA certificate**.
2. Tap **INSTALL ANYWAY**, use the file picker (switch to List view if helpful) under the device root storage (`sdk_gphone64_x86_64`), and select `shelftap-dev.crt`.
3. Confirm **`ShelfTap Dev CA`** appears under **Encryption & credentials → Trusted credentials → User**. (Android 14 rejects leaf certificates without `BasicConstraints CA:TRUE`; `server/scripts/dev-tls.sh` generates `ShelfTap Dev CA` in `shelftap-dev.crt` for Android trust and signs the `localhost`/`127.0.0.1`/`10.0.2.2` leaf cert inside `shelftap-dev.p12`.)

Build and install the debug APK (defaults to `https://10.0.2.2:8443/`):

```bash
# If test34 already has a release-signed or higher-versionCode APK installed (e.g. downloaded from live VPS /download/):
# "$ADB" uninstall shelftap.android
export ANDROID_HOME=/home/cleanse/Android/Sdk
(cd android && ./gradlew assembleDebug installDebug)
"$ADB" shell am start -n shelftap.android/.MainActivity
```

### 2. Seeded accounts, cards & test data (`dev` profile)

| Kind | Identifier | Dev Password / PIN | Initial State |
|---|---|---|---|
| Librarian | `librarian` | `$SHELFTAP_DEV_LIBRARIAN_PASSWORD` (`shelftap-dev-librarian-2026` above) | `LIBRARIAN`, `ACTIVE`, `mustChangePassword=false` |
| Admin (if Step 3 run) | `admin` | Same as `librarian` | `ADMIN`, `ACTIVE`, `mustChangePassword=false` |
| Demo Member | `member@shelftap.test` | `$SHELFTAP_DEV_MEMBER_PASSWORD` (`shelftap-dev-member-2026` above) | `PUBLIC` (100,000 VND/yr), balance `20,000 đ`, fee valid +1y, no card |
| Sample Member 1 | `an.nguyen@shelftap.test` (Nguyễn Văn An) | `$SHELFTAP_DEV_MEMBER_PASSWORD` | `STUDENT` (50,000 VND/yr), CCCD `079204000101`, balance `0 đ`, fee +1y, no card |
| Sample Member 2 | `binh.tran@shelftap.test` (Trần Thị Bình) | `$SHELFTAP_DEV_MEMBER_PASSWORD` | `STUDENT`, CCCD `079303000102`, balance `0 đ`, fee +1y, no card |
| Sample Member 3 | `cuong.le@shelftap.test` (Lê Hoàng Cường) | `$SHELFTAP_DEV_MEMBER_PASSWORD` | `STAFF` (0 VND/yr), CCCD `001085000103`, balance `0 đ`, fee +1y, no card |
| Sample Member 4 | `dung.pham@shelftap.test` (Phạm Thu Dung) | `$SHELFTAP_DEV_MEMBER_PASSWORD` | `PUBLIC`, CCCD `031192000104`, balance `0 đ`, fee +1y, no card |
| Sample Member 5 | `duc.vo@shelftap.test` (Võ Minh Đức) | `$SHELFTAP_DEV_MEMBER_PASSWORD` | `STUDENT`, CCCD `048205000105`, balance `0 đ`, fee +1y, no card |
| `fake`-mode Staff | `librarian` / `admin` | `fake-librarian-pass` / `fake-admin-pass` | Desktop `SHELFTAP_API=fake` only (also seeds overdue/fine/fee-due members) |
| Gate secret | `X-Gate-Key` header | `$SHELFTAP_GATE_KEY` from `server/.env` | Used by `GET /api/gate/{tagId}` |
| Smart card (jCardSim) | Blank until issued | Member chooses 6-digit PIN at issue (e.g. `482913`) | Click **Thẻ trắng mới** in desktop `Giả lập` bar for a new blank card; use **Sang kiosk** / **Về máy thủ thư** to switch stations with the same card |

**Seeded catalog (13 titles, 24 copies):**
- Tags `00000000000104E0` .. `00000000001804E0`, barcodes `SHELF-0001` .. `SHELF-0024`.
- Copy 1 (`00000000000104E0`, `SHELF-0001`): *Truyện Kiều* (`LENDABLE`).
- Copy 11 (`00000000000B04E0`, `SHELF-0011`): *Chí Phèo* (`WITHDRAWN` — unborrowable).
- Copy 12 (`00000000000C04E0`, `SHELF-0012`): *Clean Code* (`LENDABLE`).

**Simulating overdue loans & due annual fees in `dev` PostgreSQL:**

```bash
# Make member's annual fee expire yesterday (blocks borrowing if balance < annualFeeVnd)
docker compose --env-file server/.env -f server/compose.yaml exec -T db psql -U shelftap -d shelftap -c \
  "update member set fee_paid_until = current_date - 1 where email = 'an.nguyen@shelftap.test';"

# Backdate open loans so returning accrues an overdue fine (1,000 VND/day)
docker compose --env-file server/.env -f server/compose.yaml exec -T db psql -U shelftap -d shelftap -c \
  "update loan set out_at = now() - interval '20 days', due_at = now() - interval '5 days' where returned_at is null;"
```

### 3. Resetting state & stopping the stack

- **Reset database to clean seeded state:**
  1. Stop the Spring Boot server (`Ctrl+C`).
  2. Wipe the Docker DB volume and recreate:
     ```bash
     docker compose --env-file server/.env -f server/compose.yaml down -v
     docker compose --env-file server/.env -f server/compose.yaml up -d --wait
     ```
  3. Restart `:server:bootRun --args='--spring.profiles.active=dev'` (and re-run Step 3 if `admin` is needed).
- **Reset simulated card:** Click **Thẻ trắng mới** in the desktop `Giả lập` bar (replaces in-memory jCardSim card with a fresh blank card).
- **Reset Android app state:**
  ```bash
  /home/cleanse/Android/Sdk/platform-tools/adb shell pm clear shelftap.android
  ```
- **Stop the entire local stack:**
  1. Close desktop JavaFX windows and `Ctrl+C` the Vite dev server and Spring Boot server.
  2. Stop emulator (if running):
     ```bash
     /home/cleanse/Android/Sdk/platform-tools/adb -s emulator-5554 emu kill
     ```
  3. Stop PostgreSQL container:
     ```bash
     docker compose --env-file server/.env -f server/compose.yaml down
     ```

### 4. Read-only smoke checks against the live VPS

The live demo VPS is `https://103-188-242-182.sslip.io`. Run **read-only** checks only (do not mutate production demo data or run load/lockout tests against it):

```bash
curl -s https://103-188-242-182.sslip.io/actuator/health
curl -s 'https://103-188-242-182.sslip.io/api/titles?size=2'
curl -s https://103-188-242-182.sslip.io/download/version.json
curl -s -o /dev/null -w '%{http_code}\n' https://103-188-242-182.sslip.io/staff/
```

To verify the live VPS SPKI pin matches `deploy/api-pins.txt`:

```bash
openssl s_client -connect 103-188-242-182.sslip.io:443 -servername 103-188-242-182.sslip.io </dev/null 2>/dev/null \
  | openssl x509 -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64
```

---

## Card Applet (via jCardSim / Desktop)

### F-01: Issue blank library card (C1, C9 photo, C7 public key)

- **Summary:** Librarian issues a blank Java Card with a random 8-byte `cardId`, AES-encrypted profile & photo, member-chosen 6-digit PIN, and on-card RSA-2048 key pair registered to the server.
- **Demo steps:**
  1. Launch desktop in `desk` mode (`SHELFTAP_MODE=desk ./gradlew :desktop:run`) and log in as `librarian`.
  2. Ensure the `Giả lập` bar shows a blank card (or click **Thẻ trắng mới** → confirm).
  3. Open tab **Phát hành thẻ**, search `an.nguyen@shelftap.test`, select **Nguyễn Văn An**.
  4. (Optional) Click **Chọn ảnh** and pick a JPEG/PNG image.
  5. Enter PIN `482913` in both PIN fields and click **Phát hành thẻ**.
- **Expected result:** Card transitions to `ACTIVE`, photo is compressed to `<= 8 KB` and written in encrypted chunks, RSA-2048 public key is registered on the server (`Đã đăng ký khóa công khai của thẻ lên máy chủ`), and `audit_log` records `CARD_ISSUE` + `CARD_KEY`.
- **Edge cases:**
  - Weak PINs (`000000`, `111111`, `123456`, `987654`), `< 6` digits, or mismatched repeat → refused locally before sending to card.
  - Issuing onto an already-`ACTIVE` card → refused with `"Thẻ không phải thẻ trắng"`.
  - Issuing a second card sequentially for a member who already has an `ACTIVE`/`BLOCKED` card → server automatically transitions prior `ACTIVE`/`BLOCKED` cards to `REVOKED` (verifiable in Desk **Thành viên** or kiosk `C7` refusal on the old card).
  - Issuing to a `SUSPENDED` member → refused (`"Thành viên đang bị tạm ngưng"`).

### F-02: Card presence & C7 challenge-response authentication before PIN (C8, C7)

- **Summary:** Kiosk reads clear card status (`C8`) and verifies the card's RSA-2048 signature over a server nonce (`C7`) before ever prompting for a PIN.
- **Demo steps:**
  1. Start the desktop as a desk: `SHELFTAP_MODE=desk ./gradlew :desktop:run` (with `SHELFTAP_API=fake` for a UI-only run, otherwise against the local stack). Log in as `librarian`.
  2. Issue a card as in `F-01` (member **Nguyễn Văn An**, PIN `482913`); leave it in the reader (`Giả lập` bar: **Đặt thẻ vào** is greyed, **Lấy thẻ ra** is active).
  3. Click **Sang kiosk** in the `Giả lập` bar (top, right of **Thẻ trắng mới**). The librarian is signed out and the kiosk waiting screen appears; within 1 s it notices the card by itself. (A default `./gradlew :desktop:run` starts in kiosk mode with a *blank* card: click **Về máy thủ thư** at the bottom left, log in and do steps 2–3 there.)
- **Expected result:** Status line shows `"Đang đọc thẻ..."` then `"Thẻ hợp lệ. Mời nhập PIN 6 chữ số."` under the heading **Nhập mã PIN**, with the PIN field and the 12-key keypad (**1**..**9**, **Xóa**, **0**, **OK**). No server session exists yet (the card is only proved to be active; `audit_log` has no `CARD_AUTH` row before the PIN).
- **Edge cases:**
  - Blank card inserted (click **Thẻ trắng mới** on the kiosk and confirm with **Đồng ý**; the confirmation is always asked) → shows `"Thẻ chưa phát hành. Vui lòng gặp thủ thư."` with NO PIN prompt.
  - Card marked `REVOKED` or `LOST` on server (via Web UI `/staff/` while the card is in jCardSim, or **Báo mất thẻ** at the desk before **Sang kiosk**) → fails C7 with invalid/revoked message and NEVER shows the PIN keypad.
  - Card marked `BLOCKED` on chip (`triesLeft = 0`, see `F-03`) → shows `"Thẻ bị khóa, vui lòng gặp thủ thư."` immediately without prompting for PIN, also when **Sang kiosk** is clicked with that card already in the reader.
  - Switching twice (desk → kiosk → desk → kiosk) resets the waiting screen and its timers cleanly, with no stale state.

> **Kiosk without a reader (jCardSim, the default `SHELFTAP_CARD=sim`).** jCardSim keeps its one simulated card in the memory of the process that runs it, and the kiosk has no librarian login (S13). So the card is issued and handed to the kiosk inside **one** desktop process: start it as a desk (`SHELFTAP_MODE=desk`), issue the card (F-01), then click **Sang kiosk** in the `Giả lập` bar at the top of the librarian window. The librarian is signed out, the card stays in the reader, and the kiosk waiting screen starts. **Về máy thủ thư** in the `Giả lập` bar at the bottom of every kiosk screen goes back to the librarian login (the card keeps its state). Both buttons exist only for a simulated card; with `SHELFTAP_CARD=pcsc` the `Giả lập` bar is hidden, the kiosk is its own process (`SHELFTAP_MODE=kiosk`) and the card lives in the reader. The kiosk still reads the card, has the server check it (C7) and asks for the PIN: nothing is skipped.

### F-03: PIN verification & 3-try lockout with automatic server report (C2)

- **Summary:** Verifying the 6-digit PIN unwraps the card's AES data key; 3 consecutive wrong PINs block the card on the chip and automatically report `BLOCKED` to the server.
- **Demo steps:**
  1. Reach the kiosk PIN keypad as in `F-02` (issued card, **Sang kiosk**).
  2. Enter wrong PIN `111111` → click **OK**. Repeat with `222222`, then `333333` (the keypad or the keyboard both work).
- **Expected result:**
  - Tries 1 & 2 show remaining tries (`còn 2 lần thử`, `còn 1 lần thử`).
  - Try 3 blocks the card on the chip (`6983`), shows `"Thẻ bị khóa vì nhập sai PIN 3 lần, vui lòng gặp thủ thư."`, and reports it to the server with `POST /api/cards/{cardId}/blocked`: no librarian and no session are needed, the card proves itself by signing a fresh server nonce (a blocked card still signs the plain `AUTHENTICATE`). The card is `BLOCKED` on the server (`audit_log`: `CARD_STATUS` `BLOCKED_BY_CARD`, actor `ANON`).
- **Edge cases:**
  - Entering the right PIN after 1 or 2 wrong tries → resets the card's try counter back to 3.
  - Leaving the PIN keypad idle for 60 s → times out with `"Hết thời gian nhập PIN. Vui lòng lấy thẻ ra."` and logs out.
  - Submitting non-6-digit input → rejected locally without decrementing card tries.
  - Server unreachable at try 3 → the kiosk shows the block message plus a warning that the report failed; the chip stays blocked either way.
  - The blocked card is what `F-05` unlocks: click **Về máy thủ thư**, log in and open the unlock tab.
  - Both 60 s kiosk idle timeouts (PIN keypad → `"Hết thời gian nhập PIN. Vui lòng lấy thẻ ra."`; member screen → `MEMBER LOGOUT`, wiped UI, waiting screen, `F-31`) fire the same way after a **Sang kiosk** switch.

### F-04: Member PIN change at kiosk (C3)

- **Summary:** Member changes their 6-digit card PIN inside an active kiosk session, rewrapping the on-card AES data key atomically.
- **Demo steps:**
  1. Reach the kiosk member screen as in `F-26` (right PIN on the keypad).
  2. Expand **Đổi PIN** at the bottom of the member screen.
  3. Enter current PIN, new PIN (e.g. `619283`) twice, and submit with the **Đổi PIN** button.
  4. Click **Kết thúc**, click **Lấy thẻ ra** then **Đặt thẻ vào** in the `Giả lập` bar (the card must be taken out once), and log in with `619283`.
- **Expected result:** Profile and photo remain readable under the new PIN; old PIN is rejected.
- **Edge cases:**
  - Wrong old PIN → decrements try counter; 3 wrong old PINs block the card and end the kiosk session.
  - Weak new PIN (`000000`, `123456`), mismatch, or `newPin == oldPin` → refused before touching the card.

### F-05: Librarian card unlock & PIN reset (C4)

- **Summary:** Librarian unblocks a `BLOCKED` card by relaying a 16-byte card challenge to the server (`AES-128-ECB(K_admin, challenge)`) and letting the member choose a new PIN.
- **Demo steps:**
  1. Block the card at the kiosk with three wrong PINs (`F-03`), then click **Về máy thủ thư** and log in as `librarian` (the blocked card stays in the reader).
  2. Open tab **Mở khóa / đặt lại PIN**, click **Đọc lại thẻ** (shows `BLOCKED`, `0` tries left).
  3. Have the member enter a new 6-digit PIN twice (e.g. `739182`) and click **Mở khóa và đặt PIN mới**.
  4. Confirm the CCCD identity-check dialog.
- **Expected result:** Server returns the C4 admin response (`audit_log`: `CARD_ADMIN_AUTH` `OK`) and sets card status back to `ACTIVE` with `triesLeft = 3`; the PIN never leaves the desktop/card.
- **Edge cases:**
  - Unlocking a `LOST` or `REVOKED` card → server refuses `POST /api/cards/{cardId}/admin-response` with `403 CARD_NOT_ACTIVE` (and audits `CARD_LOST`/`CARD_REVOKED`).
  - Blank card or weak new PIN → refused locally.
  - Full round trip: block the card with 3 wrong PINs at the kiosk (`BLOCKED_BY_CARD`) → **Về máy thủ thư** → unlock and new PIN here (`CARD_ADMIN_AUTH` `OK`, `CARD_STATUS` `ACTIVE`) → **Sang kiosk** opens the member screen under the new PIN.

### F-06: Card profile compare, rewrite & photo update (C5, C6, C9, C10)

- **Summary:** Librarian reads the encrypted profile & photo from the card after PIN entry, compares fields side-by-side against the server database, and rewrites mismatched fields or replaces the photo.
- **Demo steps:**
  1. Edit a member's phone or name in tab **Thành viên** (or Staff Web `/staff/`).
  2. Open tab **Sửa hồ sơ trên thẻ**, enter the card's PIN in **PIN thành viên**, and click **Đọc hồ sơ trên thẻ**.
  3. Inspect the diff table (mismatched rows marked `✗`), then click **Ghi lại hồ sơ** (and/or **Thay ảnh...** to choose a new image and update the photo).
- **Expected result:** Card profile/photo updates on chip; a following **Đọc hồ sơ trên thẻ** shows `✓` for every field.
- **Edge cases:**
  - Wrong PIN → decrements try counter (`63Cx`).
  - Image `> 8191` bytes after resize or non-image file → rejected cleanly.

### F-07: Contactless NFC command refusal (6986)

- **Summary:** Over NFC (contactless type A/B), the applet permits only `SELECT`, `GET STATUS`, `GET PUBLIC KEY`, and plain `AUTHENTICATE` (C7), refusing PIN verification, PIN reset, profile/photo read/write, `ISSUE`, and `AUTHENTICATE_PIN` with SW `6986`.
- **Demo steps:**
  1. Verified automatically by the `:card:test` allow-list tests (`./gradlew :card:test`) and observable on a real dual-interface JCOP card tapped to an Android phone.
- **Expected result:** Android card login (`F-40`) succeeds without PIN or profile read; attempting PIN/profile APDUs over contactless returns `6986`.
- **Edge cases:**
  - Note: jCardSim always simulates contact media (`APDU.getProtocol()` returns contact), so hardware `6986` on contactless requires a physical JCOP card.

---

## Server REST API

> For all `curl` examples below against the local dev server, set:
> ```bash
> set -a; . server/.env; set +a
> BASE=https://localhost:8443
> CA="--cacert server/dev-tls/shelftap-dev.crt"
> ```

### F-08: Public catalog search, detail & offline snapshot sync

- **Summary:** Unauthenticated endpoints serve paginated search, single-title copy counts, and keyset-chunked catalog sync with `ETag` / `304 Not Modified`.
- **Demo steps:**
  1. Search catalog: `curl -s $CA "$BASE/api/titles?q=Clean&page=0&size=20" | jq .`
  2. Fetch detail (using a `titleId` from step 1, e.g. `10000000-0000-0000-0000-000000000007`): `curl -s $CA "$BASE/api/titles/10000000-0000-0000-0000-000000000007" | jq .`
  3. Fetch offline snapshot chunk + ETag:
     ```bash
     ETAG=$(curl -sI $CA "$BASE/api/catalog?size=5" | awk -F': ' 'tolower($1)=="etag"{print $2}' | tr -d '\r')
     curl -s -o /dev/null -w '%{http_code}\n' $CA -H "If-None-Match: $ETAG" "$BASE/api/catalog?size=5"
     ```
- **Expected result:** Step 1 returns matching titles with `copiesAvailable`; step 2 returns `copiesTotal` + `copiesAvailable`; step 3 returns `304` when `If-None-Match` matches the catalog version.
- **Edge cases:**
  - Vietnamese diacritic-, case-, and `đ`/`Đ`-folded online search across **title, author, and subject**: `q=truyen%20kieu` / `q=TRUYEN%20KIEU` match *Truyện Kiều*, `q=nguyen%20du` matches by author, `q=van%20hoc%20viet%20nam` matches all titles in that subject, and `q=de%20men` / `q=tat%20den` / `q=so%20do` / `q=den` fold `đ`/`Đ` cleanly (matching Android offline FTS).
  - `size=999` on `/api/titles` → capped at 50; `size=0` or `page=-1` → `400 VALIDATION_FAILED`.
  - Unknown `titleId` → `404 NOT_FOUND`; malformed non-UUID `GET /api/titles/not-a-uuid` → `400 VALIDATION_FAILED`.
  - Editing/adding a title via staff API changes the `ETag` version immediately.

### F-09: Member password login, refresh token rotation & logout

- **Summary:** Member authenticates with email + password to receive a 15-minute `at+jwt` access token and single-use rotating refresh token bound to `deviceId`.
- **Demo steps:**
  1. `LOGIN=$(curl -s $CA -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' -d "{\"email\":\"an.nguyen@shelftap.test\",\"password\":\"$SHELFTAP_DEV_MEMBER_PASSWORD\",\"deviceId\":\"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa\",\"deviceName\":\"curl-demo\"}")`
  2. `AT=$(echo "$LOGIN" | jq -r .accessToken); RT=$(echo "$LOGIN" | jq -r .refreshToken)`
  3. Rotate refresh token: `ROT=$(curl -s $CA -X POST "$BASE/api/auth/refresh" -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$RT\",\"deviceId\":\"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa\"}")`
  4. Logout with the new refresh token (`RT2=$(echo "$ROT" | jq -r .refreshToken)`): `curl -s -o /dev/null -w '%{http_code}\n' $CA -X POST "$BASE/api/auth/logout" -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$RT2\"}"`
- **Expected result:** Login and refresh return `200 TokenPair`; logout returns `204`, and reusing `$AT` or `$RT2` afterward returns `401 TOKEN_INVALID`.
- **Edge cases:**
  - Replaying the already-rotated `$RT` → `401 TOKEN_REUSED` and revokes the entire session family.
  - Refreshing with a different `deviceId` → `401 TOKEN_INVALID`.
  - Wrong email vs wrong password → identical `401 INVALID_CREDENTIALS` response.

### F-10: Self-checkout (`Idempotency-Key`), renewal & self-return

- **Summary:** Signed-in member borrows by 16-hex `tagId` with optional idempotency key, renews once, and returns by `tagId`.
- **Demo steps:**
  1. Using a member `$AT` (e.g. `an.nguyen@shelftap.test`), borrow copy 1 (`Truyện Kiều`):
     `curl -s $CA -X POST "$BASE/api/loans" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -H 'Idempotency-Key: tap-demo-001' -d '{"tagId":"00000000000104E0"}' | jq .`
  2. Retry the exact same request with `Idempotency-Key: tap-demo-001`.
  3. Renew (`LOAN_ID` from step 1): `curl -s $CA -X POST "$BASE/api/loans/$LOAN_ID/renew" -H "Authorization: Bearer $AT" | jq .`
  4. Self-return: `curl -s $CA -X POST "$BASE/api/me/returns" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -d '{"tagId":"00000000000104E0"}' | jq .`
- **Expected result:** Step 1 returns `201 Loan` (due +14 days); step 2 returns the identical `loanId` without creating a second loan; step 3 adds +14 days (`renewals: 1`); step 4 returns `{ loan, fine: null }` (`returnedAt` set).
- **Edge cases:**
  - Same `Idempotency-Key` with a DIFFERENT `tagId` → `400 VALIDATION_FAILED`.
  - Second tap without idempotency key on a book already borrowed by you → `409 ALREADY_BORROWED_BY_YOU`.
  - Borrowing a copy already on loan to another member or `WITHDRAWN` (`00000000000B04E0`) → `409 COPY_NOT_AVAILABLE`.
  - Renewing a second time, or while overdue, or when another member reserved the title → `409 RENEWAL_NOT_ALLOWED`.
  - Borrowing a 6th book (`> 5`), or while holding an unpaid fine, or with expired annual fee and insufficient balance → `409 LOAN_LIMIT_REACHED` / `UNPAID_FINE` / `MEMBERSHIP_FEE_DUE` (self-return still succeeds when annual fee is overdue).

### F-11: Reservations & automatic promotion on return

- **Summary:** Member reserves a title, views status (`WAITING` / `READY`), and a returned copy automatically holds for the first waiting member.
- **Demo steps:**
  1. Member A borrows the only copy of *Tắt đèn* (`00000000000804E0`, `titleId: 10000000-0000-0000-0000-000000000004`).
  2. Member B (`binh.tran@shelftap.test`) places a reservation: `POST /api/reservations` with `{"titleId":"10000000-0000-0000-0000-000000000004"}`.
  3. Member A returns `00000000000804E0`.
  4. Member B checks `GET /api/me/reservations`.
  5. Member B cancels (`DELETE /api/reservations/{id}`) or borrows `00000000000804E0`.
- **Expected result:** Step 2 returns `201` (`status: "WAITING"`); after step 3, Member B's reservation transitions to `READY` (`readyAt` set), and any third member trying to borrow `00000000000804E0` gets `409 RESERVED_BY_OTHER`.
- **Edge cases:**
  - Reserving the same title twice, or a title you already have on loan → `409 ALREADY_RESERVED`.
  - Cancelling another member's reservation → `404 NOT_FOUND`.

### F-12: Wallet, QR top-up order, `dev` confirmation & fine payment

- **Summary:** Member checks wallet ledger, creates a QR top-up order, confirms it (`dev` profile only), and pays an unpaid fine from balance.
- **Demo steps:**
  1. `curl -s $CA -H "Authorization: Bearer $AT" "$BASE/api/me/wallet" | jq .`
  2. Create top-up: `TOPUP=$(curl -s $CA -X POST "$BASE/api/me/topups" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -d '{"amountVnd":100000}')`
  3. Confirm simulated transfer (`dev` profile only): `TID=$(echo "$TOPUP" | jq -r .topupId); curl -s $CA -X POST "$BASE/api/dev/topups/$TID/confirm" -H "Authorization: Bearer $AT" | jq .`
  4. If a fine is unpaid, pay it: `curl -s $CA -X POST "$BASE/api/me/fines/$FINE_ID/pay-from-balance" -H "Authorization: Bearer $AT" | jq .`
- **Expected result:** Step 2 returns `qrPayload: "SHELFTAP-TOPUP|<id>|100000"`, `status: "PENDING"`; step 3 marks `PAID`, credits `+100000` (auto-deducting annual fee if due), and writes `wallet_tx` + `audit_log`; confirming twice is idempotent (`200`, credits once).
- **Edge cases:**
  - Amount `< 10000` or `> 2000000` → `400 VALIDATION_FAILED`.
  - Confirming another member's `topupId` → `404 NOT_FOUND`.
  - Exceeding daily dev top-up cap (`5,000,000` VND/day) or paying an already-paid fine → `409 CONFLICT`.
  - Calling with a plain `CARD` tap token (`amr: ["card"]`) → `403 STEP_UP_REQUIRED`.
  - Insufficient balance on fine pay → `409 INSUFFICIENT_BALANCE`.

### F-13: Exit gate check (`X-Gate-Key`)

- **Summary:** Simulated library exit gate checks whether a book NFC tag is currently checked out.
- **Demo steps:**
  1. `curl -s $CA -H "X-Gate-Key: $SHELFTAP_GATE_KEY" "$BASE/api/gate/00000000000104E0"`
- **Expected result:** Returns `200 {"tagId":"00000000000104E0","onLoan":true|false}`.
- **Edge cases:**
  - Missing or wrong `X-Gate-Key` → `403 FORBIDDEN` (`GATE_CHECK` `BAD_KEY` audited at most once per minute per IP).
  - Unknown `tagId` → `404 NOT_FOUND`; malformed tag → `400 VALIDATION_FAILED`.
  - Polling > 300 req/min from one IP → `429 RATE_LIMITED` + `Retry-After`.

### F-14: Reading history privacy toggle, JSON data export & account erasure

- **Summary:** Implements Law 91/2025/QH15 / Decree 356/2025/NĐ-CP rights: opt out of history (anonymising returned loans), export all personal data as JSON, and erase the account.
- **Demo steps:**
  1. Turn off reading history (fresh password session `<= 15 min` old): `curl -s $CA -X PUT "$BASE/api/me/privacy" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -d '{"historyEnabled":false}' | jq .`
  2. Export all data: `curl -s $CA -H "Authorization: Bearer $AT" "$BASE/api/me/export" | jq .`
  3. Erase an account with zero open items/balance/transactions (create a fresh member first if testing destructively): `curl -s -o /dev/null -w '%{http_code}\n' $CA -X POST "$BASE/api/me/erasure" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -d "{\"password\":\"$SHELFTAP_DEV_MEMBER_PASSWORD\"}"`
- **Expected result:** Turning history off returns `historyEnabled: false`, clears `GET /api/me/history`, and unlinks returned loans/reading audit actors; export returns full JSON; erasure returns `204` and invalidates all tokens/cards.
- **Edge cases:**
  - Card login (`amr=card` or `CARD_PIN`) or password login `> 15 min` old → `403 STEP_UP_REQUIRED`.
  - Erasure while a book is on loan, fine unpaid, or wallet has balance/any `wallet_tx` row → `409 ACCOUNT_HAS_OPEN_ITEMS`.
  - Wrong password on erasure → `401 INVALID_CREDENTIALS` (counts toward lockout).

### F-15: Member session listing & remote sign-out

- **Summary:** Member inspects all active devices/sessions and revokes one or all other sessions immediately.
- **Demo steps:**
  1. `curl -s $CA -H "Authorization: Bearer $AT" "$BASE/api/me/sessions" | jq .`
  2. Revoke one session: `curl -s -o /dev/null -w '%{http_code}\n' $CA -X DELETE "$BASE/api/me/sessions/$SID" -H "Authorization: Bearer $AT"`
  3. Or revoke all other sessions: `DELETE /api/me/sessions`.
- **Expected result:** List returns `sessionId`, `deviceName`, `method` (`PWD`/`CARD`), `createdAt`, `lastUsedAt`, `current`. Revoked session's access token fails with `401 TOKEN_INVALID` on its very next request (immediate revocation).
- **Edge cases:**
  - Logging in on a 6th device automatically evicts the least-recently-used session (max 5).
  - Revoking from a card session or stale password login (`> 15 min`) → `403 STEP_UP_REQUIRED`.
  - Unknown or another member's `sessionId` → `404 NOT_FOUND`.

### F-16: Staff API cookie mode, step-up re-auth, forced password change & admin policy

- **Summary:** Staff login supports HttpOnly cookies (`X-ShelfTap-Client: web`), enforces 5-minute step-up re-auth on sensitive routes, and exposes `ADMIN`-only staff management plus read-only policy.
- **Demo steps:**
  1. Cookie-mode login (with `SHELFTAP_WEB_ORIGIN=http://localhost:5173`):
     ```bash
     curl -si $CA -X POST "$BASE/api/staff/login" \
       -H 'Content-Type: application/json' -H 'Origin: http://localhost:5173' -H 'X-ShelfTap-Client: web' \
       -d "{\"username\":\"librarian\",\"password\":\"$SHELFTAP_DEV_LIBRARIAN_PASSWORD\",\"deviceId\":\"11111111-1111-4111-8111-111111111111\"}"
     ```
  2. Query read-only policy: `curl -s $CA -H "Authorization: Bearer $STAFF_AT" "$BASE/api/policy" | jq .`
  3. Re-auth for fresh 5-minute `auth_time`: `curl -s $CA -X POST "$BASE/api/staff/reauth" -H "Authorization: Bearer $STAFF_AT" -H 'Content-Type: application/json' -d "{\"password\":\"$SHELFTAP_DEV_LIBRARIAN_PASSWORD\"}" | jq .`
- **Expected result:** Login returns `Set-Cookie: st_rt=...; Path=/api/auth; Max-Age=86400; Secure; HttpOnly; SameSite=Strict` and `"refreshToken":null`; `GET /api/policy` returns `{ loanDays: 14, maxLoans: 5, maxRenewals: 1, finePerDayVnd: 1000, annualFeeVnd: { STUDENT: 50000, STAFF: 0, PUBLIC: 100000 } }`.
- **Edge cases:**
  - Cookie mode without `Origin` or with mismatched `Origin` → `403 FORBIDDEN`.
  - Calling `/api/staff` (list/create/edit/reset) with a `LIBRARIAN` token → `403 FORBIDDEN`.
  - Calling `/api/staff/**`, `/api/cards`, `/api/cards/{id}/public-key`, or `cash-topup` when `auth_time > 5 min` old → `403 STEP_UP_REQUIRED`.

### F-17: Append-only audit log, append-only wallet ledger & least-privilege DB role

- **Summary:** Every circulation, card, auth, wallet, and staff member-view action writes an immutable audit row; `wallet_tx` and `audit_log` reject `UPDATE`/`DELETE` at the PostgreSQL trigger level.
- **Demo steps:**
  ```bash
  docker compose --env-file server/.env -f server/compose.yaml exec -T db psql -U shelftap -d shelftap -c \
    "select id, at, actor_type, action, target, outcome from audit_log order by id desc limit 15;"
  docker compose --env-file server/.env -f server/compose.yaml exec -T db psql -U shelftap -d shelftap -c \
    "update wallet_tx set amount_vnd = 0 where id = (select id from wallet_tx limit 1);"
  ```
- **Expected result:** `audit_log` contains entries such as `CARD_ISSUE`, `MEMBER_VIEW`, `LOAN_OUT`, `WALLET_CASH_TOPUP`; the `UPDATE` on `wallet_tx` fails with `wallet_tx is append-only`.
- **Edge cases:**
  - Checking ledger consistency (`select m.email, m.balance_vnd, coalesce(sum(w.amount_vnd),0) from member m left join wallet_tx w on w.member_id=m.id group by m.id having m.balance_vnd <> coalesce(sum(w.amount_vnd),0);`) always returns 0 rows.
  - `DELETE` on `wallet_tx` fails with `wallet_tx is append-only`; both `UPDATE` and `DELETE` on `audit_log` fail with `audit_log is append-only`.

---

## Desktop Librarian (`SHELFTAP_MODE=desk`)

### F-18: Librarian login, card status bar & simulator bar

- **Summary:** Opens directly to the staff login screen (`SHELFTAP_MODE=desk`), displays live smart-card state (`C8`) at the bottom, and provides the `Giả lập` bar (`Đặt thẻ vào`, `Lấy thẻ ra`, `Thẻ trắng mới`, plus **Sang kiosk** on desk / **Về máy thủ thư** on kiosk) when running with a simulated card (`SHELFTAP_CARD=sim` or `SHELFTAP_API=fake`).
- **Demo steps:**
  1. Run `SHELFTAP_MODE=desk ./gradlew :desktop:run`.
  2. Log in with `librarian` / `shelftap-dev-librarian-2026` (or `admin`).
  3. Toggle **Đặt thẻ vào** / **Lấy thẻ ra** / **Thẻ trắng mới** in the top `Giả lập` bar and watch the bottom status bar.
  4. Click **Sang kiosk** (right of **Thẻ trắng mới**) to hand the current in-memory card over to the kiosk waiting screen in the same process, then click **Về máy thủ thư** in the kiosk bottom `Giả lập` bar to return to librarian login (`F-02`, `F-26`).
- **Expected result:** Top bar shows `Thủ thư: librarian` (plus **Quản trị** tab if `ADMIN`), bottom bar shows card state (`BLANK` / `ACTIVE` / `BLOCKED`), tries left, and `máy chủ thật` (or `máy chủ giả lập` in `fake` mode). Pressing **Sang kiosk** or **Về máy thủ thư** ends active staff/member sessions and card PIN state while keeping the card in the reader.
- **Edge cases:**
  - `SHELFTAP_MODE=invalid` → fails cleanly at startup with an explicit error dialog.
  - Clicking **Đăng xuất** on desk clears the staff session, clears card transient auth, and returns to the desk login screen; with a real smart-card reader (`SHELFTAP_CARD=pcsc`), the entire `Giả lập` bar (including **Sang kiosk** / **Về máy thủ thư**) is hidden.
  - Repeated station switches (`desk -> kiosk -> desk -> kiosk`) and clicking **Về máy thủ thư** mid-session cleanly revoke any active member/staff session, clear transient card PIN state, and reset timers without leaving stale UI or duplicate timers.

### F-19: Member search, full detail (audited), registration & profile edit

- **Summary:** Librarian searches members (masked CCCD in list, full CCCD/DOB/phone in detail), registers new members with a 8+ char initial password, and edits member details.
- **Demo steps:**
  1. Open tab **Thành viên**. Click **Tìm** with empty query to list all seeded members.
  2. Select a member → inspect right-hand detail pane (cards, open loans, unpaid fines, wallet).
  3. Click **Sửa hồ sơ** → update phone/name → save.
  4. Fill the **Đăng ký thành viên mới** form (12-digit CCCD, `yyyy-MM-dd` DOB in the past, 8–15 digit phone, 8–128 char strong initial password) and submit.
- **Expected result:** List shows `********0101`; detail shows full `079204000101` and writes `MEMBER_VIEW` to `audit_log`; newly registered member starts with `mustChangePassword = true` and `feePaidUntil = +1 year`.
- **Edge cases:**
  - Partial CCCD/phone search → returns no match (exact full match required for CCCD/phone; partial case-insensitive match works for name/email).
  - Duplicate email/CCCD → error banner (`CONFLICT`); initial password `< 8` chars or on blocklist → `VALIDATION_FAILED` / `PASSWORD_TOO_WEAK`.

### F-20: Suspend/reactivate member, mark card lost & re-issue card

- **Summary:** Librarian suspends/reactivates a member account, marks a lost card `LOST`, or triggers card re-issuance (revoking the old card).
- **Demo steps:**
  1. In tab **Thành viên**, select a member with an `ACTIVE` card.
  2. Click **Tạm khóa** (confirm) → try borrowing for that member → then click **Mở khóa**.
  3. Select a card row → click **Báo mất thẻ** (confirm) → status becomes `Báo mất` (`LOST`).
  4. Click **Phát hành lại thẻ** → switches to **Phát hành thẻ** tab with a blank card ready.
- **Expected result:** Suspending revokes all member sessions immediately and blocks borrowing/renewing/reserving; marking `LOST` revokes card sessions; re-issuing revokes prior `ACTIVE`/`BLOCKED` cards.
- **Edge cases:**
  - Marking an already-`REVOKED` card lost or issuing without a blank card → refused with clear Vietnamese status message.

### F-21: Desk circulation (checkout, return, overdue fine & cash collection)

- **Summary:** Librarian checks books out to a selected member and checks any book in by NFC tag, assessing overdue fines and collecting cash payment.
- **Demo steps:**
  1. Open tab **Mượn / trả**, search and select `Nguyễn Văn An`.
  2. Click **Quét sách để mượn** → pick `00000000000C04E0` (*Clean Code*) from the `SimulatedTagReader` picker.
  3. Backdate the loan in PostgreSQL (or use `Võ Minh Đức` in `SHELFTAP_API=fake` mode) to simulate overdue return.
  4. Click **Quét sách để trả** → pick `00000000000C04E0`.
  5. Click **Ghi nhận đã thu** on the returned fine (or in **Thành viên**).
- **Expected result:** Checkout adds the loan row (`LOAN_OUT`); overdue return displays title, barcode, return timestamp, and `1,000 đ/day` fine; collecting cash sets `paidAt` (`FINE_PAY`) and clears the block on borrowing.
- **Edge cases:**
  - Checkout while member has an unpaid fine → blocked with unpaid-fine error.
  - Returning a tag with no open loan → `NOT_FOUND` error message; malformed hex tag (not 16 uppercase hex) → rejected by tag dialog.

### F-22: Member wallet view & desk cash top-up

- **Summary:** Librarian inspects a member's balance, annual fee expiry, and 20 recent wallet transactions, and records cash top-ups (`10,000`–`2,000,000` VND).
- **Demo steps:**
  1. In tab **Thành viên** or **Mượn / trả**, select a member whose fee is due (or `member@shelftap.test`).
  2. In the **Ví** pane, enter `50000` → click **Nạp tiền mặt** → confirm.
- **Expected result:** Balance increases by `50,000 đ`, `TOPUP_CASH` appears in the transaction table, and if the annual fee was due and balance now covers it, `ANNUAL_FEE` is deducted immediately and `fee_paid_until` advances 1 year.
- **Edge cases:**
  - Amount `< 10000` or `> 2000000` → refused locally / `400 VALIDATION_FAILED`.
  - If > 5 minutes since librarian login → **Nhập lại mật khẩu** step-up dialog appears before crediting.

### F-23: Catalog management (titles & copies)

- **Summary:** Librarian searches, creates, edits, and deletes titles, and manages physical copies (barcode, 16-hex NFC tag, shelf, `LENDABLE`/`WITHDRAWN`/`LOST`).
- **Demo steps:**
  1. Open tab **Danh mục sách** → click **Thêm đầu sách** → enter valid ISBN (10–17 chars), title, `;`-separated authors/subjects, optional `https://` cover URL → save.
  2. Select the new title → click **Thêm bản sao** → enter barcode (e.g. `SHELF-9001`), click **Đọc tag** (or type a new 16-hex tag like `00000000009904E0`), shelf `B01` → save.
  3. Edit the copy status to `WITHDRAWN`, or try deleting a title that still has copies.
- **Expected result:** Title and copy appear immediately; `GET /api/catalog` version updates for Android offline sync.
- **Edge cases:**
  - Deleting a title that has copies or reservations → refused (`409 CONFLICT`).
  - Changing an on-loan copy's status to `WITHDRAWN` or `LOST` → refused (`409 CONFLICT`).
  - `http://` cover URL or duplicate ISBN/barcode/tag → rejected.

### F-24: Fines tab (global list, filter, pagination, cash payment)

- **Summary:** Librarian views all members' fines across the library filtered by `Chưa thu` / `Đã thu` / `Tất cả` (20/page) and records cash payments.
- **Demo steps:**
  1. Open tab **Tiền phạt** (loads `UNPAID` automatically).
  2. Switch filter dropdown to `Tất cả` / `Đã thu`, paginate with **Trang sau** / **Trang trước**, and click **Ghi nhận đã thu** on an unpaid fine.
- **Expected result:** Fine moves to `Đã thu` with timestamp; member screen updates simultaneously.
- **Edge cases:**
  - Paying the last item on page > 0 automatically steps back one page instead of showing an empty page.

### F-25: Reports tab & Admin tab (`ADMIN` role only)

- **Summary:** Reports tab shows overdue loans, top N popular titles, and top N active members; Admin tab (visible only to `ADMIN`) manages staff accounts and shows read-only loan/fee policy.
- **Demo steps:**
  1. Open tab **Báo cáo** → view overdue loans, run popular titles (`days=30, limit=10`) and active members (`days=30, limit=20`).
  2. Log in as `librarian` → confirm **Quản trị** tab is hidden.
  3. Log in as `admin` → open **Quản trị** → view read-only policy, create a new `LIBRARIAN` account (8+ char password), edit role/active status, and reset a staff password.
- **Expected result:** Creating or resetting a staff account flags `mustChangePassword = true`; deactivating or changing role revokes that staff member's active sessions immediately.
- **Edge cases:**
  - `days` outside `1..365` or `limit` outside `1..100` → rejected locally.
  - Member with `historyEnabled = false` is excluded from active-members report for returned loans.
  - Admin attempting to demote or deactivate their own account → refused (`Không thể tự hạ quyền hoặc tự khóa tài khoản của chính mình`).

---

## Desktop Kiosk (`SHELFTAP_MODE=kiosk`)

### F-26: ATM idle waiting screen & PIN-bound card login (`CARD_PIN`)

- **Summary:** Starts full-focus on `"Mời đặt thẻ thư viện vào đầu đọc"` with no librarian login button; on card insert + right PIN, upgrades the session via `AUTHENTICATE_PIN` (`CARD_PIN`, `amr: ["card","pin"]`).
- **Demo steps** (jCardSim, no reader; one desktop process, see the note under `F-02`):
  1. `SHELFTAP_MODE=desk ./gradlew :desktop:run` (add `SHELFTAP_API=fake` for a UI-only run). Log in as `librarian`, issue a card to **Nguyễn Văn An** with PIN `482913` (`F-01`).
  2. Click **Sang kiosk** in the `Giả lập` bar. The waiting screen shows `"Mời đặt thẻ thư viện vào đầu đọc"` and, with the card in the reader, goes on by itself to the PIN keypad (`F-02`). It has no librarian login: the only way back is **Về máy thủ thư** in the `Giả lập` bar, which exists for a simulated card only.
  3. Tap **4 8 2 9 1 3** on the keypad (or type them) and press **OK**.
- **Expected result:** Status line `"PIN đúng. Xin chào!"`; opens the member screen (`ShelfTap – Thành viên`) with the photo + profile decrypted from the card (**Hồ sơ trên thẻ**), the wallet (**Ví**), fines and loans, and holds an `amr: ["card","pin"]` token in RAM. `audit_log` has `CARD_AUTH` `OK_PIN` for the card (actor = the member) and no `CARD_AUTH` `OK` (the kiosk never makes a plain card login: the server refuses it from a device with no password login, `F-59`).
- **Edge cases:**
  - Card with old applet missing `AUTHENTICATE_PIN` (`6D00`) → refuses session with unsupported-applet error.
  - Waiting screen has NO librarian login button; the only button towards the desk is **Về máy thủ thư** in the `Giả lập` bar, which a real reader never shows (`SHELFTAP_CARD=pcsc`: the bar is hidden and a desk machine is a separate process with `SHELFTAP_MODE=desk`).
  - Pressing **Sang kiosk** or **Về máy thủ thư** ends every session first (librarian token, member session, PIN state on the card): the kiosk after the switch still needs the PIN.
  - **Về máy thủ thư** while the member screen is open revokes the member session (`MEMBER LOGOUT`) and clears the PIN state; after logging in and **Sang kiosk** again the full PIN is asked again.
  - Return on the waiting screen does nothing: the `Giả lập` buttons are not keyboard-focus targets, and **Thẻ trắng mới** always asks **Đồng ý** / **Hủy** before wiping the simulated card.
  - Real reader: the card is in the reader, so start `SHELFTAP_CARD=pcsc SHELFTAP_MODE=kiosk ./gradlew :desktop:run`; nothing above applies.

### F-27: Kiosk profile, photo, loans table & renewal

- **Summary:** Shows member details & photo from the card alongside current loans from the server, highlighting overdue rows in red and offering one-click renewal.
- **Demo steps:**
  1. Reach the kiosk member screen as in `F-26`, then inspect **Hồ sơ trên thẻ** and **Sách đang mượn**.
  2. Click **Gia hạn** on an active loan row (not yet renewed, not overdue, not reserved).
- **Expected result:** Due date extends by 14 days and the **Gia hạn** button disables (`renewals = 1`).
- **Edge cases:**
  - Overdue rows highlight red and fail renewal with `RENEWAL_NOT_ALLOWED`.

### F-28: Kiosk self-checkout & self-return by book tag

- **Summary:** Member borrows and returns books directly at the kiosk using the book tag picker/reader.
- **Demo steps:**
  1. At the kiosk member screen (`F-26`), click **Quét sách để mượn** → select `00000000000104E0` (*Truyện Kiều*).
  2. Click **Trả sách** → select `00000000000104E0`.
- **Expected result:** Borrowed book appears immediately in **Sách đang mượn**; returning removes it (and displays any newly accrued overdue fine in **Tiền phạt**).
- **Edge cases:**
  - Annual fee overdue + low balance → blocks checkout with `"Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách"`, while **Trả sách** still works.
  - Unpaid fine → blocks checkout until paid from balance or at desk.

### F-29: Kiosk wallet, annual fee status, history & simulated QR top-up

- **Summary:** Member views balance, annual fee expiration, and transaction history, and tops up via a modal QR dialog (`10,000`–`2,000,000` VND) with a 10-minute countdown and simulated transfer confirmation.
- **Demo steps:**
  1. At the kiosk member screen (`F-26`), click **Nạp tiền bằng QR**.
  2. Click preset `100.000 đ` (or enter custom amount `50000` and click **Tạo mã QR**).
  3. Observe QR image + 10:00 countdown, then click **Giả lập đã chuyển khoản**.
  4. Click **Lịch sử giao dịch** to inspect `TOPUP_QR` (and `ANNUAL_FEE` if fee was due); close it with **Đóng**.
- **Expected result:** Dialog polls every 2 s, confirms payment, closes/updates **Số dư**, and automatically settles overdue annual fee if balance now covers it.
- **Edge cases:**
  - The amount step has its own **Hủy** (Esc too) that closes the dialog without creating a top-up.
  - Under jCardSim the **Nạp tiền bằng QR** dialog is application-modal, so **Lấy thẻ ra** on the parent window's `Giả lập` bar is blocked until the dialog closes (physical PC/SC removal still closes it). The 60 s kiosk idle timer pauses while it is open.
  - Amount outside `10,000..2,000,000` → rejected; dialog pauses the 60 s kiosk idle timer while open, and closes automatically if the card is removed.

### F-30: Kiosk fine payment from wallet balance

- **Summary:** Member pays unpaid fines directly from their wallet balance after an explicit confirmation prompt.
- **Demo steps:**
  1. At the kiosk member screen (`F-26`) with an unpaid fine and sufficient wallet balance (in `SHELFTAP_API=fake`, or after an overdue return + QR top-up), click **Trả bằng số dư** on the fine row.
  2. Confirm the dialog showing the fine amount and remaining balance with **Đồng ý** (the other button is **Hủy**).
- **Expected result:** Fine status becomes `Đã trả`, balance decreases, `FINE_PAYMENT` appears in wallet history, and borrowing unlocks.
- **Edge cases:**
  - Clicking **Hủy** leaves balance and fine unchanged (all desktop dialog buttons are Vietnamese: **Đồng ý**, **Hủy**, **Đóng**); insufficient balance shows `"Số dư không đủ"`.

### F-31: Kiosk automatic session end (manual, card removal, 60 s idle, block)

- **Summary:** Ends the ATM session, logs out on the server, wipes all on-screen data, shows `"Phiên đã kết thúc, vui lòng lấy thẻ"` for 3 s, and returns to the idle waiting screen.
- **Demo steps:**
  1. Reach the kiosk member screen (`F-26`) and test each trigger separately (after each one click **Lấy thẻ ra**, **Đặt thẻ vào** and enter the PIN again): (a) click **Kết thúc**, (b) click **Lấy thẻ ra** in the `Giả lập` bar, (c) leave the member screen untouched for 60 s (watch countdown `"Phiên tự kết thúc sau N giây"` in the last 15 s).
- **Expected result:** Every trigger closes any open dialogs, wipes profile/photo/loans/fines/wallet, revokes server tokens, and returns to `"Mời đặt thẻ thư viện vào đầu đọc"`.
- **Edge cases:**
  - After **Kết thúc** while the card is still in the reader, kiosk waits until the card is removed (`kioskNeedsRemoval`) before starting a new session.
  - Removing the card during the 3 s `"Phiên đã kết thúc, vui lòng lấy thẻ"` banner returns straight to `"Mời đặt thẻ thư viện vào đầu đọc"`; removing and re-inserting before the banner ends holds `"Vui lòng lấy thẻ ra khỏi đầu đọc rồi đặt lại."` (`kioskNeedsRemoval`).
  - Both 60 s idle timeouts (PIN keypad, member screen) behave the same after a **Sang kiosk** switch (`F-03`).

---

## Staff Web Portal (`/staff/`)

> Open `http://localhost:5173/staff/` locally (or `https://103-188-242-182.sslip.io/staff/` for read-only inspection).

### F-32: Browser cookie-mode login, session persistence & logout

- **Summary:** Staff logs in from a browser using `HttpOnly` refresh cookies (`st_rt`) and memory-only access tokens, surviving full page reloads without exposing tokens to `localStorage` or `sessionStorage`.
- **Demo steps:**
  1. Open `http://localhost:5173/staff/`, enter `librarian` + `$SHELFTAP_DEV_LIBRARIAN_PASSWORD`, click **Đăng nhập**.
  2. Press `F5` / reload the page.
  3. Inspect browser DevTools Application storage (`localStorage` has only `shelftap_staff_device_id`, no refresh/access token; `st_rt` cookie is `HttpOnly`).
  4. Click **Đăng xuất**.
- **Expected result:** Page reload automatically calls `POST /api/auth/refresh` with `st_rt` and stays signed in; **Đăng xuất** clears cookie and memory token and returns to the login form.
- **Edge cases:**
  - Opening `/staff/admin` while logged in as `LIBRARIAN` redirects back to `/staff/members`.

### F-33: Web Members (`Thành viên`) — search, register, edit, suspend, cards, sessions & cash top-up

- **Summary:** Full member lifecycle in browser: masked search, audited full detail, registration, profile edit, suspend/reactivate, card status history, session revocation, and wallet cash top-up.
- **Demo steps:**
  1. On **Thành viên**, search `an.nguyen@shelftap.test` and select **Nguyễn Văn An**.
  2. Expand **Đăng ký thành viên mới** to register a member, or click **Sửa hồ sơ** to edit.
  3. Test **Tạm khóa** / **Mở khóa**, view card status list, click **Đăng xuất mọi thiết bị** on sessions, and top up `50000` in **Ví & phí thường niên**.
- **Expected result:** All changes persist to PostgreSQL; cash top-up triggers the **Xác thực lại mật khẩu** step-up modal if > 5 minutes have passed since login.
- **Edge cases:**
  - Client-side validation catches invalid 12-digit CCCD, future DOB, UTF-8 name `> 64` bytes (card TLV limit), and `< 8`-char initial password before sending.

### F-34: Web Desk Circulation (`Mượn / trả`)

- **Summary:** Browser checkout and return by 16-hex book tag ID, displaying overdue fine assessment and one-click cash fine collection.
- **Demo steps:**
  1. Navigate to **Mượn / trả**, search and select a member.
  2. Enter `00000000000C04E0` in **Cho mượn** and submit.
  3. Enter `00000000000C04E0` in **Trả sách** and submit.
- **Expected result:** Checkout updates the member's loans table; return shows loan details and any fine with **Ghi nhận đã thu**.
- **Edge cases:**
  - Entering lowercase/non-16-hex tag in either **Cho mượn** or **Trả sách** → client normalizes lowercase to uppercase or flags invalid 16-hex format; borrowing without selecting a member is blocked.

### F-35: Web Catalog (`Danh mục sách`)

- **Summary:** Create, edit, and delete titles and manage copies in the browser without hardware tag readers.
- **Demo steps:**
  1. Open **Danh mục sách**, search `Kiều`, inspect copies on the right.
  2. Click **Thêm đầu sách** (authors/subjects separated by `;`), then **Thêm bản sao** / **Sửa bản sao**.
- **Expected result:** Catalog updates immediately and bumps the server catalog snapshot version.
- **Edge cases:**
  - `http://` cover URL → rejected (`Ảnh bìa phải là địa chỉ https://`); deleting title with copies → error banner (`CONFLICT`).

### F-36: Web Fines (`Tiền phạt`) & Reports (`Báo cáo`)

- **Summary:** Browser parity for global paginated fines (`Chưa thu`/`Đã thu`/`Tất cả`) with cash collection, plus overdue/popular/active-member report tabs.
- **Demo steps:**
  1. Open **Tiền phạt** → filter and record payment on an unpaid fine.
  2. Open **Báo cáo** → switch between **Sách quá hạn**, **Sách mượn nhiều**, and **Thành viên mượn nhiều** and adjust days/limit.
- **Expected result:** Tables and status banners update accurately.
- **Edge cases:**
  - `days > 365` or `limit > 100` or `0` → validation error banner.

### F-37: Web Admin (`Quản trị`, `ADMIN` only)

- **Summary:** Browser admin screen for creating/editing/locking/resetting staff accounts and inspecting read-only loan & fee policy.
- **Demo steps:**
  1. Log in as `admin` → open **Quản trị**.
  2. Click **Thêm tài khoản**, create `lib2` (`LIBRARIAN`, 8+ char password).
  3. Edit role/active state or reset password on `lib2`.
- **Expected result:** `lib2` is created with `mustChangePassword = true`; resetting your own `ADMIN` password ends your browser session with `"Đã đổi mật khẩu. Phiên đăng nhập đã kết thúc, vui lòng đăng nhập lại."` and redirects to login.
- **Edge cases:**
  - Self-demotion or self-deactivation → error message (`Không thể tự hạ quyền hoặc tự khóa tài khoản của chính mình`).

### F-38: Staff forced & voluntary password change (`/staff/password`)

- **Summary:** Forces newly created or admin-reset staff to change their password before accessing any portal page, and supports voluntary password changes.
- **Demo steps:**
  1. Log in as `lib2` (created in `F-37`) → forced **Bắt buộc đổi mật khẩu** screen renders on the current route with no sidebar/tabs.
  2. Enter current password and a new 8+ char password twice → submit via **Cập nhật mật khẩu**.
  3. From top bar, click **Đổi mật khẩu** anytime to change again.
- **Expected result:** Forced screen blocks `/staff/members` etc. until password is changed; changing password revokes all other sessions of that staff account.
- **Edge cases:**
  - Clicking **Đăng xuất** on forced screen logs out cleanly; weak/common/username-containing passwords (e.g. `lib2-password-123456`) → `400 PASSWORD_TOO_WEAK`.

### F-65: Web API docs (`API`, `ADMIN` only)

- **Summary:** A Swagger-like view of every server endpoint inside the staff portal. The server generates the OpenAPI document from its controllers (`GET /api/docs/openapi.json`, `ADMIN` only), so the page cannot drift from the code; `server/API.md` stays the contract. The viewer is a small built-in page (no Swagger UI), loaded only when opened.
- **Demo steps:**
  1. Log in as `admin` → open **API** in the top bar (page title **Tài liệu API**).
  2. Type `titles` in **Tìm endpoint** → the list narrows to the matching endpoints; clear it → all groups return.
  3. Click `GET /api/titles` to expand it: parameters, response schema, then under **Thử gọi** fill `q` and click **Gửi yêu cầu**.
  4. Expand `POST /api/titles`: the JSON body box is pre-filled from the schema; **Gửi yêu cầu** stays disabled until the checkbox **Tôi hiểu yêu cầu POST này…** is ticked.
  5. Log in as a `LIBRARIAN` → no **API** item in the top bar; open `/staff/api` directly.
  6. Anonymous check: `curl -sk -o /dev/null -w '%{http_code}' https://localhost:8443/api/docs/openapi.json`.
- **Expected result:** Step 3 shows a green `200`, the time in ms and the pretty-printed JSON page; the call uses the same bearer, refresh and password step-up as the rest of the portal. Step 5 shows `Bạn không có quyền xem trang này.` Step 6 prints `401`; a `LIBRARIAN` or member token gets `403`.
- **Edge cases:**
  - Public endpoints (login, refresh, logout, card challenge/auth, catalog, gate) show **Công khai**; they come from the same list the security chain permits, so the badge cannot disagree with it. Every other endpoint shows **Cần đăng nhập (Bearer JWT)**.
  - **Thử gọi** sends path, query and header parameters and the JSON body. Header parameters such as `Idempotency-Key` (`POST /api/loans`) get an input, and `Idempotency-Key` has a **Tạo mới** button that fills a random UUID. `Authorization`, `Cookie` and other headers the browser or portal owns get no input and are never sent from the form. Invalid JSON → `Nội dung JSON không hợp lệ.` and nothing is sent.
  - Routes registered only under the `dev` profile (`/api/dev/…`) appear only while that profile runs.

---

## Android Member App

### F-39: Welcome, guest browsing, password login & forced password change

- **Summary:** First launch shows the welcome screen with **Bắt đầu** (password login), NFC card login, and **Xem sách mà không cần đăng nhập** (guest catalog); members with `mustChangePassword` are gated at first login.
- **Demo steps:**
  1. Launch ShelfTap on `test34`.
  2. Tap **Xem sách mà không cần đăng nhập** → verify guest banner (`Bạn đang xem với tư cách khách`) and catalog search work, and tapping **Đặt trước** asks to log in.
  3. Tap **Đăng nhập** → sign in with `an.nguyen@shelftap.test` and `$SHELFTAP_DEV_MEMBER_PASSWORD`.
  4. (Optional) Register a new member via Desk/Web (`mustChangePassword=true`) and log in on Android to verify the forced password change screen with live rule checklist (8+ chars, differs, matches).
- **Expected result:** Authenticated home opens **Danh mục** with the full ☰ drawer (`Danh mục`, `Gợi ý`, `Đang mượn`, `Đặt trước`, `Ví`, `Lịch sử đọc`, `Tài khoản`) and floating **Chạm sách để mượn** pill.
- **Edge cases:**
  - Missing CA cert on `test34` → network error / offline screen (`Không kết nối được thư viện`) with **Tìm sách khi không có mạng** fallback.

### F-40: Library card NFC tap login (`mode: CARD`)

- **Summary:** Member taps their dual-interface Java Card to the phone's NFC antenna to sign in without a PIN (`mode: CARD`, trusted-phone checked).
- **Demo steps:**
  1. Sign in once with email + password on the phone (`F-39`) so the device becomes trusted (SEC-119), then log out.
  2. On the login screen, tap **Đăng nhập bằng thẻ thư viện** and hold an active physical ShelfTap Java Card against the phone's NFC reader (needs real hardware; AVD `test34` has no NFC hardware).
- **Expected result:** Phone runs `SELECT`, `GET STATUS`, `AUTHENTICATE` x2, sends `POST /api/cards/{cardId}/auth` (`mode: CARD`), shows 3-step progress (`Đọc thẻ` → `Thư viện xác thực thẻ` → `Đã đăng nhập`), and opens the member session without reading profile or asking PIN.
- **Edge cases:**
  - Tapping a card on a phone that has NOT logged in with that member's password in the last 90 days → `403 DEVICE_NOT_TRUSTED` (`Điện thoại này chưa đăng nhập bằng mật khẩu...`).
  - Moving card away mid-exchange → `Mất kết nối với thẻ`; tapping a non-ShelfTap card → `Đây không phải thẻ thư viện`.
  - Attempting to view **Lịch sử đọc**, **Ví** top-up, or **Thiết bị đã đăng nhập** revocation on a `CARD` session → prompts password **StepUpDialog**.

### F-41: Catalog search (online + offline FTS), subject chips & title detail

- **Summary:** Searches the catalog online (`GET /api/titles`) and automatically falls back to the phone's synced local index (`/api/catalog`) when offline, with subject chips, copy availability on detail screens, and pull-to-refresh on both lists and book detail.
- **Demo steps:**
  1. Browse **Danh mục**, tap a subject chip (e.g. `Văn học Việt Nam`), search `Kiều`, tap **Truyện Kiều**.
  2. Borrow or return a copy externally (via Desk/Web/API), then swipe down (**pull-to-refresh**) on **Danh mục** (and inside **Book Detail**) to fetch live copy counts immediately.
  3. Disable Wi-Fi/mobile data on the emulator (`adb shell svc wifi disable && adb shell svc data disable`), reopen/search or pull to refresh in **Danh mục**, then re-enable connectivity.
- **Expected result:** Online detail shows `Còn X trên Y bản` and opening a book detail refreshes the matching catalog row; pulling down updates subject shelves, the top **Gợi ý** carousel counts, and book detail immediately; offline search returns results from the local snapshot with banner `"Không có mạng: kết quả từ danh mục đã lưu trên máy. Số bản còn sẽ hiện khi có mạng lại."`.
- **Edge cases:**
  - Diacritic-, case-, and `đ`/`Đ`-folded search across titles, authors, and subjects both online and offline (`truyen kieu`, `TRUYEN KIEU`, `nguyen du`, `van hoc viet nam`, `de men`, `tat den`).
  - Pulling to refresh while offline or while the server is unreachable preserves already-loaded catalog lists without crashing.
  - Background stale-refresh on **Danh mục** return triggers after external library changes once past the 60 s window (or immediately after borrowing/reserving on the same phone); pulling down on **Danh mục** refreshes both regular subject shelves and the top **Gợi ý** carousel counts immediately, while Book Detail does not auto-poll while idle on screen or on fast (< 15 s) app resume (pull to refresh for immediate check).
  - Wide/tablet layout shows catalog list and title detail side by side (two-pane).

### F-42: Reservations (reserve & cancel)

- **Summary:** Member reserves a title from its detail screen, tracks `Đang chờ` / `Sẵn sàng nhận` in **Đặt trước** (with pull-to-refresh and refetch on screen return), and can cancel.
- **Demo steps:**
  1. Open a title detail screen and tap **Đặt trước**.
  2. Open **Đặt trước** from the ☰ menu.
  3. Create/promote/cancel a reservation externally (e.g. API return promotes `Đang chờ` → `Sẵn sàng nhận`), swipe down (**pull-to-refresh**) on **Đặt trước**, and verify `Đặt trước -> Danh mục -> Đặt trước` also refetches on return.
  4. Tap **Hủy đặt** → confirm **Hủy đặt trước ...?**.
- **Expected result:** Reservation appears with status chip (`Đang chờ` or `Sẵn sàng nhận`); pull-to-refresh and returning to **Đặt trước** both reflect external updates immediately; cancelling removes/marks it cancelled.
- **Edge cases:**
  - Reserving a title already reserved or currently borrowed by you → disabled/shows `Đã đặt trước hoặc đang mượn` (`ALREADY_RESERVED`).
  - Pulling to refresh a loaded reservation list while offline or when the server is unreachable keeps the existing list on screen with an inline error banner instead of wiping it.

### F-43: NFC book tag self-checkout (`Tự mượn`)

- **Summary:** Member taps **Chạm sách để mượn** and holds a phone against an ISO 15693 (`NfcV`) book tag; the app reads only the 8-byte UID and requests the loan from the server.
- **Demo steps:**
  1. Tap the floating **Chạm sách để mượn** pill (requires a physical phone with NFC + ISO 15693 tag; AVD `test34` has no NFC hardware).
  2. Hold an ISO 15693 tag whose UID matches a copy in DB (e.g. `00000000000104E0`) to the phone.
- **Expected result:** Shows `"Đã đọc nhãn sách"` → `"Đang gửi yêu cầu mượn…"` → green confirmation card with title and due date (+14 days).
- **Edge cases:**
  - Tapping a non-NfcV tag → `Đây không phải thẻ sách của thư viện`.
  - Unpaid fine → red card with shortcut button **Khoản phạt** jumping to **Đang mượn**.
  - Retrying a tap on a book already borrowed by you → `Bạn đang mượn quyển này rồi.`

### F-44: My Loans, renewals & paying unpaid fines from wallet

- **Summary:** Displays active loans, days remaining / overdue status, renewal button, and unpaid fines with in-app wallet payment, supporting pull-to-refresh and automatic refetch when returning to **Đang mượn**.
- **Demo steps:**
  1. Open **Đang mượn** (create a loan via Desk/Web/API first if testing on `test34`), or create/return a loan externally while **Đang mượn** is open, then swipe down (**pull-to-refresh**).
  2. Tap **Gia hạn** on an eligible loan.
  3. With an unpaid fine and sufficient wallet balance, tap **Nộp phạt bằng ví** → confirm dialog.
- **Expected result:** Pull-to-refresh updates the list immediately (spinner turns >= 1 s); renewal updates due date; fine payment deducts wallet balance and clears the unpaid-fine banner.
- **Edge cases:**
  - Logged in via NFC card (`amr=card`) → tapping **Nộp phạt bằng ví** opens the password **StepUpDialog** first (`STEP_UP_REQUIRED`).
  - Insufficient balance → `"Số dư ví không đủ. Hãy nạp thêm tiền ở mục Ví."`.
  - Creating **or returning** a loan externally (via Desk/Web/API) and switching Android tabs `Đang mượn -> Danh mục -> Đang mượn` refreshes the **Đang mượn** list in both directions immediately upon returning to the screen.
  - Rapid double pull-to-refresh deduplicates concurrent requests cleanly with no duplicate rows or crashes.
  - Pulling to refresh while offline (`svc wifi/data disable`) or when `:8443` is stopped keeps the cached loans visible and displays an inline error banner (`Không kết nối được máy chủ. Hãy kiểm tra kết nối mạng.` / `"Can't reach the server. Check your connection."`), recovering cleanly on the next online pull or return.

### F-45: Android Wallet, transactions & simulated QR top-up

- **Summary:** Displays balance, annual fee paid-until date, 20 latest transactions, and QR top-up creation with automatic 3-second polling, plus pull-to-refresh and refetch on returning to **Ví**.
- **Demo steps:**
  1. Open **Ví** from the ☰ menu.
  2. Top up externally (Desk cash top-up or API) and either swipe down (**pull-to-refresh**) on **Ví** or switch `Ví -> Danh mục -> Ví` to see balance & ledger refetch immediately.
  3. Pick preset (e.g. `100.000 ₫`) or type `10000..2000000` and tap **Tạo mã QR nạp tiền**.
  4. Confirm the order via `POST /api/dev/topups/{topupId}/confirm` (`curl` as the same member) while watching the Android screen.
- **Expected result:** Pull-to-refresh and screen return reflect external balance updates immediately; during QR top-up, within 3 seconds the screen detects `PAID`, updates **Số dư hiện tại**, and appends `Nạp tiền QR` to **Lịch sử giao dịch**.
- **Edge cases:**
  - Leaving the screen pauses polling (`LifecycleResumeEffect`); invalid amount `< 10000` or `> 2000000` shows inline error.
  - Card-only session (`amr=card`) → opens password **StepUpDialog** before creating the QR order.
  - Pulling to refresh a loaded **Ví** screen while offline or when the server is unreachable keeps the visible balance and transaction history on screen with an inline error banner and recovers cleanly on the next online pull or return (if initial load failed before data arrived, shows `Không có kết nối` + **Thử lại**).

### F-46: Reading history & privacy toggle (password step-up)

- **Summary:** Shows returned/active borrowing history when enabled (with pull-to-refresh and refetch on returning to **Lịch sử đọc**), and allows opting out (Law 91/2025/QH15) behind a 15-minute password freshness gate.
- **Demo steps:**
  1. Open **Lịch sử đọc** from the ☰ menu (note returned loans after returning a book).
  2. Externally borrow and return a book (Desk/Web/API), then test both swiping down (**pull-to-refresh**) and switching `Lịch sử đọc -> Danh mục -> Lịch sử đọc`.
  3. Open **Tài khoản** → toggle **Lưu lịch sử đọc của tôi** off → confirm, then reopen **Lịch sử đọc**.
- **Expected result:** Newly returned books appear both after pull-to-refresh and automatically upon returning to **Lịch sử đọc**; turning privacy off clears history and unlinks returned loans server-side.
- **Edge cases:**
  - Opening **Lịch sử đọc** or toggling privacy on a card session or a password session older than 15 minutes → shows `"Cần mật khẩu"` step-up screen/dialog; cancelling keeps the existing session unchanged.
  - Pull the list down, or leave **Lịch sử đọc** and come back: a book returned externally joins the list automatically, like **Đang mượn** (a card session that completed step-up password entry once is not asked again on every return).
  - Pulling to refresh while offline or when the server is unreachable keeps already-loaded history visible with an inline banner (`Không kết nối được máy chủ. Hãy kiểm tra kết nối mạng.` / `"Can't reach the server. Check your connection."`, matching **Ví** and **Đang mượn**) instead of wiping to `Không có kết nối`; once back online, the next pull or screen return clears the banner and refreshes the list with no **Thử lại**/**Retry** needed.

### F-47: Personalized book recommendations (on-device)

- **Summary:** Computes title suggestions locally on the phone from loans, reservations, and (only when enabled + password session) reading history, with one-tap dismiss.
- **Demo steps:**
  1. Borrow at least one book (e.g. *Clean Code*, subject `Software engineering` / `Programming`), then open **Gợi ý** from the ☰ menu.
  2. Read the reason badge (`Cùng chủ đề ...` / `Vì bạn đã mượn sách của ...`), tap **Không quan tâm** on one card, or tap a card to open its detail.
- **Expected result:** Suggests related titles (e.g. *The Pragmatic Programmer*) without sending history externally.
- **Edge cases:**
  - On a card session or with history off → banner explains recommendations use active loans only (and offers **Nhập mật khẩu để gợi ý đúng hơn**).

### F-48: Due-date reminders & reservation-ready local notifications

- **Summary:** Schedules local notifications 1 day before a loan's due date (07:30 via `AlarmManager`) and polls ready reservations every 15 minutes (`WorkManager`), with lock-screen title hiding.
- **Demo steps:**
  1. Open **Tài khoản → Thông báo**.
  2. Enable **Nhắc trước hạn trả** (grants `POST_NOTIFICATIONS` on Android 13+) and **Thông báo sách đặt trước sẵn sàng**.
  3. Keep **Ẩn tên sách trên màn khóa** enabled (default) to verify sensitive book titles are redacted on lock screen.
- **Expected result:** Notifications are scheduled locally with no FCM/push server; logging out cancels scheduled reminders.
- **Edge cases:**
  - System notifications disabled for the app → banner shows `"Thông báo của ShelfTap đang bị tắt..."` with **Bật lại** shortcut to system settings.

### F-49: My Data (JSON export & account erasure) and Signed-in Devices

- **Summary:** Lets the member download a full JSON copy of all server-held data, erase their account permanently, and list/revoke active devices.
- **Demo steps:**
  1. Open **Tài khoản → Thiết bị đã đăng nhập** → view devices, tap **Đăng xuất** on another session or **Đăng xuất mọi thiết bị khác**.
  2. Open **Tài khoản → Dữ liệu của tôi** → tap **Tải dữ liệu của tôi** → save `shelftap-du-lieu.json` via Android file picker.
  3. On a test member with 0 loans, 0 unpaid fines, 0 wallet balance, and 0 `wallet_tx` rows, tap **Xóa tài khoản**, enter password, and confirm.
- **Expected result:** Export writes complete JSON (`member`, `currentLoans`, `history`, `reservations`, `fines`, `wallet`, `sessions`, `cards`); erasure deletes PII and signs the app out.
- **Edge cases:**
  - Attempting erasure for `member@shelftap.test` (has seeded `20,000 đ` `TOPUP_CASH` transaction) → refused with `ACCOUNT_HAS_OPEN_ITEMS`.
  - Card session or password older than 15 min → opens **StepUpDialog** first.

### F-50: Biometric lock, inactivity auto-logout & theme toggle

- **Summary:** Protects the Keystore-sealed refresh token behind strong biometric authentication, auto-logs out after 5 minutes of inactivity (including background time), and supports System/Light/Dark themes.
- **Demo steps:**
  1. Open **Tài khoản → Giao diện** → switch between **Theo hệ thống**, **Sáng**, **Tối**.
  2. On an emulator/device with a strong fingerprint enrolled (`Settings → Security → Fingerprint`), open **Tài khoản → Bảo mật → Khóa sinh trắc học** and enable it.
  3. Send the app to background (`Home`), reopen it → unlock with fingerprint.
  4. Leave the app idle for > 5 minutes (`shelftap.inactivityMinutes` default 5) → reopen.
- **Expected result:** Reopening after background shows `"ShelfTap đang khóa"` + biometric prompt; reopening after > 5 min idle forces logout with `"Đã tự đăng xuất"`.
- **Edge cases:**
  - Enrolling a new fingerprint invalidates the biometric-bound Keystore key (`KeyPermanentlyInvalidatedException`), resets the lock, and requires a fresh password/card login (`Vân tay trên máy đã thay đổi`).
  - Without an enrolled strong biometric, **Khóa sinh trắc học** reports `"Điện thoại này chưa đăng ký sinh trắc học đủ mạnh."`.

---

## Accounts, Email Codes & Recovery

Mail goes through Gmail SMTP (`SHELFTAP_SMTP_USER` + `SHELFTAP_SMTP_PASSWORD`, a Google app password requiring 2-Step Verification; revoked if the Google password changes; 500 mails/day limit; sender is the Gmail address) when both are set, else Resend (`RESEND_API_KEY`). Without SMTP values and `RESEND_API_KEY` (local demo, or the public demo before mail settings are added) the server only logs mails: in profile `dev` the log shows the body, so read the code or password from the server console (`./gradlew :server:bootRun`) or `docker compose logs server`, line `mail body (dev profile only)`. With Gmail SMTP set, any recipient gets the mail; Resend's test sender delivers only to the Resend account owner. API contract: `server/API.md` (Self-registration, Password recovery, Mail).

### F-66: Mobile self-registration (email → 6-digit code → password)

- **Summary:** A reader creates an account in the Android app: enters an email, taps **Verify email**, types the 6-digit code from the mail, then chooses a name and password. The account exists only after the password is set; anything failing earlier creates nothing. The new member is a `PUBLIC` reader with `identityVerified = false` and is logged in at once.
- **Demo steps:**
  1. Android: Welcome → register, enter a new email, tap **Verify email**; read the code from the mail (or the server log in profile `dev`), enter it, then enter a full name and a password.
  2. Same flow by API: `curl -sk -X POST -H 'Content-Type: application/json' -d '{"email":"reader@example.test"}' https://localhost:8443/api/register/email` → `202 {"resendAfter":60,"expiresIn":600}`; `POST /api/register/verify {email, code}` → `{registrationToken, expiresIn:900}`; `POST /api/register/complete {registrationToken, fullName, password, deviceId}` → `201 TokenPair`.
  3. Check the row only appears at the last step: `select email, identity_verified, date_of_birth, phone from member where email = 'reader@example.test';` returns nothing after steps 1-2 of the API flow and one row after `complete`.
- **Expected result:** `202` for the email step whether or not the address already has an account (an existing member gets a mail saying so, no code). `GET /api/me` shows `identityVerified: false`, `feePaidUntil` = today, `memberType: PUBLIC`. Audit row `MEMBER_SELF_REGISTER`.
- **Edge cases:**
  - 5 wrong codes burn the code (`400 CODE_INVALID` with `attemptsLeft`, then `400 CODE_EXPIRED`); a code lives 10 minutes; a new code replaces the old; one send a minute and five an hour per email (`429 RATE_LIMITED` + `Retry-After`); the registration token lives 15 minutes and is single use.
  - A weak or short password leaves the token usable (`400 PASSWORD_TOO_WEAK` / `VALIDATION_FAILED`); the email and name count as context words.
  - Mail provider down: `503 MAIL_UNAVAILABLE`, nothing stored, retry at once.

### F-67: Member password change in the app (email code, once per 10 days)

- **Summary:** In the app a member asks for a code by email, then changes the password with the code, the current password and the new one. At most one change in 10 days; the forced first change (`mustChangePassword`) also needs a code but is exempt from the 10-day wait.
- **Demo steps:**
  1. Log in on Android as a member → Account → change password → **Send code**; read the code from the mail.
  2. Enter the code, the current password and a new password (8-128 characters) → submit.
  3. Open the change screen again right away.
  4. API: `POST /api/me/password/code` (Bearer) → `202`; `POST /api/me/password {currentPassword, newPassword, code}` → `204`.
- **Expected result:** Step 2 succeeds, every other session is signed out, `GET /api/me` shows `passwordChangedAt` and `nextPasswordChangeAt` = 10 days later. Step 3 (and `POST /api/me/password/code`) answers `409 PASSWORD_CHANGE_TOO_SOON` with `nextAllowedAt`.
- **Edge cases:**
  - Checks run in order: code (`CODE_INVALID`/`CODE_EXPIRED`), current password (`401 INVALID_CREDENTIALS`, counted by the lockout), 10-day rule, password policy. The code is used up only on success.
  - A card-login session cannot request a code (`403 STEP_UP_REQUIRED`).

### F-68: "Password changed" mail, "Not you?" recovery link and page

- **Summary:** Every password change mails the member the time, the device name and a link "Không phải bạn? Đổi mật khẩu ngay / Not you? Change password now" (`SHELFTAP_PUBLIC_URL/account/recover?token=…`, single use, 7 days). The page, served by the server, bypasses the 10-day rule but proves the mailbox again with a code.
- **Demo steps:**
  1. Do F-67; open the link from the mail (or the log line) in a browser.
  2. Click **Gửi mã / Send code**; the page shows the masked address (for example `a***@gmail.com`). Read the code from the mail.
  3. Enter the code and a new password twice → **Đổi mật khẩu**.
  4. API equivalent: `POST /api/recovery/code {token}` → `202 {…, emailMasked}`; `POST /api/recovery/complete {token, code, newPassword}` → `204`.
- **Expected result:** Step 3 shows "Đã đổi mật khẩu"; every session and trusted device of the member is ended (the app asks to log in again), the login lockout is cleared, a confirmation mail without a link is sent, audit row `PASSWORD_RECOVERY`. The same link again answers `400 RECOVERY_INVALID`.
- **Edge cases:**
  - A wrong code, a weak password or mismatched fields leave the link usable; 5 wrong codes burn the code but not the link.
  - A newer password change replaces the earlier link; the link expires after 7 days.
  - Page CSP is `script-src 'self'` with no inline script; Caddy routes `/account/*` to the server.

### F-72: Forgot password on the Android login screen

- **Summary:** The login screen has **Quên mật khẩu?**. The member enters the email, taps **Gửi mã**, types the 6-digit code from the mail plus a new password (twice), and is sent back to the login with the email prefilled. It ignores the 10-day rule and signs out every device.
- **Demo steps:**
  1. Android: Login → **Quên mật khẩu?** → enter a member email → **Gửi mã**; read the code from the mail (or the server log in profile `dev`).
  2. Enter the code, a new password and its confirmation → submit; log in with the new password.
  3. API: `curl -sk -X POST -H 'Content-Type: application/json' -d '{"email":"member@example.test"}' https://localhost:8443/api/recovery/forgot` → `202 {"resendAfter":60,"expiresIn":600}`; then `POST /api/recovery/forgot/complete {email, code, newPassword}` → `204`.
  4. Repeat step 3 with an address nobody owns.
- **Expected result:** Step 2 succeeds; the old password and every earlier session stop working; a confirmation mail (no link) arrives; audit row `PASSWORD_RECOVERY`. Step 4 returns the identical `202` body and no mail, and `forgot/complete` for it answers `400 CODE_EXPIRED`.
- **Edge cases:**
  - A second send within 60 s, or a sixth in an hour, is `429 RATE_LIMITED` for members and strangers alike.
  - Wrong code → `400 CODE_INVALID` with `attemptsLeft`; 5 burn the code. A weak password leaves the code usable.
  - Mail provider down → `503 MAIL_UNAVAILABLE` (members only; nothing stored).

### F-69: Staff-side creation: generated password, email required, password mailed

- **Summary:** The member form (desk and web) and the staff form (Admin) now require an email and prefill a random 16-character password (CSPRNG, no look-alike characters). The password field is visible with **Sao chép** (copy) and **Tạo lại** (regenerate) buttons; **Tự nhập** clears it for manual entry. The server mails the initial password and, for a member, tells them to change it at first login.
- **Demo steps:**
  1. Web `/staff/` (or desktop desk) → Members → register member; leave the generated password, fill the other fields with a real email → submit.
  2. Admin tab → create staff account with username, email, role; leave the generated password.
  3. Click **Tạo lại** once; click **Tự nhập** and type a password by hand.
  4. Make the mail fail (profile `dev` has no failing mode: use a key-less run with an invalid `RESEND_API_KEY`, or read `emailSent` from the API).
- **Expected result:** The result line reads "Đã gửi mật khẩu tới <email>" (`emailSent: true`); the member or staff logs in with the mailed password and must change it. If the mail failed: "Không gửi được email — hãy đưa mật khẩu cho người dùng" and the password stays visible to copy. API: `POST /api/members` → `201 {memberId, emailSent}`; `POST /api/staff` → `201 StaffItem + {emailSent}`.
- **Edge cases:**
  - Missing or malformed email → `400 VALIDATION_FAILED`; a staff email already used (any letter case) → `409 CONFLICT`; staff created before this feature show no email.
  - A failed mail never undoes the account.

### F-70: Identity verification at the desk (`identityVerified`)

- **Summary:** A member who registered in the app has no date of birth, national ID or phone and cannot borrow until the librarian checks the ID and saves the profile. Desk-created members and every member that existed before are verified.
- **Demo steps:**
  1. Register in the app (F-66) and try to borrow: tap a book tag (**Tự mượn**), or `POST /api/loans {tagId}`.
  2. Desk or web → Members → search the email: the list and the detail show **Chưa xác minh danh tính**; date of birth, national ID and phone read "—".
  3. Edit the member, fill date of birth, CCCD and phone from the ID card → save.
  4. Borrow again.
- **Expected result:** Step 1 answers `403 IDENTITY_NOT_VERIFIED` (also from `POST /api/desk/loans`), checked before the annual fee; reserving, the wallet and the catalog stay open. After step 3 `identityVerified` is true and step 4 works (subject to the annual fee: top up first).
- **Edge cases:**
  - Searching by name or email finds an unverified member; `cccdMasked` is `null` for them.

### F-71: Rich demo data (dev profile seed)

- **Summary:** The dev profile fills the demo database so every screen has something to show: a catalog of real titles with working cover images and several copies each (shelf and tag), sample members with current, overdue and recently returned loans, paid and unpaid fines, waiting and ready reservations, wallet transactions of every kind and top-ups in states PENDING and PAID, plus one self-registered-style member with `identityVerified = false`. It is idempotent: restarting adds nothing twice, and it is safe on a database that already has titles and members.
- **Demo steps:**
  1. Start the server with profile `dev`; open Web → **Báo cáo** (overdue, popular titles, active members) and **Tiền phạt** (unpaid, paid).
  2. Open the catalog in the web portal or the app and scroll: covers load.
  3. Log in to the Android app as the demo member and open My Loans, Reservations, Fines and Wallet.
- **Expected result:** Reports and fines lists are not empty; the demo member's loans include an overdue one; the wallet history shows top-ups, the annual fee and a fine payment.
- **Edge cases:**
  - Seed rows are written directly with back-dated times, so overdue fines can differ by a day from what the nightly job would have charged.

---

## Deploy, CI & In-App Update

### F-51: Production Docker Compose + Caddy edge + APK download page

- **Summary:** Single-VPS production layout (`deploy/compose.yml`, `deploy/Caddyfile`, `deploy/make-env.sh`) runs PostgreSQL, the Spring Boot server on a private Docker network (`SERVER_SSL_ENABLED=false`), and Caddy TLS termination serving `/api/*`, `/actuator/health`, `/staff/`, and `/` APK download page.
- **Demo steps:**
  1. Inspect live VPS download page `https://103-188-242-182.sslip.io/` and `/download/version.json` (`curl -s https://103-188-242-182.sslip.io/download/version.json | jq .`).
  2. Inspect local `deploy/` configuration by running `docker compose -f deploy/compose.yml config` (requires dummy `.env` if validating locally; do not alter the live VPS).
- **Expected result:** Caddy serves HTTPS with `HSTS`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, strict CSP on `/staff/`, `application/vnd.android.package-archive` on `/download/*.apk`, and `Cache-Control: no-cache` on `/download/version.json`.
- **Edge cases:**
  - `deploy/compose.yml` enforces `SHELFTAP_DB_APP_PASSWORD`, `SHELFTAP_PII_KEY`, and `SHELFTAP_DOMAIN` at compose interpolation time so missing secrets abort before replacing a running server.
  - `HEAD /download/shelftap.apk` returns `200` with `content-type: application/vnd.android.package-archive`, `strict-transport-security`, `x-content-type-options: nosniff`, and `referrer-policy: no-referrer`.

### F-52: CI build/test/secret-scan & manual-dispatch deployment

- **Summary:** Pushes and PRs run Gradle tests (`card`, `server`, `desktop`), web `typecheck`/`test`/`build`, Android `assembleDebug`/`testDebugUnitTest`, and `gitleaks`; deploying to VPS runs only via `workflow_dispatch` on `main` through the `production` GitHub environment.
- **Demo steps:**
  1. Run the exact CI verification suite locally:
     ```bash
     ./gradlew :card:test :desktop:test :server:test
     npm --prefix web run typecheck && npm --prefix web test && npm --prefix web run build
     export ANDROID_HOME=/home/cleanse/Android/Sdk # or configure sdk.dir in android/local.properties
     (cd android && ./gradlew assembleDebug testDebugUnitTest)
     ```
- **Expected result:** All unit and Testcontainers integration tests pass; release APK builds require two distinct SPKI pins in `deploy/api-pins.txt` unless `-Pshelftap.allowUnpinnedRelease=true` is passed.
- **Edge cases:**
  - Attempting `(cd android && ./gradlew assembleRelease)` without two pins or `-Pshelftap.allowUnpinnedRelease=true` fails the Gradle build intentionally (SEC-97).
  - Running `./gradlew :card:test :desktop:test` both on a clean checkout AND after running `bash server/scripts/dev-tls.sh` (`Step 1`, with `server/dev-tls/shelftap-dev.crt` present on disk) must pass without dev-CA cert regressions (`HttpLibraryApiTest`).

### F-53: Android in-app self-update (`/download/version.json`)

- **Summary:** Release builds check `/download/version.json` on resume (at most every 6 h) and manually from **Tài khoản → Kiểm tra cập nhật** over the pinned OkHttp client, verifying SHA-256 before launching Android `PackageInstaller`.
- **Demo steps:**
  1. Read the current live release version and download URL from `/download/version.json` (`curl -s https://103-188-242-182.sslip.io/download/version.json | jq .`).
  2. On a release APK built against `https://103-188-242-182.sslip.io/` whose `versionCode` is lower than `versionCode` in `/download/version.json`, open **Tài khoản** and tap **Kiểm tra cập nhật** (note: automatic 6 h check is off in `debug` builds; manual button works if the target server serves `/download/version.json`).
- **Expected result:** Prompts `"Có bản cập nhật <versionName>"` matching `/download/version.json`, downloads to `cacheDir/updates/`, verifies SHA-256 against `version.json`, and invokes system installer (`REQUEST_INSTALL_PACKAGES`).
- **Edge cases:**
  - SHA-256 mismatch → deletes downloaded file and shows `"Tệp cập nhật không khớp chữ ký kiểm tra và đã bị xóa"`.
  - Cross-host or non-relative `url` in `version.json` → rejected.
  - Installed `versionCode < minVersionCode` → update dialog cannot be dismissed (**Để sau** hidden).

---

## Externally Visible Security Mechanisms

### F-54: Account lockout & anti-enumeration login errors

- **Summary:** 5 failed logins in 15 minutes for an `(account, IP)` pair return `423 ACCOUNT_LOCKED` with `Retry-After`; 50 failures across all IPs lock the account globally; wrong password and unknown email return identical `401 INVALID_CREDENTIALS`.
- **Demo steps:**
  1. Send 5 wrong-password `POST /api/auth/login` (or `/api/staff/login`) requests for `binh.tran@shelftap.test`:
     ```bash
     for i in 1 2 3 4 5 6; do
       curl -s -o /tmp/lock-$i.json -w "try $i -> HTTP %{http_code}\n" $CA -X POST "$BASE/api/auth/login" \
         -H 'Content-Type: application/json' \
         -d '{"email":"binh.tran@shelftap.test","password":"wrong-password-12345","deviceId":"44444444-4444-4444-8444-444444444444"}'
       cat /tmp/lock-$i.json; echo ""
     done
     rm -f /tmp/lock-*.json
     ```
- **Expected result:** Tries 1–5 return `401 INVALID_CREDENTIALS`; try 6 returns `423 ACCOUNT_LOCKED` with `Retry-After` header (even if the 6th attempt uses the right password!).
- **Edge cases:**
  - Unknown email (`nobody@shelftap.test`) also locks after 5 tries with the same `401`/`423` responses so existence cannot be probed.

### F-55: Per-route-group & per-caller rate limiting

- **Summary:** Independent rate-limit buckets protect credential routes (`20/min` per IP), public catalog (`120/min` per IP), gate (`300/min` per IP), and authenticated callers (`120/min` per subject) without one group starving another.
- **Demo steps:**
  1. Burst 21 `POST /api/cards/0000000000000001/challenge` calls in one minute from localhost.
  2. Immediately call `GET /api/titles?size=1`.
- **Expected result:** The 21st card challenge returns `429 RATE_LIMITED` with `Retry-After`, while `GET /api/titles` in its separate bucket still returns `200`.
- **Edge cases:**
  - URL-encoded path tricks (e.g. `/api/auth/lo%67in`) are normalized and still hit the `login` bucket.

### F-56: Staff 5-minute step-up re-auth & 15-minute desk idle lock

- **Summary:** Dangerous staff actions (`POST /api/cards`, `PUT /api/cards/*/public-key`, `cash-topup`, `/api/staff/**`) require `auth_time <= 5 minutes` (`403 STEP_UP_REQUIRED`), and the JavaFX desk locks after 15 minutes (`SHELFTAP_DESK_IDLE_MINUTES`) of inactivity.
- **Demo steps:**
  1. Test idle lock quickly by launching desk with `SHELFTAP_DESK_IDLE_MINUTES=1 SHELFTAP_MODE=desk ./gradlew :desktop:run`, logging in, and leaving it idle for 1 minute.
  2. Unlock with the staff password (calls `POST /api/staff/reauth`, renewing `auth_time`), or test `STEP_UP_REQUIRED` after > 5 minutes by attempting a cash top-up in Desk or Web `/staff/`.
- **Expected result:** Desktop hides all tabs and closes open dialogs behind the lock screen; Web shows **Xác thực lại mật khẩu** and Desktop shows **Nhập lại mật khẩu** on `403 STEP_UP_REQUIRED` and retries the action once on success.
- **Edge cases:**
  - Wrong passwords in the lock/step-up prompt count toward the staff account lockout (`F-54`).
  - Cancelling step-up aborts the action without losing the staff session.

### F-57: Member 15-minute password step-up & `CARD` vs `CARD_PIN` privilege split

- **Summary:** Reading history, privacy toggle, session revocation, export, and erasure require a password login (`amr=pwd`) `<= 15 min` old; spending routes (`topups`, `pay-from-balance`, annual fee auto-debit) require `pwd` or `pin` (`CARD_PIN`), rejecting plain NFC `CARD` taps with `403 STEP_UP_REQUIRED`.
- **Demo steps:**
  1. Positive path, `CARD_PIN`: reach the kiosk member screen as in `F-26`, click **Nạp tiền bằng QR**, pick `100.000 đ` and **Giả lập đã chuyển khoản** (`F-29`); with an unpaid fine also **Trả bằng số dư** (`F-30`). Both spending routes answer for the kiosk's `CARD_PIN` token (`audit_log`: `CARD_AUTH` `OK_PIN`, `WALLET_QR_TOPUP`, `FINE_PAY`...).
  2. Plain `CARD` token (an Android NFC tap, `F-40`): `GET /api/me/loans` is allowed; `POST /api/me/topups` and `GET /api/me/history` return `403 STEP_UP_REQUIRED`. A black-box tester cannot mint this token with curl: the signature is made by the card's private key, which never leaves the card (jCardSim included). The server-side proof is `./gradlew :server:test --tests shelftap.server.CardLoginTest`. What curl can check is the refusal: `POST /api/cards/{id}/auth` with a made-up `signature` → `401 CARD_AUTH_FAILED`.
- **Expected result:** Kiosk (`CARD_PIN`) can top up and pay fines while still blocked from reading history (`GET /api/me/history` needs `pwd`); the kiosk screen has no history view at all.
- **Edge cases:**
  - Submitting a `CARD` signature under `mode: "CARD_PIN"` or vice versa fails with `401 CARD_AUTH_FAILED` (domain-separated by `"PIN1"` prefix).

### F-58: Forced password change gate & NIST-aligned password policy

- **Summary:** Accounts with `mustChangePassword=true` are blocked with `403 PASSWORD_CHANGE_REQUIRED` on all routes except profile check, password change, and auth; new passwords must be `8..128` characters and pass context/pattern/blocklist checks (`common-passwords.txt`).
- **Demo steps:**
  1. Register a member via Desk/Web with a valid 8+ char initial password (e.g. `correct-maple-4829-river`).
  2. Log in via `POST /api/auth/login` (`mustChangePassword: true`), then call `GET /api/me/loans` → returns `403 PASSWORD_CHANGE_REQUIRED`.
  3. Try `POST /api/me/password` with `"passwordpassword"` (blocklisted), `"aaaaaaaaaaaaaaa"` (repeating), or `"annguyen123456789"` / `"shelftap123456789"` (context words).
- **Expected result:** Weak passwords return `400 PASSWORD_TOO_WEAK` (or `400 VALIDATION_FAILED` if `< 8` chars); changing to a strong passphrase clears `mustChangePassword` and revokes all other sessions.
- **Edge cases:**
  - Card-login tokens (`amr=card`) bypass `PASSWORD_CHANGE_REQUIRED` for kiosk circulation/wallet routes (`GET /api/me`, loans, returns, wallet, topups, card block).

### F-59: Trusted device enforcement for plain NFC card tap (`DEVICE_NOT_TRUSTED`)

- **Summary:** Plain NFC card login (`mode: CARD`) succeeds only from a `deviceId` where that member logged in with a password within the last 90 days (SEC-119).
- **Demo steps:**
  0. Positive path for `CARD_PIN`: do `F-26`. The kiosk never makes a member password login, yet it gets its `CARD_PIN` token and the member screen opens: `audit_log` `CARD_AUTH` `OK_PIN`, no `DENIED_UNTRUSTED_DEVICE`.
  1. After issuing a card for `an.nguyen@shelftap.test`, call `POST /api/cards/{cardId}/challenge` and sign with the card, then call `POST /api/cards/{cardId}/auth` (`mode: "CARD"`) using a brand-new `deviceId` UUID that has never done a password login.
  2. Repeat using a `deviceId` that previously logged in via `POST /api/auth/login`.
  3. Revoke that device via `DELETE /api/me/sessions/{id}` (or change password from another device) and try `mode: "CARD"` again on the first `deviceId`.
  Steps 1–3 need the card's own signature over the nonce; the private key never leaves the card (jCardSim included), so curl alone cannot do them. Do them with a real phone and card (`F-40`, `F-39` for the password login) or read the automated proof: `./gradlew :server:test --tests shelftap.server.CardLoginTest` (the `DEVICE_NOT_TRUSTED` cases, and `theTrustLapsesNinetyDaysAfterTheLastPasswordLogin`).
- **Expected result:** Step 1 returns `403 DEVICE_NOT_TRUSTED` (and logs `CARD_AUTH` `DENIED_UNTRUSTED_DEVICE`); step 2 returns `200 TokenPair`; step 3 removes device trust so `mode: "CARD"` returns `403 DEVICE_NOT_TRUSTED` again.
- **Edge cases:**
  - `mode: "CARD_PIN"` (kiosk with verified PIN) does NOT require `trusted_device`.
  - Wrong signature on an untrusted device returns `401 CARD_AUTH_FAILED` (device trust is checked only after signature verification).

### F-60: Token rotation, reuse revocation, 5-session cap & immediate access-token denial

- **Summary:** Refresh tokens are single-use SHA-256 hashes; reusing a retired refresh token revokes the entire family; max 5 concurrent member sessions; revoking a session rejects its JWT access token immediately (`SessionRevokedFilter`).
- **Demo steps:**
  1. Log in as a member 6 times with 6 distinct `deviceId`s, saving the 1st access token `AT_1`.
  2. Call `GET /api/me` with `AT_1` immediately after the 6th login.
- **Expected result:** 6th login evicts the 1st session; `AT_1` immediately returns `401 TOKEN_INVALID` without waiting 15 minutes.
- **Edge cases:**
  - Access tokens (including forged HS256 JWTs signed with the real HMAC key) with altered `typ` (e.g. `JWT` instead of `at+jwt`) or wrong `aud` (not `shelftap-api`) → `401 TOKEN_INVALID`.

### F-61: Web cookie-mode CSRF/Origin checks & server security headers

- **Summary:** Browser cookie endpoints require `X-ShelfTap-Client: web` plus exact `Origin` matching `SHELFTAP_WEB_ORIGIN`; responses carry strict security headers (`nosniff`, `DENY`, `default-src 'none'`, `no-referrer`, `HSTS`).
- **Demo steps:**
  1. Call `POST /api/staff/login` with `X-ShelfTap-Client: web` and `Origin: https://evil.example` (or omit `Origin`):
     ```bash
     curl -si $CA -X POST "$BASE/api/staff/login" -H 'Content-Type: application/json' \
       -H 'X-ShelfTap-Client: web' -H 'Origin: https://evil.example' \
       -d "{\"username\":\"librarian\",\"password\":\"$SHELFTAP_DEV_LIBRARIAN_PASSWORD\",\"deviceId\":\"11111111-1111-4111-8111-111111111111\"}"
     ```
- **Expected result:** Returns `403 FORBIDDEN` and sets no cookie; valid responses include `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`.
- **Edge cases:**
  - Sending a member's refresh token inside the `st_rt` cookie to `POST /api/auth/refresh` with `X-ShelfTap-Client: web` → rejected as `401 TOKEN_INVALID`.

### F-62: SPKI certificate pinning (Android release & Desktop)

- **Summary:** Android release builds and desktop (`SHELFTAP_API_PINS`) pin the server's SPKI SHA-256 plus an offline backup pin (`deploy/api-pins.txt`), rejecting any other certificate even if signed by a trusted CA.
- **Demo steps:**
  1. Launch desktop with a wrong SPKI pin against the local server:
     ```bash
     SHELFTAP_API_PINS="sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=" SHELFTAP_MODE=desk ./gradlew :desktop:run
     ```
  2. Try logging in as `librarian`.
- **Expected result:** TLS handshake fails with a pin mismatch error before credentials are accepted.
- **Edge cases:**
  - Malformed pin format (not `sha256/<44-base64>=`) stops desktop/Android release startup immediately rather than silently disabling pinning.

### F-63: Android app platform hardening (`FLAG_SECURE`, backups off, foreground NFC, integrity signal)

- **Summary:** Blocks screenshots/screen recordings and Recents thumbnails (`FLAG_SECURE`), disables ADB/cloud backups (`allowBackup=false`), limits NFC to foreground resumed screens, and reports `X-Device-Integrity` (`emulator`, `debugger`, etc.) as a non-blocking warning banner.
- **Demo steps:**
  1. On `test34`, attempt a screenshot while ShelfTap is open (`adb exec-out screencap -p > /tmp/test.png` or emulator screenshot button) and open Android Recents.
  2. Log in on `test34` (emulator) and observe the top warning banner.
  3. Attempt `adb backup shelftap.android`.
- **Expected result:** Screenshot is blocked/black or fails; Recents thumbnail is blank; emulator displays `Cảnh báo thiết bị: ...` banner while still allowing full functionality (and sends `X-Device-Integrity` to `audit_log`); backup yields empty/blocked.
- **Edge cases:**
  - Password `StepUpDialog` and erase confirmation dialogs explicitly set `SecureFlagPolicy.SecureOn` so screenshots remain blocked over modals too.

### F-64: Database least-privilege (`AppDbRole`) & CCCD encryption at rest

- **Summary:** Flyway migrates as DB owner (`SHELFTAP_DB_USER`), while runtime connections (when `SHELFTAP_DB_APP_USER` is configured, as in `deploy/compose.yml`) run as a rows-only role that cannot `DDL`, `TRUNCATE`, or bypass triggers; CCCD is stored as AES-256-GCM ciphertext + HMAC-SHA-256 blind index.
- **Demo steps:**
  ```bash
  docker compose --env-file server/.env -f server/compose.yaml exec -T db psql -U shelftap -d shelftap -c \
    "select email, left(encode(cccd_enc, 'hex'), 24) as cccd_cipher_prefix, left(encode(cccd_idx, 'hex'), 16) as blind_idx from member limit 5;"
  ```
- **Expected result:** `cccd_enc` holds ciphertext (not plaintext digits), `cccd_idx` holds the keyed HMAC blind index for uniqueness/exact staff lookup, and `AppDbRoleTest` (`./gradlew :server:test --tests '*AppDbRoleTest'`) verifies the runtime role cannot drop tables or disable triggers.
- **Edge cases:**
  - Starting the server without `SHELFTAP_PII_KEY` (or any required 32-byte Base64 secret) fails startup immediately.
