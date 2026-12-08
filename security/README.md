# Mobile app security: source of truth

Everything about protecting ShelfTap lives here. `EVIDENCE.md` is the proof file: every mechanism has an id (SEC-nn), a status, a code path:line at `main@6da6f4d`, the tests that prove it, the threat it stops, the reason it was chosen and how it works. This README summarises it and adds nothing that is not there.

The threat model (assets, attackers, 36 threats with their status, and what to fix next) is in [threat-model.md](threat-model.md).

## Group links

- Group sheet (function description and security mechanisms): https://docs.google.com/spreadsheets/d/158fRTBiC3M0qO0SwRn_-uhCzyg1NfNPU/edit?usp=sharing&ouid=116178545089263203221&rtpof=true&sd=true

## Scope

- Secure storage (Keystore/Keychain), transport security, platform hardening, anti-tampering.
- Key rule: the member app never holds a tag password and never decides whether a book may leave. It only requests a loan; the server records it, and the gate or staff kiosk checks loan status with the server.
- Legal basis: Law 91/2025/QH15 and NĐ 356/2025/NĐ-CP, in force from 2026-01-01; Decree 13/2023 expired on that date. Reading history is assessed against NĐ 356/2025 Điều 4 khoản 1 (sensitive personal data); clause analysis in `security/phan-tich-du-lieu-ma-hoa.md` §2 (EVIDENCE finding F-1). The live citations of the old decree in code, UI and spec were replaced (SEC-83); only the applied migration `V1__schema.sql:59` keeps its old comment.

## Status of the evidence

