# Mobile app security: source of truth

Everything about protecting ShelfTap lives here. `EVIDENCE.md` is the proof file: every mechanism has an id (SEC-nn), a status, a code path:line at `main@6da6f4d`, the tests that prove it, the threat it stops, the reason it was chosen and how it works. This README summarises it and adds nothing that is not there.

The threat model (assets, attackers, 47 threats with their status, draft 2 of 2026-12-08, and what to fix next) is in [threat-model.md](threat-model.md).

## Group links

- Group sheet (function description and security mechanisms): https://docs.google.com/spreadsheets/d/158fRTBiC3M0qO0SwRn_-uhCzyg1NfNPU/edit?usp=sharing&ouid=116178545089263203221&rtpof=true&sd=true

## Scope

- Secure storage (Keystore/Keychain), transport security, platform hardening, anti-tampering.
- Key rule: the member app never holds a tag password and never decides whether a book may leave. It only requests a loan; the server records it, and the gate or staff kiosk checks loan status with the server.
- Legal basis: Law 91/2025/QH15 and NĐ 356/2025/NĐ-CP, in force from 2026-01-01; Decree 13/2023 expired on that date. Reading history is assessed against NĐ 356/2025 Điều 4 khoản 1 (sensitive personal data); clause analysis in `security/phan-tich-du-lieu-ma-hoa.md` §2 (EVIDENCE finding F-1). The live citations of the old decree in code, UI and spec were replaced (SEC-83); only the applied migration `V1__schema.sql:59` keeps its old comment.

## Status of the evidence

Audit of 2026-12-08 at `main@6da6f4d`. The security-hardening branch was merged after this audit; `EVIDENCE.md` lists what it added as SEC-84 to SEC-99 in an addendum, with its own test run. Addendum 3 (2026-12-15, audit round 1: S1 partly, S2, S3 without a second factor, S4, S5, S6, S14, S18 and the docs half of S7) adds SEC-105 to SEC-116 below, with tests that ran green in this branch (card 23/23, server 264/264); rows SEC-105 to SEC-114 are VERIFIED, SEC-115 IMPLEMENTED and SEC-116 a KNOWN LIMIT for what was deferred. Addendum 2 (2026-12-15) adds the demo deployment as SEC-100 to SEC-104 and moves SEC-65 and SEC-82 to IMPLEMENTED; those rows were checked by hand, not by tests. Status words: VERIFIED (code plus a named test that ran green), IMPLEMENTED (code, no test), PARTIAL, PLANNED, KNOWN LIMIT.

| Status | Rows |
|---|---|
| VERIFIED | 79 (54 audited + 13 in the addendum + 10 from addendum 3 + SEC-118, SEC-119) |
| IMPLEMENTED | 31 (20 + 2 + 6 from addendum 2 + 1 from addendum 3 + SEC-117, SEC-120) |
| PARTIAL | 6 (3 + 1 + SEC-79 since 2026-12-15 + SEC-81) |
| KNOWN LIMIT | 2 (SEC-104, SEC-116) |
| PLANNED | 2 |
| **Total** | **120** (83 + 16 + 5 + 12 + 4) |

Test runs, all fresh and green: card 17/17, server 123/123, desktop 155/162 (7 UI tests skipped: headless JRE), Android unit 127/127. Logs: `evidence/test-runs/`. Addendum run after the merge: server 198/198, Android unit 167/167. Android instrumented tests were not run. Re-run commands are at the end of this file.

## Functions and their mechanisms

One row per function, ready to copy into the group sheet. The two columns match the sheet's headers. Each row ends with its evidence ids and their status.