Audit of 2026-12-08 at `main@6da6f4d`. The security-hardening branch was merged after this audit; what it added is listed in [Merged after the audit](#merged-after-the-audit-not-yet-in-evidencemd) and is not counted below. Status words: VERIFIED (code plus a named test that ran green), IMPLEMENTED (code, no test), PARTIAL, PLANNED, KNOWN LIMIT.

| Status | Rows |
|---|---|
| VERIFIED | 54 |
| IMPLEMENTED | 20 |
| PARTIAL | 3 |
| KNOWN LIMIT | 1 |
| PLANNED | 5 |
| **Total** | **83** |

Test runs, all fresh and green: card 17/17, server 123/123, desktop 155/162 (7 UI tests skipped: headless JRE), Android unit 127/127. Logs: `evidence/test-runs/`. Android instrumented tests were not run. Re-run commands are at the end of this file.

## Functions and their mechanisms

One row per function, ready to copy into the group sheet. The two columns match the sheet's headers. Each row ends with its evidence ids and their status.

| Mô tả chức năng | Các cơ chế bảo mật tích hợp |
|---|---|
| **Password login (Android).** The member logs in with email and password and gets a session. | Password hashed with Argon2id (19 MiB, 2 passes, 1 lane), never stored in clear. A wrong password and an unknown email return the same error, and an unknown email costs the same work as a wrong password. The login name locks for 15 minutes after 5 failed tries (HTTP 423), and each IP is limited on the credential endpoints (HTTP 429 with `Retry-After`). The server listens on HTTPS only (TLS 1.3 and 1.2); the app refuses cleartext and uses TLS 1.2/1.3 only. Evidence: SEC-01 (VERIFIED), SEC-02 (VERIFIED), SEC-03 (IMPLEMENTED), SEC-04 (VERIFIED), SEC-05 (VERIFIED), SEC-34 (IMPLEMENTED), SEC-66 (IMPLEMENTED). |
| **Session and tokens.** The app stays logged in without asking for the password again. | Access token: HS256 JWT, 15 minutes, only HS256 accepted, kept in memory. Refresh token: 256 random bits, stored on the server only as a SHA-256 hash, rotated on every use, bound to the device ID; reusing a retired token revokes the whole family. Logout revokes the family. On the phone the refresh token is sealed with AES-256-GCM under a non-exportable Android Keystore key (StrongBox when present). An optional biometric lock guards the key, and the app signs out after a period of inactivity. Evidence: SEC-06 (VERIFIED), SEC-07 (VERIFIED), SEC-08 (VERIFIED), SEC-53 (VERIFIED), SEC-54 (IMPLEMENTED), SEC-55 (PARTIAL), SEC-56 (VERIFIED), SEC-57 (PARTIAL), SEC-58 (IMPLEMENTED). |
| **Card login over NFC (Android).** The member taps the library card to the phone to log in. | RSA-2048 challenge-response: the server issues a 32-byte single-use nonce valid 60 s and bound to the card ID; the card signs SHA-256(cardId ‖ nonce) with a key generated on the chip, and the server verifies it with the registered public key. Blocked, lost and revoked cards are refused and their sessions end. The phone sends no PIN, and the applet refuses every command except status, authenticate and public key over contactless (`6986`); that refusal is IMPLEMENTED only, because jCardSim cannot simulate contactless. The token records `amr=card`. Evidence: SEC-14 (VERIFIED), SEC-15 (VERIFIED), SEC-16 (VERIFIED), SEC-17 (VERIFIED), SEC-49 (VERIFIED), SEC-52 (IMPLEMENTED), SEC-59 (VERIFIED). |
| **First login and password change.** Staff create the account, and the member must set a new password. | Members cannot self-register. Every new account has `mustChangePassword`: until it changes, password sessions get 403 on everything except `GET /api/me` and the change itself (the flag is read from the database on each call). The change needs the current password, a new one of at least 10 characters that differs, and ends every other session. Evidence: SEC-09 (VERIFIED), SEC-10 (VERIFIED). |
| **Catalog search and title details.** Anyone, even a guest, searches books and sees availability. | Read-only public endpoints. Bind parameters, a page-size cap and a 16 KB body cap; uniform `problem+json` errors without internals; random UUID IDs. Evidence: SEC-29 (VERIFIED), SEC-30 (VERIFIED). |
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
| **App protection (whole Android app).** Hardening that covers every screen. | Backups and device transfer disabled, cleartext off, only the launcher activity exported, NFC read only in the foreground, `FLAG_SECURE`, tapjacking filter, R8 shrink and log stripping. Certificate pinning is built but no pins are configured, so no release build is pinned (KNOWN LIMIT). Root, emulator, debugger and signature checks produce flags that are shown and sent in `X-Device-Integrity` on login, refresh and card-auth; the app warns and never decides on them. Evidence: SEC-61 (IMPLEMENTED), SEC-62 (IMPLEMENTED), SEC-63 (IMPLEMENTED), SEC-64 (IMPLEMENTED), SEC-65 (KNOWN LIMIT), SEC-66 (IMPLEMENTED), SEC-67 (VERIFIED), SEC-71 (IMPLEMENTED). |
| **Server platform (backs every function).** | HTTPS only on 8443, TLS 1.3/1.2. HSTS, `nosniff`, frame deny, `default-src 'none'` CSP, no-referrer, no-store; CORS and CSRF off because the API is stateless bearer-token; actuator exposes health only. Secrets come from environment variables and the server refuses to start without them. Every auth, card, circulation, wallet and staff-read action is written to an append-only audit log. Evidence: SEC-26 (VERIFIED), SEC-29 (VERIFIED), SEC-30 (VERIFIED), SEC-31 (VERIFIED), SEC-32 (VERIFIED), SEC-33 (VERIFIED), SEC-34 (IMPLEMENTED). |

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
| SEC-35 | Money lives on the server, not on the card | IMPLEMENTED | `server/src/main/resources/db/migration/V7__wallet.sql:5` |
| SEC-36 | Wallet debit and credit rules (application level) | VERIFIED | `server/src/main/java/shelftap/server/wallet/WalletService.java:72` |
| SEC-37 | Wallet concurrency: row lock | PARTIAL | `server/src/main/java/shelftap/server/member/MemberRepository.java:18` |
| SEC-38 | Wallet database constraints and append-only ledger | IMPLEMENTED | `server/src/main/resources/db/migration/V7__wallet.sql:5` |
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
| SEC-65 | Certificate pinning (release) | KNOWN LIMIT | `android/app/src/main/kotlin/shelftap/android/api/Net.kt:52` |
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
| SEC-79 | Column encryption for CCCD, date of birth and phone | PLANNED | `server/src/main/resources/db/migration/V1__schema.sql:8` |
| SEC-80 | Real card: CAP file, JCOP install, contactless rule on hardware | PLANNED | `card/src/main/java/shelftap/card/LibraryCardApplet.java:22` |
| SEC-81 | Admin functions: manage librarian accounts, loan policy, card keys | PLANNED | `server/src/main/java/shelftap/server/member/Staff.java:17` |
| SEC-82 | Production TLS certificate, pins and server | PLANNED | `server/scripts/dev-tls.sh:18` |
| SEC-83 | Legal citations point to the current law, not the expired Decree 13/2023 | IMPLEMENTED | `server/src/main/java/shelftap/server/loan/Retention.java:18` |

## Known limits

Full list with sources in `EVIDENCE.md` (Known limits and gaps). The ones to state out loud:

- ~~Access token stays valid up to 15 minutes after a block, suspension or password change~~: since the merge an access token is refused at once when its session is revoked (`SessionRevokedFilter`); see the section below (SEC-06, SEC-15).
- Rate limiter is in memory on one node and keys on the socket address (behind a proxy all clients share one IP unless the two settings commented in `application.yml` are set, untried); since the merge signed-in callers also have a per-caller limit (SEC-05).
- Lockout keys on the login name, so an attacker can lock a victim out for 15 minutes (SEC-04).
- Member CCCD, date of birth and phone are stored in clear in PostgreSQL; the DB connection has no TLS by default (SEC-79).
- A release build without `shelftap.apiPins` is not pinned; there is no production server (SEC-65, SEC-82).
- Biometric lock never run on a phone with an enrolled fingerprint (SEC-55).
- For card sessions the server verifies possession only; the PIN is checked on the chip, so history and privacy need a password login (SEC-13).
- Wallet is demo-grade: dev-only QR confirmation, nightly fee job on one node, no refund flow, only a per-request cap on librarian cash top-ups (SEC-42, SEC-40, SEC-43, SEC-78).
- The 60 s idle end and the fine-payment confirmation are desktop (client) behaviour; the server still checks every payment (SEC-76, SEC-41).
- Due-date reminders are re-set only when the app opens; after a reboot or a desk return one can be missing or fire once for a returned book (SEC-68).
- KEK = SHA-256(salt ‖ 6-digit PIN): someone who dumps the chip can brute-force 10^6 PINs offline; protection rests on chip tamper resistance and the 3-try limit (SEC-48).
- Card signing needs no PIN and works while the PIN is blocked; a relay of a live nonce is not prevented by the protocol (SEC-14, SEC-49).
- Audit and ledger triggers fire on row UPDATE/DELETE only: TRUNCATE, a dropped trigger or a superuser bypass them (SEC-26, SEC-38).
- Since the merge a member's new password has 15 to 128 characters and a short hand-made blocklist (not a breach corpus); one-time passwords issued by staff still need only 10 (SEC-09).
- One shared HS256 key for access tokens, no key rotation (SEC-06).
- Device-integrity checks run on the client and can be bypassed on a rooted phone; no server-verified attestation (SEC-67).
- The `measure` build type trusts user CAs and is signed with the debug key; it must never be shipped (SEC-66).
- The PIN passes through a Java `String` on the desktop and cannot be wiped (SEC-77).
- Real card not available: contactless refusal (`6986`), EEPROM contents and RSA timing are untested on hardware (SEC-52, SEC-48, SEC-80).
- Desktop UI tests are skipped on a headless JRE; Android instrumented tests were not run (SEC-76, SEC-54, SEC-55, SEC-62).

## Not done

- **SEC-78** Real payment gateway callback: Replace the dev-only confirm endpoint with a gateway webhook that verifies an HMAC signature over the body with a shared secret, checks amount and order, and is idempotent.
- **SEC-79** Column encryption for CCCD, date of birth and phone: These member fields are stored in clear in PostgreSQL (`member.cccd`, `date_of_birth`, `phone`).
- **SEC-80** Real card: CAP file, JCOP install, contactless rule on hardware: No CAP file is built.
- **SEC-81** Admin functions: manage librarian accounts, loan policy, card keys: `SPEC.md` §1 gives the Admin actor these duties.
- **SEC-82** Production TLS certificate, pins and server: No production server, certificate or `shelftap.apiPins` value exists.

Also open: run the Android instrumented tests on a phone (SEC-54, SEC-55, SEC-62) and the desktop UI tests on a machine with a display (SEC-76); add a parallel-payment race test for the wallet (SEC-37).

## Corrections to the previous README

- Reading history was called "sensitive personal data under Decree 13/2023". That decree expired on 2026-01-01; the basis is now Law 91/2025/QH15 and NĐ 356/2025/NĐ-CP (F-1, SEC-83: citations replaced in code, UI and spec).
- "Every loan is audited with device-integrity flags": the flags are sent only on login, refresh and card-auth (F-2).
- "Time in an open dialog is not counted" is true only for the QR top-up dialog (F-3).
- "Screens with personal data set FLAG_SECURE": it is the whole window (F-4).
- "The sum of amount_vnd always equals the balance": true by construction, not enforced or tested (F-5).
- "Release builds pin the server certificate": the mechanism exists, but no pins are configured (F-6).
- New in this version: wallet database constraints and ledger trigger, on-device recommendations, card applet rows, desktop TLS trust, planned items, and the status of every row.

## Merged after the audit (not yet in EVIDENCE.md)

The security-hardening branch (`opt/report-ui-security`, continued on `claude/kind-shannon-0e111b`) was merged into this line on 2026-12-08, after the audit above. Its mechanisms have tests on that branch but no SEC id or audit status yet; they need rows in `EVIDENCE.md`. Background: `security/standards-check.md` and `security/report-after-hardening.md` (Vietnamese).

| Mechanism | Server | Android |
|---|---|---|
| Session revoked means the access token is refused at once (logout, session list, password change, card block, suspension, erasure) | `S/security/SessionRevokedFilter.java` (one indexed lookup per request) | – |
| Session list and revocation for the member and for staff; at most 5 sessions per member (a sixth login ends the least recently used); 90-day absolute session life | `S/auth/SessionService.java`, `S/member/MeController.java`, `S/member/MemberController.java`, `shelftap.jwt.refresh-absolute-ttl` | "Signed-in devices" screen |
| Step-up with freshness: history, privacy, ending sessions, export and erasure need a password login from the last 15 minutes (`auth_time`) | `S/security/JwtService.java` (`requireFreshPasswordLogin`), `shelftap.auth.step-up-age` | `A/ui/AuthScreens.kt` (`StepUpDialog`) |
| Access tokens are `at+jwt` with `aud: shelftap-api`; per-caller rate limit (120 a minute) | `S/security/JwtService.java`, `S/web/UserRateLimitFilter.java` | – |
| Password policy: 15 to 128 characters, blocklist, patterns and context words, reason returned (NIST SP 800-63B-4) | `S/security/PasswordPolicy.java` | reason shown on the change screen |
| Staff suspend and reactivate a member; suspending ends every session and blocks borrowing, renewing and reserving | `S/member/MemberService.java` (`setStatus`) | – |
| Right of access and right to erasure (`GET /api/me/export`, `POST /api/me/erasure`); erasure refused while a book is out, a fine is unpaid, or the wallet has a balance or any ledger row | `S/member/DataRightsService.java` | "My data" screen |
| Audit retention: who-and-where of borrowing and reservation rows cleared on history-off and erasure; every row after 365 days | `S/loan/Retention.java`, `V2__audit_scrub.sql`, `V5__audit_retention.sql`, `shelftap.privacy.audit-retention` | – |
| Self-checkout `Idempotency-Key` and `ALREADY_BORROWED_BY_YOU`; concurrency tests for checkout, renew, return and reservations | `S/loan/LoanService.java`, `V6__idempotency_key.sql`, `LoanConcurrencyTest` | one key per tap |
| A release build must carry two certificate pins (or an explicit opt-out); pinning tested with a real TLS handshake; Certificate Transparency from Android 16 | – | `android/app/build.gradle.kts`, `xml-v36/network_security_config.xml` |
| CI and Dependabot | `.github/workflows/ci.yml`, `.github/dependabot.yml` (not run anywhere yet) | – |

`S/` is `server/src/main/java/shelftap/server/`, `A/` is `android/app/src/main/kotlin/shelftap/android/`.

Merge notes: the wallet migration from `main` is `V7__wallet.sql` here (it was `V2__wallet.sql`, which clashed with `V2__audit_scrub.sql`); the SEC-35 and SEC-38 references above were renamed with it, their line numbers are unchanged. A dev database that already ran the old V2 wallet migration has to be recreated. Known limits of this section: the 5-minute inactivity limit and the biometric lock have run on an emulator only; the new export does not include the wallet ledger yet.

## Re-run the tests

```
./gradlew :card:test :server:test :desktop:test --rerun --no-build-cache     # server needs Docker (Testcontainers)
cd android && ANDROID_HOME=~/Android/Sdk ./gradlew testDebugUnitTest --rerun --no-build-cache
```

The desktop UI tests (`KioskFlowTest`, `FxmlLoadTest`) skip themselves on a headless JRE; use a JDK with AWT/X11 and a display to run them.