| Mô tả chức năng | Các cơ chế bảo mật tích hợp |
|---|---|
| **Password login (Android).** The member logs in with email and password and gets a session. | Password hashed with Argon2id (19 MiB, 2 passes, 1 lane), never stored in clear. A wrong password and an unknown email return the same error, and an unknown email costs the same work as a wrong password. The login name locks for 15 minutes after 5 failed tries (HTTP 423), and each IP is limited on the credential endpoints (HTTP 429 with `Retry-After`). The server listens on HTTPS only (TLS 1.3 and 1.2); the app refuses cleartext and uses TLS 1.2/1.3 only. Evidence: SEC-01 (VERIFIED), SEC-02 (VERIFIED), SEC-03 (IMPLEMENTED), SEC-04 (VERIFIED), SEC-05 (VERIFIED), SEC-34 (IMPLEMENTED), SEC-66 (IMPLEMENTED). |
| **Session and tokens.** The app stays logged in without asking for the password again. | Access token: HS256 JWT, 15 minutes, only HS256 accepted, kept in memory. Refresh token: 256 random bits, stored on the server only as a SHA-256 hash, rotated on every use, bound to the device ID; reusing a retired token revokes the whole family. Logout revokes the family. On the phone the refresh token is sealed with AES-256-GCM under a non-exportable Android Keystore key (StrongBox when present). An optional biometric lock guards the key, and the app signs out after a period of inactivity. Evidence: SEC-06 (VERIFIED), SEC-07 (VERIFIED), SEC-08 (VERIFIED), SEC-53 (VERIFIED), SEC-54 (IMPLEMENTED), SEC-55 (PARTIAL), SEC-56 (VERIFIED), SEC-57 (PARTIAL), SEC-58 (IMPLEMENTED). |
| **Card login over NFC (Android).** The member taps the library card to the phone to log in. | RSA-2048 challenge-response: the server issues a 32-byte single-use nonce valid 60 s and bound to the card ID; the card signs SHA-256(cardId ‖ nonce) with a key generated on the chip, and the server verifies it with the registered public key. Blocked, lost and revoked cards are refused and their sessions end. The phone sends no PIN, and the applet refuses every command except status, authenticate and public key over contactless (`6986`); that refusal is IMPLEMENTED only, because jCardSim cannot simulate contactless. The token records `amr=card`. Evidence: SEC-14 (VERIFIED), SEC-15 (VERIFIED), SEC-16 (VERIFIED), SEC-17 (VERIFIED), SEC-49 (VERIFIED), SEC-52 (IMPLEMENTED), SEC-59 (VERIFIED). |
| **First login and password change.** Staff create the account, and the member must set a new password. | Members cannot self-register. Every new account has `mustChangePassword`: until it changes, password sessions get 403 on everything except `GET /api/me` and the change itself (the flag is read from the database on each call). The change needs the current password, a new one of at least 10 characters that differs, and ends every other session. Evidence: SEC-09 (VERIFIED), SEC-10 (VERIFIED). |
| **Catalog search and title details.** Anyone, even a guest, searches books and sees availability. | Read-only public endpoints. Bind parameters, a page-size cap and a 16 KB body cap; uniform `problem+json` errors without internals; random UUID IDs. The catalog copy for offline search (`GET /api/catalog`) is the same public data without availability: read-only, at most 5000 titles per chunk, keyset by id, fetched by the app without a token, and the copy on the phone holds nothing about the member. Evidence: SEC-29 (VERIFIED), SEC-30 (VERIFIED). |
| **Self-checkout by tapping a book tag.** The member taps the book's NFC tag, and the server records the loan. | The app reads only the tag UID and sends a loan request; the code has no tag write or password command. The server decides inside one transaction with row locks (member, then copy) and a unique index allowing one open loan per copy: lendable copy, active membership, annual fee not due, no unpaid fine, limit of 5, reservation holds. Every loan and denial is audit-logged with the actor, IP and device ID. Evidence: SEC-22 (VERIFIED), SEC-26 (VERIFIED), SEC-60 (IMPLEMENTED). |
| **My loans, renewals and fines.** The member sees current loans and fines and renews a loan. | Role `MEMBER`. Every object is looked up with the ID from the token; someone else's loan answers 404. Renewal policy (one renewal, none if overdue or reserved by someone else) is decided on the server. Evidence: SEC-11 (VERIFIED), SEC-12 (VERIFIED), SEC-23 (VERIFIED). |
| **Reservations.** The member reserves a title or cancels a reservation. | Ownership checks as above; one open reservation per member and title (unique index); actions are audit-logged. Evidence: SEC-12 (VERIFIED), SEC-23 (VERIFIED), SEC-26 (VERIFIED). |
| **Reading history and privacy setting.** The member sees past loans and can turn history off. | Reading history is personal data and can reveal sensitive categories by inference (see the correction below). A card-login session cannot read it or change the setting: the server answers `STEP_UP_REQUIRED` until the member logs in with a password. History off hides it and unlinks what is stored; returned loans lose the member link after 365 days; a loan with an unpaid fine keeps the link until paid. The whole app window sets `FLAG_SECURE` (no screenshots, blank recents thumbnail). Evidence: SEC-13 (VERIFIED), SEC-27 (VERIFIED), SEC-63 (IMPLEMENTED). |
| **Due-date reminders (Android).** The phone reminds the member the day before a loan falls due. | Worked out on the phone from the loan list the server already returns; no server sends anything and no third-party push service is used. Off by default; one inexact alarm per due day; nothing is set when notifications are not allowed; alarms are cancelled when the setting is off or the session ends. The lock-screen notification is private with a public version that only says a book is due, and the receiver is not exported. Evidence: SEC-68 (VERIFIED), SEC-69 (IMPLEMENTED). |
| **Book suggestions (Android).** The app suggests titles. | Computed on the phone from loans, reservations and, only when history is on and the login is a password login, history. With history off the history endpoint is never called; everything is cleared when the session ends. Evidence: SEC-70 (VERIFIED). |
| **Gate check (simulated gate).** The gate asks whether a tagged book is on loan. | A device key in the `X-Gate-Key` header, compared in constant time and read from an environment variable; the answer is only the tag ID and a yes/no; bad keys are audited. Evidence: SEC-25 (VERIFIED). |
| **Staff: register member, issue card, mark card lost/revoked.** Used by the desktop app. | Separate staff login with `LIBRARIAN`/`ADMIN` roles. The card admin key is `HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)` truncated to 16 bytes, derived on demand and never stored; `K_master` exists only in the server environment. A card's public key is write-once (`KEY_ALREADY_REGISTERED`). Issuing a new card revokes the member's active and blocked cards. A card leaving ACTIVE ends every session started from it. Every card action is audit-logged. Evidence: SEC-10 (VERIFIED), SEC-11 (VERIFIED), SEC-15 (VERIFIED), SEC-16 (VERIFIED), SEC-17 (VERIFIED), SEC-18 (VERIFIED), SEC-26 (VERIFIED). |
| **Staff: search members, view a member and their cards (desktop).** The librarian finds a member and opens the full record. | Staff roles only. The search list shows the national ID masked and no phone or date of birth; a CCCD or phone number matches only when typed in full; wildcards are escaped and bound as parameters; page size and query length are capped. Every detail read is audited (`MEMBER_VIEW`), and the detail never includes loans or history. Evidence: SEC-28 (VERIFIED), SEC-24 (VERIFIED). |
| **Staff: unlock a card and reset its PIN (desktop, C4).** After three wrong PINs the desk logs in as admin on the card and resets the PIN. | The card gives a single-use 16-byte challenge; the server answers `AES-128-ECB(K_admin, challenge)` only to staff and only for an ACTIVE or BLOCKED card; each request is audited with the staff ID, denials included (`CARD_ADMIN_AUTH`). The PIN is never sent to the server and no column holds one. Evidence: SEC-19 (VERIFIED), SEC-20 (VERIFIED), SEC-50 (VERIFIED). |
| **Kiosk circulation.** The member authenticates the card at the desktop kiosk (C7, then PIN) to borrow, renew, return and check fines. | C7 runs before the PIN is asked; revoked or forged cards fail at once. Member tokens (`amr=card`) are kept only in memory and revoked on logout. TLS with hostname verification stays on (`DevTrust`). For card tokens the server exempts the kiosk circulation routes from the password-change gate, while history and privacy still need a password login. Three wrong PINs block the card on the chip and the kiosk reports it to the server. Evidence: SEC-09 (VERIFIED), SEC-13 (VERIFIED), SEC-44 (VERIFIED), SEC-72 (VERIFIED), SEC-73 (VERIFIED), SEC-74 (VERIFIED), SEC-75 (VERIFIED). |
| **Staff: desk circulation, member loans and fines, fine payment.** Librarian checks books out and in by tag and records fine payment. | Staff roles only; loans and fines are read through dedicated audited endpoints (`MEMBER_LOANS_VIEW`, `MEMBER_FINES_VIEW`); desk checkout and return reuse the same server-side policy and locks; paying a fine locks the fine row and refuses a second payment (409). Evidence: SEC-22 (VERIFIED), SEC-24 (VERIFIED). |
| **Wallet, annual fee and QR top-up.** The member tops up by QR at the kiosk, the annual fee is deducted, fines are paid from the balance, and the librarian takes cash top-ups. | The card never stores money, so a cloned or rolled-back chip cannot create a balance. The balance is `member.balance_vnd` on the server; debits refuse a negative balance and every change writes one `wallet_tx` row. The row lock, the database `CHECK` constraints and the append-only trigger are built but not covered by a race or SQL test (SEC-37 PARTIAL, SEC-38 IMPLEMENTED). Top-ups: 10.000..2.000.000 VND, 10-minute expiry, confirming twice credits once, someone else's order answers 404. Fines paid from the balance are the member's own only. Cash top-ups are staff-only and audited. Evidence: SEC-35 (IMPLEMENTED), SEC-36 (VERIFIED), SEC-37 (PARTIAL), SEC-38 (IMPLEMENTED), SEC-39 (VERIFIED), SEC-40 (VERIFIED), SEC-41 (VERIFIED), SEC-43 (VERIFIED). |
| **Simulated QR top-up confirmation.** Stands in for the bank's callback during demos. | The endpoint exists only under Spring profile `dev` (IMPLEMENTED, no test calls the route). A real deployment needs a gateway webhook with an HMAC signature, amount and order check and idempotency (PLANNED). Evidence: SEC-42 (IMPLEMENTED), SEC-78 (PLANNED). |
| **Kiosk reports a blocked card.** After three wrong PINs the kiosk tells the server, with no librarian logged in. | The server resolves the card from the session's refresh family and never takes a card ID from the client; only `amr=card` tokens; only an ACTIVE card changes to BLOCKED; its tokens are revoked; audited as `CARD_STATUS` with actor MEMBER. It cannot unblock. Evidence: SEC-21 (VERIFIED), SEC-75 (VERIFIED). |
| **ATM-style kiosk session (desktop).** The session starts when the card is inserted and ends when it is removed. | Ends on card removal, **Kết thúc**, 60 s idle, card blocked or replaced; then logs out on the server and wipes profile, photo, wallet and loan tables from the screen. Fine payment asks for confirmation first. Only the QR top-up dialog pauses the idle timer. This is IMPLEMENTED, not VERIFIED: its UI tests were skipped on this headless JRE. The idle end and the confirmation are client behaviour. Evidence: SEC-76 (IMPLEMENTED), SEC-41 (VERIFIED). |
| **Smart card (applet).** The library card. | PIN with 3 tries (`63Cx`, then `6983`), 6 digits only, weak PINs rejected by the desktop. Profile and photo are stored AES-128-CBC encrypted and readable only after the PIN; the random data key exists only as two wrapped copies (under a PIN-derived key and under the admin key). The RSA-2048 key pair is generated on the card and no command exports the private key. Session state is cleared on select and deselect. Encryption at rest is IMPLEMENTED (jCardSim cannot dump EEPROM). Evidence: SEC-44 (VERIFIED), SEC-45 (VERIFIED), SEC-46 (VERIFIED), SEC-47 (VERIFIED), SEC-48 (IMPLEMENTED), SEC-49 (VERIFIED), SEC-50 (VERIFIED), SEC-51 (VERIFIED). |
| **App protection (whole Android app).** Hardening that covers every screen. | Backups and device transfer disabled, cleartext off, only the launcher activity exported, NFC read only in the foreground, `FLAG_SECURE`, tapjacking filter, R8 shrink and log stripping. Release builds from CI are pinned to the demo server's own key plus an offline backup key (`deploy/api-pins.txt`, SEC-120). Root, emulator, debugger and signature checks produce flags that are shown and sent in `X-Device-Integrity` on login, refresh and card-auth; the app warns and never decides on them. Evidence: SEC-61 (IMPLEMENTED), SEC-62 (IMPLEMENTED), SEC-63 (IMPLEMENTED), SEC-64 (IMPLEMENTED), SEC-65 (IMPLEMENTED), SEC-66 (IMPLEMENTED), SEC-67 (VERIFIED), SEC-71 (IMPLEMENTED). |
| **Signed-in devices (Android).** The member sees every session and ends one or all others. | The list shows device name, login method and times; ending a session refuses its access token at once, not after 15 minutes. At most 5 sessions per member, and a session ends 90 days after login. Ending sessions needs a password login from the last 15 minutes; a card session may only look. Staff can list and end a member's sessions. Evidence: SEC-84 (VERIFIED), SEC-85 (VERIFIED), SEC-86 (VERIFIED), SEC-87 (VERIFIED). |
| **My data (Android).** The member downloads everything the server keeps and can erase the account. | The export holds profile, loans, history (when on), reservations, fines, the whole wallet ledger, top-ups, sessions and cards, and is audited. Erasure needs the password and a fresh login, and is refused while a book is out, a fine is unpaid, or the wallet has a balance or any transaction. Evidence: SEC-92 (VERIFIED), SEC-93 (VERIFIED). |
| **Staff: suspend or reactivate a member.** | Staff only; suspending ends every session at once and blocks borrowing, renewing and reserving; audited (`MEMBER_STATUS`). Evidence: SEC-91 (VERIFIED). |
| **Server platform (backs every function).** | HTTPS only on 8443, TLS 1.3/1.2. HSTS, `nosniff`, frame deny, `default-src 'none'` CSP, no-referrer, no-store; CORS and CSRF off because the API is stateless bearer-token; actuator exposes health only. Secrets come from environment variables and the server refuses to start without them. Every auth, card, circulation, wallet and staff-read action is written to an append-only audit log. Evidence: SEC-26 (VERIFIED), SEC-29 (VERIFIED), SEC-30 (VERIFIED), SEC-31 (VERIFIED), SEC-32 (VERIFIED), SEC-33 (VERIFIED), SEC-34 (IMPLEMENTED). |
| **Deployment: demo server, HTTPS and APK download.** One VPS runs the server, PostgreSQL and Caddy at `https://103-188-242-182.sslip.io`; members download the APK from the same site, and CI deploys `main` only when someone starts the deploy by hand (`deploy/README.md`, SEC-117). | SSH by key only, a separate CI user, firewall open on 22/80/443 only, server and database on a private network. Caddy holds a Let's Encrypt certificate, redirects HTTP to HTTPS and forwards only the API and health; the server trusts forwarded client addresses from Caddy alone. The release APK is signed with a key kept out of the repo and pinned to the server's own key (Caddy keeps it across renewals) and an offline backup key (SEC-120). Server secrets are generated on the VPS and never committed; nightly database dumps are kept 14 days. The demo runs the dev profile (demo accounts, simulated top-up): made-up data only (KNOWN LIMIT). Evidence: SEC-82 (IMPLEMENTED), SEC-100 (IMPLEMENTED), SEC-101 (IMPLEMENTED), SEC-102 (IMPLEMENTED), SEC-103 (IMPLEMENTED), SEC-104 (KNOWN LIMIT). |
| **Staff web UI login (browser).** Librarians and admins sign in from a browser at the same origin as the API. | Cookie mode, staff only: with `X-ShelfTap-Client: web` the refresh token is an `HttpOnly; Secure; SameSite=Strict; Path=/api/auth` cookie and never appears in a response body or in JavaScript; the access token stays in page memory. The three cookie routes (login, refresh, logout) refuse (403) any request without the header and an `Origin` equal to `shelftap.web-origin`, so a forged cross-site request has nothing to ride on. Rotation, reuse detection and the device check are unchanged. A member's token presented in the cookie is invalid and untouched. Evidence: SEC-105 (VERIFIED). |
| **Staff sessions, step-up and first password.** Staff stay signed in for a working day, and the dangerous actions ask for the password again. | A staff refresh token idles out after 12 hours and a session ends 24 hours after its login (members keep 30/90 days). Creating or editing staff, resetting a staff password, issuing a card, registering a card key and a cash top-up need a password login no older than 5 minutes: the filter answers `STEP_UP_REQUIRED` and the client calls `POST /api/staff/reauth` (wrong passwords count toward the same lockout). An account an admin created or reset has `mustChangePassword`: it can only read `/api/staff/me`, change its own password and use `/api/auth` until it does; the change ends the account's other sessions. There is no second factor (the owner's decision; password re-entry is not 2FA). Evidence: SEC-106 (VERIFIED), SEC-107 (VERIFIED), SEC-108 (VERIFIED). |
| **API docs (admin only).** The staff web portal's **API** page reads a generated OpenAPI document. | `GET /api/docs/**` needs the `ADMIN` role (401 without a token, 403 for `LIBRARIAN` and `MEMBER`), and only the JSON is served, no UI, nothing public. The web page is hidden from librarians and shows "not allowed" on a direct URL, but the server rule is the control. Evidence: `ApiDocsTest`. |
| **Kiosk login with PIN proof.** The member taps the card at the desktop kiosk and enters the PIN, and the server learns that the PIN was entered. | New applet command AUTHENTICATE PIN (contact only) signs SHA-256("PIN1" ‖ cardId ‖ nonce) and answers `6982` until VERIFY PIN ran in the same card session; `POST /api/cards/{id}/auth` with `mode: "CARD_PIN"` verifies that message and issues `amr: ["card","pin"]`. A plain tap signature never verifies as a PIN one and the other way round. Spending (top-up, paying a fine from the wallet, the annual fee at login) needs `pwd` or `pin`; a tap alone (the Android NFC login, a skimmed card) can still borrow, return, renew and reserve but cannot spend. Evidence: SEC-109 (VERIFIED), SEC-110 (VERIFIED). |

## Where each mechanism lives

Generated from `EVIDENCE.md`; paths are relative to the repo root and lines are at `6da6f4d`. Open `EVIDENCE.md` for all references and the tests.

| Id | Mechanism | Status | Main code reference |
|---|---|---|---|
| SEC-01 | Password login: password storage | VERIFIED | `server/src/main/java/shelftap/server/security/Passwords.java:11` |
| SEC-02 | Password login: no account enumeration | VERIFIED | `server/src/main/java/shelftap/server/auth/AuthService.java:66` |
| SEC-03 | Password login: equal work for unknown accounts | IMPLEMENTED | `server/src/main/java/shelftap/server/security/Passwords.java:13` |
| SEC-04 | Password login: account lockout | VERIFIED | `server/src/main/java/shelftap/server/auth/LockoutService.java:38` |
| SEC-05 | Rate limit on credential endpoints | VERIFIED | `server/src/main/java/shelftap/server/web/RateLimitFilter.java:15` |
| SEC-06 | Access token (JWT) | VERIFIED | `server/src/main/java/shelftap/server/security/JwtService.java:43` |
| SEC-07 | Session tokens: refresh token rotation | VERIFIED | `server/src/main/java/shelftap/server/auth/TokenService.java:39` |
| SEC-08 | Logout | VERIFIED | `server/src/main/java/shelftap/server/auth/AuthService.java:124` |
| SEC-09 | First login and password change | VERIFIED | `server/src/main/java/shelftap/server/security/PasswordChangeGateFilter.java:44` |
| SEC-10 | Staff login (desktop) | VERIFIED | `server/src/main/java/shelftap/server/auth/AuthController.java:55` |
| SEC-11 | Role-based access, deny by default | VERIFIED | `server/src/main/java/shelftap/server/security/SecurityConfig.java:77` |
| SEC-12 | Object ownership (IDOR) | VERIFIED | `server/src/main/java/shelftap/server/loan/LoanService.java:110` |
| SEC-13 | Step-up for history and privacy | VERIFIED | `server/src/main/java/shelftap/server/security/JwtService.java:81` |
| SEC-14 | Card login over NFC/desk: C7 challenge-response | VERIFIED | `server/src/main/java/shelftap/server/card/CardService.java:33` |
| SEC-15 | Card status checks and session end | VERIFIED | `server/src/main/java/shelftap/server/card/CardService.java:67` |
| SEC-16 | Card public key is write-once | VERIFIED | `server/src/main/java/shelftap/server/card/CardService.java:175` |
| SEC-17 | One live card per member | VERIFIED | `server/src/main/java/shelftap/server/card/CardService.java:113` |
| SEC-18 | Card admin key derivation | VERIFIED | `server/src/main/java/shelftap/server/card/CardCrypto.java:29` |
| SEC-19 | Unlock and reset PIN: C4 admin response | VERIFIED | `server/src/main/java/shelftap/server/card/CardService.java:137` |
| SEC-20 | The PIN never reaches the server | VERIFIED | `server/src/main/java/shelftap/server/card/CardService.java:133` |
| SEC-21 | Kiosk reports a blocked card | VERIFIED | `server/src/main/java/shelftap/server/member/MeController.java:126` |
| SEC-22 | Self-checkout and desk checkout: the server decides | VERIFIED | `server/src/main/java/shelftap/server/loan/LoanService.java:65` |
| SEC-23 | Renewals and reservations | VERIFIED | `server/src/main/java/shelftap/server/loan/LoanService.java:120` |
| SEC-24 | Desk circulation, member loans/fines views, desk fine payment | VERIFIED | `server/src/main/java/shelftap/server/member/MemberController.java:84` |
| SEC-25 | Gate check (simulated gate) | VERIFIED | `server/src/main/java/shelftap/server/loan/GateController.java:43` |
| SEC-26 | Audit log | VERIFIED | `server/src/main/java/shelftap/server/audit/AuditService.java:75` |
| SEC-27 | Reading history: opt-out and retention | VERIFIED | `server/src/main/java/shelftap/server/loan/Retention.java:49` |
| SEC-28 | Staff member search and detail: data minimisation | VERIFIED | `server/src/main/java/shelftap/server/member/MemberService.java:93` |
| SEC-29 | Input validation and SQL injection | VERIFIED | `server/src/main/java/shelftap/server/web/RequestSizeFilter.java:29` |
| SEC-30 | Uniform errors, no internals | VERIFIED | `server/src/main/java/shelftap/server/web/GlobalExceptionHandler.java:27` |
| SEC-31 | Security headers, no CORS, no CSRF cookie | VERIFIED | `server/src/main/java/shelftap/server/security/SecurityConfig.java:64` |
| SEC-32 | Actuator health only | VERIFIED | `server/src/main/resources/application.yml:39` |
| SEC-33 | Secrets from the environment, startup refusal | VERIFIED | `server/src/main/java/shelftap/server/config/Secrets.java:7` |
| SEC-34 | TLS only on the server | IMPLEMENTED | `server/src/main/resources/application.yml:27` |
| SEC-35 | Money lives on the server, not on the card | IMPLEMENTED | `server/src/main/resources/db/migration/V2__wallet.sql:5` |
| SEC-36 | Wallet debit and credit rules (application level) | VERIFIED | `server/src/main/java/shelftap/server/wallet/WalletService.java:72` |
| SEC-37 | Wallet concurrency: row lock | PARTIAL | `server/src/main/java/shelftap/server/member/MemberRepository.java:18` |
| SEC-38 | Wallet database constraints and append-only ledger | IMPLEMENTED | `server/src/main/resources/db/migration/V2__wallet.sql:5` |
| SEC-39 | QR top-up rules | VERIFIED | `server/src/main/java/shelftap/server/wallet/TopupService.java:21` |
| SEC-40 | Annual membership fee | VERIFIED | `server/src/main/java/shelftap/server/wallet/AnnualFeeJob.java:25` |
| SEC-41 | Pay a fine from the balance | VERIFIED | `server/src/main/java/shelftap/server/loan/FineService.java:47` |
| SEC-42 | Simulated QR confirmation endpoint is dev only | IMPLEMENTED | `server/src/main/java/shelftap/server/wallet/DevTopupController.java:16` |
| SEC-43 | Librarian cash top-up | VERIFIED | `server/src/main/java/shelftap/server/wallet/TopupService.java:113` |
| SEC-44 | PIN with try limit (C2) | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:49` |
| SEC-45 | PIN format and weak-PIN rules | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:292` |
| SEC-46 | Change PIN and reset PIN keep data readable | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:236` |
| SEC-47 | Profile and photo readable only after PIN | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:531` |
| SEC-48 | AES encryption at rest on the card and key wrapping | IMPLEMENTED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:114` |
| SEC-49 | On-card RSA key pair and signature (C7 on the card) | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:207` |
| SEC-50 | Admin login on the card (C4 side) | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:303` |
| SEC-51 | Session state cleared on select and deselect | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:121` |
| SEC-52 | Contactless refusal: NFC cannot read or change personal data | IMPLEMENTED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:154` |
| SEC-53 | Refresh token at rest: AES-256-GCM blob | VERIFIED | `android/app/src/main/kotlin/shelftap/android/security/AesGcm.kt:17` |
| SEC-54 | Refresh token key in the Android Keystore (StrongBox when present) | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:177` |
| SEC-55 | Optional biometric lock on the stored token | PARTIAL | `android/app/src/main/kotlin/shelftap/android/security/BiometricLock.kt:15` |
| SEC-56 | Token refresh, reuse handling and sign-out | VERIFIED | `android/app/src/main/kotlin/shelftap/android/api/Net.kt:58` |
| SEC-57 | Automatic sign-out after inactivity | PARTIAL | `android/app/src/main/kotlin/shelftap/android/session/InactivityTracker.kt:4` |
| SEC-58 | Per-install device ID | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/data/DeviceIdStore.kt:16` |
| SEC-59 | Card login over NFC (phone side) | VERIFIED | `android/app/src/main/kotlin/shelftap/android/nfc/Apdu.kt:30` |
| SEC-60 | Book tags: read the UID only, no tag password, no tag write | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/nfc/TagReader.kt:40` |
| SEC-61 | Manifest and platform hardening | IMPLEMENTED | `android/app/src/main/AndroidManifest.xml:25` |
| SEC-62 | NFC read only in the foreground | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/nfc/TagReader.kt:29` |
| SEC-63 | Screenshot and overlay protection | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/MainActivity.kt:42` |
| SEC-64 | R8 shrink and log stripping | IMPLEMENTED | `android/app/build.gradle.kts:53` |
| SEC-65 | Certificate pinning (release) | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/api/Net.kt:52` |
| SEC-66 | TLS only in the app | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/api/Net.kt:42` |
| SEC-67 | Device integrity signals (warn, never decide) | VERIFIED | `android/app/src/main/kotlin/shelftap/android/security/Integrity.kt:27` |
| SEC-68 | Due-date reminders: scheduling logic | VERIFIED | `android/app/src/main/kotlin/shelftap/android/reminder/DueReminderPlanner.kt:14` |
| SEC-69 | Due-date notification: lock-screen privacy and non-exported receiver | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/reminder/DueNotification.kt:95` |
| SEC-70 | Recommendations computed on the phone; history setting respected | VERIFIED | `android/app/src/main/kotlin/shelftap/android/recommend/RecommendationService.kt:25` |
| SEC-71 | No sensitive logging; stable error mapping | IMPLEMENTED | `android/app/src/main/kotlin/shelftap/android/api/ApiException.kt:32` |
| SEC-72 | Desktop TLS trust and hostname verification | VERIFIED | `desktop/src/main/java/shelftap/desktop/api/DevTrust.java:55` |
| SEC-73 | Desktop tokens in memory only; refresh and logout | VERIFIED | `desktop/src/main/java/shelftap/desktop/api/HttpLibraryApi.java:66` |
| SEC-74 | Kiosk: card is authenticated before the PIN is asked | VERIFIED | `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java:203` |
| SEC-75 | Kiosk: three wrong PINs block the card and report it | VERIFIED | `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java:287` |
| SEC-76 | Kiosk session end: card removal, 60 s idle, wipe, logout, confirmation before paying | IMPLEMENTED | `desktop/src/main/java/shelftap/desktop/ui/KioskMemberController.java:54` |
| SEC-77 | Secrets wiped from memory after use on the desktop | IMPLEMENTED | `desktop/src/main/java/shelftap/desktop/card/ApduCardService.java:39` |
| SEC-78 | Real payment gateway callback | PLANNED | `server/src/main/java/shelftap/server/wallet/DevTopupController.java:12` |
| SEC-79 | Column encryption for CCCD, date of birth and phone | PARTIAL | `server/src/main/java/shelftap/server/member/PiiCipher.java`; tests `CccdAtRestTest`, `EncryptCccdMigrationTest` (2026-12-15, branch `sec/cccd-at-rest`). CCCD encrypted; date of birth and phone still in clear |
| SEC-80 | Real card: CAP file, JCOP install, contactless rule on hardware | PLANNED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:22` |
| SEC-81 | Admin functions: manage librarian accounts, loan policy, card keys | PARTIAL | Librarian accounts done: `server/src/main/java/shelftap/server/member/StaffController.java` (`/api/staff/**`, role `ADMIN` only, fresh login), `desktop/src/main/java/shelftap/desktop/ui/AdminController.java`; test `StaffAdminTest` (a librarian gets 403 on every admin route; create, list, deactivate, role change, self-demotion refused, password reset). Loan policy stays configuration (`SPEC.md` §6.2, read-only `GET /api/policy`) and card keys have no admin function (one `K_master`, no rotation) |
| SEC-82 | Production TLS certificate, pins and server | IMPLEMENTED | `deploy/compose.yml:1` |
| SEC-83 | Legal citations point to the current law, not the expired Decree 13/2023 | IMPLEMENTED | `server/src/main/java/shelftap/server/loan/Retention.java:18` |
| SEC-84 | A revoked session's access token is refused at once | VERIFIED | `server/src/main/java/shelftap/server/security/SessionRevokedFilter.java:24` |
| SEC-85 | Session list and revocation for the member | VERIFIED | `server/src/main/java/shelftap/server/auth/SessionService.java:42` |
| SEC-86 | Session limits: at most 5 per member, 90-day absolute life | VERIFIED | `server/src/main/java/shelftap/server/auth/SessionService.java:81` |
| SEC-87 | Step-up with freshness: a password login from the last 15 minutes | VERIFIED | `server/src/main/java/shelftap/server/security/JwtService.java:98` |
| SEC-88 | Access tokens are typed (`at+jwt`) and audience-bound | VERIFIED | `server/src/main/java/shelftap/server/security/JwtService.java:54` |
| SEC-89 | Per-caller rate limit for signed-in requests | VERIFIED | `server/src/main/java/shelftap/server/web/UserRateLimitFilter.java:20` |
| SEC-90 | Password policy: 8 to 128 characters and a blocklist (project decision: NIST asks 15, see Known gaps) | VERIFIED | `server/src/main/java/shelftap/server/security/PasswordPolicy.java:28` |
| SEC-91 | Staff suspend a member and see or end the member's sessions | VERIFIED | `server/src/main/java/shelftap/server/member/MemberService.java:137` |
| SEC-92 | Right of access: export | VERIFIED | `server/src/main/java/shelftap/server/member/DataRightsService.java:89` |
| SEC-93 | Right to erasure, refused while a claim is open | VERIFIED | `server/src/main/java/shelftap/server/member/DataRightsService.java:126` |
| SEC-94 | Audit retention: who-and-where cleared | VERIFIED | `server/src/main/java/shelftap/server/loan/Retention.java:73` |
| SEC-95 | Self-checkout Idempotency-Key and concurrency tests | VERIFIED | `server/src/main/java/shelftap/server/loan/LoanService.java:81` |
| SEC-96 | Inactivity limit survives a killed process | PARTIAL | `android/app/src/main/kotlin/shelftap/android/data/ActivityStore.kt:14` |
| SEC-97 | A release build needs two certificate pins | VERIFIED | `android/app/build.gradle.kts:27` |
| SEC-98 | Certificate Transparency from Android 16 | IMPLEMENTED | `android/app/src/main/res/xml-v36/network_security_config.xml:10` |
| SEC-99 | CI and Dependabot | IMPLEMENTED | `.github/workflows/ci.yml:1` |
| SEC-100 | Deployment host hardening | IMPLEMENTED | `deploy/vps-setup.sh:23` |
| SEC-101 | HTTPS at the edge and trusted proxy headers | IMPLEMENTED | `deploy/Caddyfile:3` |
| SEC-102 | Release signing key and CI secrets | IMPLEMENTED | `android/app/build.gradle.kts:57` |
| SEC-103 | Database backups | IMPLEMENTED | `deploy/vps-setup.sh:31` |
| SEC-104 | The public demo server runs the dev profile | KNOWN LIMIT | `deploy/compose.yml:39` |
| SEC-105 | Staff web login in cookie mode (HttpOnly cookie, header and exact Origin) | VERIFIED | `server/src/main/java/shelftap/server/auth/WebClientMode.java:19`, `server/src/main/java/shelftap/server/auth/AuthController.java:62` |
| SEC-106 | Staff sessions: 12 h idle, 24 h absolute | VERIFIED | `server/src/main/java/shelftap/server/auth/TokenService.java:73` |
| SEC-107 | Staff step-up: 5-minute password login for dangerous routes, `POST /api/staff/reauth` | VERIFIED | `server/src/main/java/shelftap/server/security/StaffStepUpFilter.java:28`, `server/src/main/java/shelftap/server/auth/AuthService.java:96` |
| SEC-108 | Staff forced password change and own password change | VERIFIED | `server/src/main/java/shelftap/server/security/StaffPasswordGateFilter.java:25`, `server/src/main/java/shelftap/server/auth/AuthService.java:112` |
| SEC-109 | PIN-bound card login: applet AUTHENTICATE PIN and `mode: CARD_PIN` | VERIFIED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:446`, `server/src/main/java/shelftap/server/card/CardService.java:98` |
| SEC-110 | Money routes need a password or a PIN-proved card session | VERIFIED | `server/src/main/java/shelftap/server/security/JwtService.java:99` |
| SEC-111 | Dev top-up confirm: owner token, daily cap, profile-only route, startup WARN | VERIFIED | `server/src/main/java/shelftap/server/wallet/DevTopupController.java:22`, `server/src/main/java/shelftap/server/wallet/TopupService.java:91`, `server/src/main/java/shelftap/server/security/DevRoutes.java:11` |
| SEC-112 | One rate-limit bucket per route group; gate and public catalog limited; one BAD_KEY audit row per address and minute | VERIFIED | `server/src/main/java/shelftap/server/web/RateLimitFilter.java:20`, `server/src/main/java/shelftap/server/loan/GateController.java:50` |
| SEC-113 | Lockout per account and address, plus a per-account ceiling | VERIFIED | `server/src/main/java/shelftap/server/auth/LockoutService.java:46` |
| SEC-114 | Initial member password through the password policy (8+); cover URLs https only | VERIFIED | `server/src/main/java/shelftap/server/member/MemberService.java:154`, `server/src/main/java/shelftap/server/catalog/CatalogAdminController.java:32` |
| SEC-115 | Backups readable by deploy only; web origin in compose; README no longer claims encryption at rest | IMPLEMENTED | `deploy/vps-setup.sh:33`, `deploy/compose.yml:57` |
| SEC-116 | Findings of the 2026-12-15 audit that were deferred (see Known limits) | KNOWN LIMIT | `security/README.md` |
| SEC-117 | Deploy is a manual step: a push to main only tests; the deploy job runs on a manual start on main, in the `production` environment | IMPLEMENTED | `.github/workflows/ci.yml:94` |
| SEC-118 | The server connects as a rows-only database role; Flyway migrates as the owner | VERIFIED | `server/src/main/java/shelftap/server/config/AppDbRole.java`; test `AppDbRoleTest` (and every integration test runs as that role) |
| SEC-119 | A plain card tap (Android NFC login, possession only) logs in only on a phone where the member signed in with the password in the last 90 days; ending that phone's session, signing out elsewhere or a password change removes the trust | VERIFIED | `server/src/main/java/shelftap/server/auth/TrustedDevices.java`, `server/src/main/java/shelftap/server/card/CardService.java`; tests `CardLoginTest` (untrusted phone refused, password login trusts that phone only, 90-day lapse, sign-out elsewhere). The kiosk logs in only with `CARD_PIN` after the PIN; before it the kiosk only asks for a challenge, and a card its applet blocked is reported with `POST /api/cards/{cardId}/blocked` (the card's plain signature, no session; `CardLoginTest` `theKioskReportsABlockedCard...`) |
| SEC-120 | Release pins: the server's own key (kept across renewals by Caddy) and an offline backup key, instead of the Let's Encrypt roots | IMPLEMENTED | `deploy/api-pins.txt`, `deploy/Caddyfile`; checked by hand 2026-12-15: the pin matches the live certificate and Caddy's stored key, `curl --pinnedpubkey` passes with the set and fails with the backup alone |

## Known limits

Full list with sources in `EVIDENCE.md` (Known limits and gaps). The ones to state out loud:

- ~~Access token stays valid up to 15 minutes after a block, suspension or password change~~: since the merge an access token is refused at once when its session is revoked (SEC-06, SEC-15, SEC-84).
- Rate limiter is in memory on one node and keys on the socket address (behind a proxy all clients share one IP unless the two settings commented in `application.yml` are set; the deployment sets them, SEC-101); the per-caller limit for signed-in callers has the same single-node limit (SEC-05, SEC-89).
- Lockout (SEC-04) now keys on account plus client address (5 in 15 minutes), so one address can no longer lock the real user out from elsewhere; a distributed guess still locks the account for everybody after 50 failures in 15 minutes (SEC-113), which is a denial of service by design, and there is no alert on a staff lockout yet. The limiter and the lockout trust the address Tomcat resolved from Caddy's forwarded header.
- Member date of birth and phone are stored in clear in PostgreSQL; the CCCD is encrypted since migration V10 (AES-256-GCM, with an HMAC-SHA-256 blind index for uniqueness and the exact staff search). The DB connection has no TLS by default (SEC-79).
- ~~There is no production server, so no release with real pins exists~~: since 2026-12-15 CI builds pinned releases for the demo server. ~~The pins are the Let's Encrypt roots~~: since SEC-120 they are the server's own key and an offline backup key, so another certificate for the host, even a real Let's Encrypt one, fails the pin. The server key must not be lost (it lives in Caddy's data volume); if it is, the backup key takes over, and losing both locks installed apps out until a new APK is installed (SEC-65, SEC-82, SEC-97, SEC-120).
- The public demo server runs the dev profile: demo accounts and the simulated top-up confirmation are live there, so use made-up data only (SEC-104, SEC-42). The confirmation is no longer public: only the member who owns the order can confirm it with a password or card-PIN session, up to 5 000 000 VND a day, and the server logs a WARN at every start (SEC-111). It still credits money nobody paid, so it is for a demo only. A real gateway webhook with an HMAC is still PLANNED (SEC-78).
- Backups stay on the same VPS with no off-site copy and no rehearsed restore; the CI deploy user is root-equivalent through the `docker` group (SEC-103, SEC-102).
- Biometric lock never run on a phone with an enrolled fingerprint (SEC-55).
- A plain card login (`mode: CARD`, the Android NFC login) still proves possession only: history and privacy need a password login, and it cannot spend (SEC-13, SEC-110). Since SEC-119 it works only on a phone where the member signed in with the password in the last 90 days, so a found card is no use on the finder's phone; the phone's `deviceId` is a client-chosen UUID kept in the app's storage (S16), so someone who copies it from an unlocked phone could still pass. The kiosk's `CARD_PIN` login proves the PIN, but only as far as the card is honest: a cloned applet that signs without checking the PIN would pass (needs the real card, SEC-109).
- Wallet is demo-grade: dev-only QR confirmation, nightly fee job on one node, no refund flow, only a per-request cap on librarian cash top-ups (SEC-42, SEC-40, SEC-43, SEC-78).
- The 60 s idle end and the fine-payment confirmation are desktop (client) behaviour; the server still checks every payment (SEC-76, SEC-41).
- Due-date reminders are re-set only when the app opens; after a reboot or a desk return one can be missing or fire once for a returned book (SEC-68).
- KEK = SHA-256(salt ‖ 6-digit PIN): someone who dumps the chip can brute-force 10^6 PINs offline; protection rests on chip tamper resistance and the 3-try limit (SEC-48).
- Plain card signing (C7) still needs no PIN and works while the PIN is blocked; the PIN-bound signature (C7-PIN) refuses until the PIN was verified. A relay of a live nonce is not prevented by the protocol (SEC-14, SEC-49, SEC-109). Over NFC the refusal of AUTHENTICATE PIN is tested on the allow-list only, because jCardSim reports a contact link (SEC-52).
- Audit and ledger triggers fire on row UPDATE/DELETE only: TRUNCATE, a dropped trigger or a superuser bypass them (SEC-26, SEC-38). Since SEC-118 the server's own role can do none of these (no TRUNCATE, owns no table, no DELETE on the log, no UPDATE or DELETE on the ledger); the owner account in `.env`, which Flyway uses, still can.
- A member's new password and, since 2026-12-15, the one-time password staff set at registration both need 8 to 128 characters and pass a short hand-made blocklist (not a breach corpus, no breached-password check) (SEC-09, SEC-90, SEC-114). **Deviation from NIST SP 800-63B-4 §3.1.1.2, by project decision on 2026-12-16 (for the demo):** the standard asks at least 15 characters for a password that is the only factor and accepts 8 only with multi-factor authentication. ShelfTap uses 8 and accepts the risk: online guessing is still limited by the account lockout (SEC-04), the per-IP rate limit (SEC-05) and the blocklist (SEC-90). Raise the minimum back to 15 (server `@Size`, `API.md`, the clients) for production.
- One shared HS256 key for access tokens, no key rotation (SEC-06).
- Device-integrity checks run on the client and can be bypassed on a rooted phone; no server-verified attestation (SEC-67).
- The `measure` build type trusts user CAs and is signed with the debug key; it must never be shipped (SEC-66).
- The PIN passes through a Java `String` on the desktop and cannot be wiped (SEC-77).
- Real card not available: contactless refusal (`6986`), EEPROM contents and RSA timing are untested on hardware (SEC-52, SEC-48, SEC-80).
- Desktop UI tests are skipped on a headless JRE; Android instrumented tests were not run (SEC-76, SEC-54, SEC-55, SEC-62).
- A member session lives up to 90 days from login, a choice; NIST SP 800-63B-4 advises at most 30 days at AAL1 (SEC-86). A staff session lives at most 24 hours (SEC-106).
- A member who ever had a wallet transaction cannot erase the account online; the desk settles it by hand, with no flow for that yet (SEC-93).
- The cold-start inactivity wiring and Certificate Transparency have not run on a phone (SEC-96, SEC-98). CI runs on GitHub since 2026-12-15, but its dependency graph job fails until the repository setting is on (SEC-99).

- **Deferred from the 2026-12-15 audit (SEC-116), with the reason:**
  - S3 staff second factor (TOTP or WebAuthn): not built, by the owner's decision. Staff accounts are a password plus a 5-minute password re-entry for dangerous actions.
  - S7 the rest of column encryption and encrypted off-host backups: the CCCD is encrypted at rest (SEC-79, merged from the CCCD-at-rest branch, migration V10), but date of birth and phone are still in clear, and the backups are neither encrypted nor copied off the VPS; they are now only readable by `deploy` (SEC-79, SEC-103, SEC-115). Left out of this round because each needs its own key handling and search story.
  - S8 database roles: done 2026-12-15 (SEC-118). The server connects as `shelftap_app`, which may change rows only; Flyway migrates as the owner. Left: the owner's password sits in the same `.env` as the app role's, so a full server compromise still reaches it.
  - S10 CI/CD: a push to main no longer deploys (SEC-117, 2026-12-15): the deploy job runs only when someone with write access starts the workflow on main, in the `production` environment; required reviewers on that environment need a repository admin and are not set yet, no pinning of actions by SHA, no Trivy or dependency verification, and the deploy user is still root-equivalent through the `docker` group (rootless Docker or a restricted command is not done). Secret scanning, the web job and `:desktop:test` in CI belong to the web round.
  - S11 an insider librarian can issue a card for a member and register their own key: card issue and key registration now need a fresh password login (SEC-107), but no second approver or member notice exists.
  - S12 desk money limits: a per-staff daily cap, a second approval above a threshold and a cash reconciliation report are not built; cash top-up keeps its per-request cap of 2 000 000 VND (and the 5-minute step-up).
  - S15 one shared HS256 key, no `kid`, no rotation.
  - S16 device binding is a client-chosen UUID; the integrity header stays advisory.
  - S18 cover URLs are https only, but any host is allowed: a staff-set URL still makes members' phones and browsers fetch from a third party. An allow-list or a server-side cover proxy is not built.
  - S13 (desktop kiosk hides the librarian login, desk idle lock) and S17 (desktop certificate pinning) are desktop work, not in this server round.

## Not done

- **SEC-78** Real payment gateway callback: Replace the dev-only confirm endpoint with a gateway webhook that verifies an HMAC signature over the body with a shared secret, checks amount and order, and is idempotent.
- **SEC-79** Column encryption for CCCD, date of birth and phone: done for the CCCD (2026-12-15): `member.cccd_enc` holds AES-256-GCM ciphertext (random 12-byte IV, column name as associated data) and `member.cccd_idx` an HMAC-SHA-256 blind index with the unique constraint; both keys derive from `SHELFTAP_PII_KEY`, and migration V10 encrypts existing rows and drops the plaintext column. Left: `date_of_birth` and `phone` are still in clear, and a holder of the key and a dump can confirm a guessed CCCD through the index.
- **SEC-80** Real card: CAP file, JCOP install, contactless rule on hardware: No CAP file is built.
- **SEC-81** Admin functions: librarian accounts are done (`/api/staff/**`, role `ADMIN` only, and the desktop Admin screen; `StaffAdminTest`). Left, by the owner's decision of 2026-12-15: loan policy stays configuration as `SPEC.md` §6.2 decided (read-only `GET /api/policy`), and card keys have no admin function: one `K_master` derives every card's admin key, with no versioning or rotation, and card issue needs no second approver (S11).

Also open: run the Android instrumented tests on a phone (SEC-54, SEC-55, SEC-62) and the desktop UI tests on a machine with a display (SEC-76); add a parallel-payment race test for the wallet (SEC-37).

## Corrections to the previous README

- Reading history was called "sensitive personal data under Decree 13/2023". That decree expired on 2026-01-01; the basis is now Law 91/2025/QH15 and NĐ 356/2025/NĐ-CP (F-1, SEC-83: citations replaced in code, UI and spec).
- "Every loan is audited with device-integrity flags": the flags are sent only on login, refresh and card-auth (F-2).
- "Time in an open dialog is not counted" is true only for the QR top-up dialog (F-3).
- "Screens with personal data set FLAG_SECURE": it is the whole window (F-4).
- "The sum of amount_vnd always equals the balance": true by construction, not enforced or tested (F-5).
- "Release builds pin the server certificate": the mechanism exists, but no pins are configured (F-6).
- New in this version: wallet database constraints and ledger trigger, on-device recommendations, card applet rows, desktop TLS trust, planned items, and the status of every row.

## Merge notes

The security-hardening branch was merged with main at `d68dd2a` on 2026-12-08 (SEC-84 to SEC-99 come from it). The wallet migration keeps its number from `main` (`V2__wallet.sql`), and the branch's own migrations come after it as `V3` to `V7`, so a database that already ran `main` upgrades in place. A dev database that ran the branch's earlier numbering (`V2__audit_scrub.sql` to `V6__idempotency_key.sql`) has to be recreated. Background for the branch: `security/standards-check.md` (Vietnamese).

## Re-run the tests

```
./gradlew :card:test :server:test :desktop:test --rerun --no-build-cache     # server needs Docker (Testcontainers)
cd android && ANDROID_HOME=~/Android/Sdk ./gradlew testDebugUnitTest --rerun --no-build-cache
```

The desktop UI tests (`KioskFlowTest`, `FxmlLoadTest`) skip themselves on a headless JRE; use a JDK with AWT/X11 and a display to run them.
