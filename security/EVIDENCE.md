# Security evidence: ShelfTap at `main@6da6f4d`

Audit date: 2026-12-08. Source of truth for every security mechanism: what it is, where it lives (`path:line` at commit `6da6f4d`), whether an automated test proves it, why it was chosen and what it stops. `security/README.md` summarises this file and cites the same SEC ids. Nothing here was taken from the old README without checking the code.

## Status vocabulary

| Status | Meaning |
|---|---|
| VERIFIED | Code `path:line` plus an automated test (`Class#method`) that ran green in this audit. Logs: `security/evidence/test-runs/<module>.txt`. |
| IMPLEMENTED | Code `path:line`, no automated test exercises it. The row says how to show it by hand. |
| PARTIAL | Some of it is built or tested; the row names the missing part. |
| PLANNED | Named in `SPEC.md`, a doc or a known limit, but no code. |
| KNOWN LIMIT | Built, with a documented gap. |

A row is VERIFIED only when a named test asserts that behaviour. Where a mechanism has a part no test covers, the row says so in its "How it works" text.

## Test runs (this audit)

All four runs executed fresh (`--rerun --no-build-cache`, nothing served from cache) on 2026-12-08, JDK 21, main at `6da6f4d`, working tree clean for tracked files. Each log holds the Gradle output followed by a per-test list generated from `build/test-results/**/*.xml`.

| Module | Command | Tests | Pass | Fail | Skip | Log |
|---|---|---|---|---|---|---|
| card | `./gradlew :card:test --rerun --no-build-cache` | 17 | 17 | 0 | 0 | `security/evidence/test-runs/card.txt` |
| server | `./gradlew :server:test --rerun --no-build-cache` | 123 | 123 | 0 | 0 | `security/evidence/test-runs/server.txt` |
| desktop | `./gradlew :desktop:test --rerun --no-build-cache` | 162 | 155 | 0 | 7 | `security/evidence/test-runs/desktop.txt` |
| android | `cd android && ./gradlew testDebugUnitTest --rerun --no-build-cache` | 127 | 127 | 0 | 0 | `security/evidence/test-runs/android.txt` |

No test failed. Two caveats for the presentation:

- **7 desktop UI tests were skipped**: `KioskFlowTest` (5) and `FxmlLoadTest` (2). They call `assumeFalse(GraphicsEnvironment.isHeadless())`, and the JRE on this machine is headless (`libawt_xawt.so` is missing; `DISPLAY=:0` did not help). Behaviour that only these tests cover (kiosk screen sequence, session end) is therefore IMPLEMENTED, not VERIFIED (SEC-76).
- **Android instrumented tests were not run** (`android/app/src/androidTest`, they need a phone or emulator): `KeystoreRefreshTokenVaultTest`, `NfcGateTest`, `UiAuditTest`. Keystore, StrongBox, biometric and NFC-gate behaviour is therefore IMPLEMENTED or PARTIAL (SEC-54, SEC-55, SEC-62).

### Addendum: the security-hardening branch merged after the audit (2026-12-08)

The branch `opt/report-ui-security` (continued as `claude/kind-shannon-0e111b`) was merged with main at `d68dd2a` after this audit. Rows SEC-84 to SEC-99 describe what it added; their `path:line` references are at that merge, not at `6da6f4d`. The rows SEC-01 to SEC-83 were not re-audited; where the merge changed one of their known limits, the Known limits table below says so. Runs for the addendum, on Windows 11 with JDK 21 and Docker 29:

| Module | Command | Tests | Pass | Fail | Skip |
|---|---|---|---|---|---|
| server | `./gradlew :server:test --rerun` | 198 | 198 | 0 | 0 |
| android | `cd android && ./gradlew testDebugUnitTest` (results up to date from a green run on the same sources) | 167 | 167 | 0 | 0 |

Server tests use Testcontainers PostgreSQL (Docker 29), so SQL constraints and triggers covered by a test ran against a real database. `WalletUnitTest` and the other `*UnitTest` classes use mocks and prove Java rules only.

Re-run of all four suites at `ed509eb8` (the merge plus documentation commits), fresh with `--rerun --no-build-cache`, logs in `security/evidence/test-runs/after-merge/`: card 17/17, server 198/198, desktop 162/162, Android unit 167/167. That machine has a display, so the 7 desktop UI tests skipped in the audit (`KioskFlowTest`, `FxmlLoadTest`) ran green. Statuses were not re-assessed from this run: SEC-76 stays IMPLEMENTED until someone checks which of its parts those tests cover.

### Addendum 2: deployment (2026-12-15)

The demo deployment (commits `6f28344` and `b243520`, `deploy/README.md`) runs the server, PostgreSQL and Caddy on one VPS at `https://103-188-242-182.sslip.io`; CI deploys `main` when someone starts the `CI` workflow on it by hand, after the tests pass (SEC-117; a push only tests). It closes SEC-82 and the pinning gap of SEC-65, and adds SEC-100 to SEC-104. None of these rows has an automated test, so none is VERIFIED; each says what was checked by hand. Checks on 2026-12-15: CI run 49467422310 green for server, Android and deploy (its health check passed); the live site answered health, catalog, download page and APK with 200; the APK from the live site, installed on the `test34` emulator (Android 14), loaded the catalog from the server as a guest with no pinning error in logcat.

## Count by status

| Status | Rows |
|---|---|
| VERIFIED | 67 (54 audited + 13 in the addendum) |
| IMPLEMENTED | 28 (20 + 2 + 6 from addendum 2: SEC-100 to SEC-103 new, SEC-65 and SEC-82 moved here) |
| PARTIAL | 4 (3 + 1) |
| KNOWN LIMIT | 1 (SEC-104; SEC-65 left this status) |
| PLANNED | 4 (SEC-82 left this status) |
| **Total** | **104** (83 + 16 + 5) |

## Index

| Id | Group | Function | Status | Green tests |
|---|---|---|---|---|
| [SEC-01](#sec-01) | Server auth | Password login: password storage | VERIFIED | 1 |
| [SEC-02](#sec-02) | Server auth | Password login: no account enumeration | VERIFIED | 2 |
| [SEC-03](#sec-03) | Server auth | Password login: equal work for unknown accounts | IMPLEMENTED | 0 |
| [SEC-04](#sec-04) | Server auth | Password login: account lockout | VERIFIED | 2 |
| [SEC-05](#sec-05) | Server auth | Rate limit on credential endpoints | VERIFIED | 3 |
| [SEC-06](#sec-06) | Server auth | Access token (JWT) | VERIFIED | 2 |
| [SEC-07](#sec-07) | Server auth | Session tokens: refresh token rotation | VERIFIED | 3 |
| [SEC-08](#sec-08) | Server auth | Logout | VERIFIED | 1 |
| [SEC-09](#sec-09) | Server auth | First login and password change | VERIFIED | 4 |
| [SEC-10](#sec-10) | Server auth | Staff login (desktop) | VERIFIED | 2 |
| [SEC-11](#sec-11) | Server access control | Role-based access, deny by default | VERIFIED | 6 |
| [SEC-12](#sec-12) | Server access control | Object ownership (IDOR) | VERIFIED | 5 |
| [SEC-13](#sec-13) | Server access control | Step-up for history and privacy | VERIFIED | 5 |
| [SEC-14](#sec-14) | Card login | Card login over NFC/desk: C7 challenge-response | VERIFIED | 8 |
| [SEC-15](#sec-15) | Card login | Card status checks and session end | VERIFIED | 3 |
| [SEC-16](#sec-16) | Card login | Card public key is write-once | VERIFIED | 1 |
| [SEC-17](#sec-17) | Card login | One live card per member | VERIFIED | 2 |
| [SEC-18](#sec-18) | Card admin | Card admin key derivation | VERIFIED | 2 |
| [SEC-19](#sec-19) | Card admin | Unlock and reset PIN: C4 admin response | VERIFIED | 4 |
| [SEC-20](#sec-20) | Card admin | The PIN never reaches the server | VERIFIED | 2 |
| [SEC-21](#sec-21) | Card admin | Kiosk reports a blocked card | VERIFIED | 3 |
| [SEC-22](#sec-22) | Circulation | Self-checkout and desk checkout: the server decides | VERIFIED | 7 |
| [SEC-23](#sec-23) | Circulation | Renewals and reservations | VERIFIED | 5 |
| [SEC-24](#sec-24) | Circulation | Desk circulation, member loans/fines views, desk fine payment | VERIFIED | 4 |
| [SEC-25](#sec-25) | Circulation | Gate check (simulated gate) | VERIFIED | 1 |
| [SEC-26](#sec-26) | Audit | Audit log | VERIFIED | 5 |
| [SEC-27](#sec-27) | Privacy | Reading history: opt-out and retention | VERIFIED | 5 |
| [SEC-28](#sec-28) | Privacy | Staff member search and detail: data minimisation | VERIFIED | 5 |
| [SEC-29](#sec-29) | Server platform | Input validation and SQL injection | VERIFIED | 4 |
| [SEC-30](#sec-30) | Server platform | Uniform errors, no internals | VERIFIED | 2 |
| [SEC-31](#sec-31) | Server platform | Security headers, no CORS, no CSRF cookie | VERIFIED | 2 |
| [SEC-32](#sec-32) | Server platform | Actuator health only | VERIFIED | 1 |
| [SEC-33](#sec-33) | Server platform | Secrets from the environment, startup refusal | VERIFIED | 2 |
| [SEC-34](#sec-34) | Server platform | TLS only on the server | IMPLEMENTED | 0 |
| [SEC-35](#sec-35) | Wallet | Money lives on the server, not on the card | IMPLEMENTED | 0 |
| [SEC-36](#sec-36) | Wallet | Wallet debit and credit rules (application level) | VERIFIED | 5 |
| [SEC-37](#sec-37) | Wallet | Wallet concurrency: row lock | PARTIAL | 1 |
| [SEC-38](#sec-38) | Wallet | Wallet database constraints and append-only ledger | IMPLEMENTED | 0 |
| [SEC-39](#sec-39) | Wallet | QR top-up rules | VERIFIED | 5 |
| [SEC-40](#sec-40) | Wallet | Annual membership fee | VERIFIED | 7 |
| [SEC-41](#sec-41) | Wallet | Pay a fine from the balance | VERIFIED | 5 |
| [SEC-42](#sec-42) | Wallet | Simulated QR confirmation endpoint is dev only | IMPLEMENTED | 0 |
| [SEC-43](#sec-43) | Wallet | Librarian cash top-up | VERIFIED | 1 |
| [SEC-44](#sec-44) | Smart card | PIN with try limit (C2) | VERIFIED | 4 |
| [SEC-45](#sec-45) | Smart card | PIN format and weak-PIN rules | VERIFIED | 6 |
| [SEC-46](#sec-46) | Smart card | Change PIN and reset PIN keep data readable | VERIFIED | 5 |
| [SEC-47](#sec-47) | Smart card | Profile and photo readable only after PIN | VERIFIED | 6 |
| [SEC-48](#sec-48) | Smart card | AES encryption at rest on the card and key wrapping | IMPLEMENTED | 0 |
| [SEC-49](#sec-49) | Smart card | On-card RSA key pair and signature (C7 on the card) | VERIFIED | 6 |
| [SEC-50](#sec-50) | Smart card | Admin login on the card (C4 side) | VERIFIED | 3 |
| [SEC-51](#sec-51) | Smart card | Session state cleared on select and deselect | VERIFIED | 2 |
| [SEC-52](#sec-52) | Smart card | Contactless refusal: NFC cannot read or change personal data | IMPLEMENTED | 0 |
| [SEC-53](#sec-53) | Android storage | Refresh token at rest: AES-256-GCM blob | VERIFIED | 5 |
| [SEC-54](#sec-54) | Android storage | Refresh token key in the Android Keystore (StrongBox when present) | IMPLEMENTED | 0 |
| [SEC-55](#sec-55) | Android storage | Optional biometric lock on the stored token | PARTIAL | 7 |
| [SEC-56](#sec-56) | Android session | Token refresh, reuse handling and sign-out | VERIFIED | 8 |
| [SEC-57](#sec-57) | Android session | Automatic sign-out after inactivity | PARTIAL | 1 |
| [SEC-58](#sec-58) | Android session | Per-install device ID | IMPLEMENTED | 0 |
| [SEC-59](#sec-59) | Android NFC | Card login over NFC (phone side) | VERIFIED | 6 |
| [SEC-60](#sec-60) | Android NFC | Book tags: read the UID only, no tag password, no tag write | IMPLEMENTED | 2 |
| [SEC-61](#sec-61) | Android hardening | Manifest and platform hardening | IMPLEMENTED | 0 |
| [SEC-62](#sec-62) | Android hardening | NFC read only in the foreground | IMPLEMENTED | 0 |
| [SEC-63](#sec-63) | Android hardening | Screenshot and overlay protection | IMPLEMENTED | 0 |
| [SEC-64](#sec-64) | Android hardening | R8 shrink and log stripping | IMPLEMENTED | 0 |
| [SEC-65](#sec-65) | Android network | Certificate pinning (release) | IMPLEMENTED | 0 |
| [SEC-66](#sec-66) | Android network | TLS only in the app | IMPLEMENTED | 0 |
| [SEC-67](#sec-67) | Android hardening | Device integrity signals (warn, never decide) | VERIFIED | 7 |
| [SEC-68](#sec-68) | Android privacy | Due-date reminders: scheduling logic | VERIFIED | 8 |
| [SEC-69](#sec-69) | Android privacy | Due-date notification: lock-screen privacy and non-exported receiver | IMPLEMENTED | 0 |
| [SEC-70](#sec-70) | Android privacy | Recommendations computed on the phone; history setting respected | VERIFIED | 4 |
| [SEC-71](#sec-71) | Android privacy | No sensitive logging; stable error mapping | IMPLEMENTED | 2 |
| [SEC-72](#sec-72) | Desktop network | Desktop TLS trust and hostname verification | VERIFIED | 8 |
| [SEC-73](#sec-73) | Desktop session | Desktop tokens in memory only; refresh and logout | VERIFIED | 6 |
| [SEC-74](#sec-74) | Desktop kiosk | Kiosk: card is authenticated before the PIN is asked | VERIFIED | 3 |
| [SEC-75](#sec-75) | Desktop kiosk | Kiosk: three wrong PINs block the card and report it | VERIFIED | 6 |
| [SEC-76](#sec-76) | Desktop kiosk | Kiosk session end: card removal, 60 s idle, wipe, logout, confirmation before paying | IMPLEMENTED | 0 |
| [SEC-77](#sec-77) | Desktop kiosk | Secrets wiped from memory after use on the desktop | IMPLEMENTED | 0 |
| [SEC-78](#sec-78) | Not done | Real payment gateway callback | PLANNED | 0 |
| [SEC-79](#sec-79) | Not done | Column encryption for CCCD, date of birth and phone | PLANNED | 0 |
| [SEC-80](#sec-80) | Not done | Real card: CAP file, JCOP install, contactless rule on hardware | PLANNED | 0 |
| [SEC-81](#sec-81) | Not done | Admin functions: manage librarian accounts, loan policy, card keys | PARTIAL (2026-12-15) | 8 |
| [SEC-82](#sec-82) | Deployment | Production TLS certificate, pins and server | IMPLEMENTED | 0 |
| [SEC-83](#sec-83) | Legal basis | Legal citations point to the current law, not the expired Decree 13/2023 | IMPLEMENTED | 0 |
| [SEC-84](#sec-84) | Server session | A revoked session's access token is refused at once | VERIFIED | 4 |
| [SEC-85](#sec-85) | Server session | Session list and revocation for the member | VERIFIED | 9 |
| [SEC-86](#sec-86) | Server session | Session limits: at most 5 per member, 90-day absolute life | VERIFIED | 5 |
| [SEC-87](#sec-87) | Server session | Step-up with freshness: a password login from the last 15 minutes | VERIFIED | 5 |
| [SEC-88](#sec-88) | Server tokens | Access tokens are typed (`at+jwt`) and audience-bound | VERIFIED | 2 |
| [SEC-89](#sec-89) | Server platform | Per-caller rate limit for signed-in requests | VERIFIED | 2 |
| [SEC-90](#sec-90) | Server auth | Password policy: 8 to 128 characters and a blocklist, with the reason returned | VERIFIED | 9 |
| [SEC-91](#sec-91) | Server staff | Staff suspend and reactivate a member and see or end the member's sessions | VERIFIED | 6 |
| [SEC-92](#sec-92) | Server privacy | Right of access: the member downloads everything the server keeps | VERIFIED | 3 |
| [SEC-93](#sec-93) | Server privacy | Right to erasure, refused while the library or the member still has a claim | VERIFIED | 8 |
| [SEC-94](#sec-94) | Server privacy | Audit retention: who-and-where cleared on history-off, erasure and after 365 days | VERIFIED | 6 |
| [SEC-95](#sec-95) | Server circulation | Self-checkout `Idempotency-Key`, `ALREADY_BORROWED_BY_YOU` and concurrency tests | VERIFIED | 9 |
| [SEC-96](#sec-96) | Android session | Inactivity limit survives the app process being killed; sign-in counts as activity | PARTIAL | 5 |
| [SEC-97](#sec-97) | Android network | A release build needs two certificate pins; pinning tested with a real TLS handshake | VERIFIED | 3 |
| [SEC-98](#sec-98) | Android network | Certificate Transparency from Android 16 | IMPLEMENTED | 0 |
| [SEC-99](#sec-99) | Supply chain | CI and Dependabot | IMPLEMENTED | 0 |
| [SEC-100](#sec-100) | Deployment | Deployment host hardening | IMPLEMENTED | 0 |
| [SEC-101](#sec-101) | Deployment | HTTPS at the edge and trusted proxy headers | IMPLEMENTED | 0 |
| [SEC-102](#sec-102) | Deployment | Release signing key and CI secrets | IMPLEMENTED | 0 |
| [SEC-103](#sec-103) | Deployment | Database backups | IMPLEMENTED | 0 |
| [SEC-104](#sec-104) | Deployment | The public demo server runs the dev profile | KNOWN LIMIT | 0 |

## Mechanisms

### SEC-01

**Password login: password storage**: status **VERIFIED**

- **Mechanism:** Argon2id hash, random salt per hash, parameters m=19456 KiB, t=2, p=1 (OWASP minimum)
- **Code:** `server/src/main/java/shelftap/server/security/Passwords.java:11`
- **Tests (green in this audit):** `SecurityTest#secretsAreStoredOnlyAsHashes` (server)
- **Threat stopped / standard:** Offline cracking of passwords after a database leak. ASVS 4.0.3 V2.4.1; OWASP Password Storage Cheat Sheet (Argon2id minimum m=19456, t=2, p=1).
- **Reason chosen (source):** Code comment `Passwords.java:8`: "Argon2id with the OWASP minimum (19 MiB, 2 passes, 1 lane)". Why not a stronger setting: not documented.
- **How it works:** `Passwords.hash` encodes with Spring Security `Argon2PasswordEncoder(16, 32, 1, 19_456, 2)` (16-byte salt, 32-byte hash, 1 lane, 19456 KiB, 2 passes). The test logs in and reads `member.password_hash`: it starts with `$argon2id$` and does not contain the password. Only the parameters are asserted by reading the code, not by a test.

### SEC-02

**Password login: no account enumeration**: status **VERIFIED**

- **Mechanism:** Same error code and message for a wrong password and an unknown email; an unknown email is locked after 5 tries exactly like a known one
- **Code:** `server/src/main/java/shelftap/server/auth/AuthService.java:66`, `server/src/main/java/shelftap/server/auth/LockoutService.java:36`
- **Tests (green in this audit):** `AuthTest#unknownEmailAndWrongPasswordLookTheSame` (server); `AuthTest#unknownEmailLocksExactlyLikeAKnownOne` (server)
- **Threat stopped / standard:** Attacker learns which emails have accounts (ASVS 4.0.3 V2.2.1 anti-automation; OWASP Authentication Cheat Sheet, "Authentication Responses").
- **Reason chosen (source):** Comment `LockoutService.java:15`: "locks the login name, known or not, so a locked account and an unknown one answer alike". Wider reason: not documented.
- **How it works:** Login failures return `INVALID_CREDENTIALS` for both cases. Lockout is keyed by SHA-256 of the login name (table `login_attempt`, `V1__schema.sql`), so unknown names are counted the same way.

### SEC-03

**Password login: equal work for unknown accounts**: status **IMPLEMENTED**

- **Mechanism:** A dummy Argon2id hash is verified when the email does not exist, so the time of a miss matches the time of a wrong password
- **Code:** `server/src/main/java/shelftap/server/security/Passwords.java:13`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Timing side channel that reveals existing accounts (ASVS 4.0.3 V2.2.1).
- **Reason chosen (source):** Code comment `Passwords.java:12`: "so an unknown email costs the same time as a wrong password". Wider reason: not documented.
- **How it works:** `Passwords.matches(raw, null)` still runs one full verification against `dummyHash`. No test measures time. Manual: log in 50 times with an unknown email and 50 times with a wrong password for a known email against the dev server; the two median latencies should be within a few ms.

### SEC-04

**Password login: account lockout**: status **VERIFIED**

- **Mechanism:** 5 failed logins inside 15 minutes lock the login name (HTTP 423 `ACCOUNT_LOCKED`, `Retry-After`); a per-key PostgreSQL advisory lock serialises parallel guesses
- **Code:** `server/src/main/java/shelftap/server/auth/LockoutService.java:38`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:66`, `server/src/main/java/shelftap/server/auth/LockoutService.java:41`
- **Tests (green in this audit):** `AuthTest#fiveFailuresLockTheAccountForTheWindow` (server); `AuthTest#unknownEmailLocksExactlyLikeAKnownOne` (server)
- **Threat stopped / standard:** Online password guessing (ASVS 4.0.3 V2.2.1; MASVS-AUTH-1).
- **Reason chosen (source):** Defaults 5 tries / 15 minutes are in `ShelfTapProperties.java` (`Auth`); why these numbers: not documented. Advisory-lock comment `LockoutService.java:37`: parallel guesses queue so they cannot all pass the count first.
- **How it works:** `assertNotLocked` counts attempts since `now - window` for the key hash; at 5 it throws `ACCOUNT_LOCKED` with the seconds until the oldest attempt expires. The test makes 5 wrong logins, sees 423, advances the clock 16 minutes and logs in. The parallel-guess behaviour of the advisory lock is not tested.
- **Note:** KNOWN LIMIT (README): lockout keys on the login name, so an attacker can lock a victim out for 15 minutes; the per-IP limit (SEC-05) slows this.

### SEC-05

**Rate limit on credential endpoints**: status **VERIFIED**

- **Mechanism:** Fixed window per client IP on password login, refresh, staff login and card challenge/auth: default 20 requests per minute, HTTP 429 `RATE_LIMITED` with `Retry-After`
- **Code:** `server/src/main/java/shelftap/server/web/RateLimitFilter.java:15`, `server/src/main/java/shelftap/server/web/RateLimiter.java:28`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:70`, `server/src/main/java/shelftap/server/web/RateLimitFilter.java:35`
- **Tests (green in this audit):** `RateLimitTest#theSixthCredentialRequestFromOneIpIsRefusedWithRetryAfter` (server); `RateLimitTest#refreshStaffLoginAndCardEndpointsShareTheSameBudget` (server); `RateLimitTest#theBudgetComesBackWhenTheWindowPasses` (server)
- **Threat stopped / standard:** Credential stuffing and brute force from one source (ASVS 4.0.3 V2.2.1, V11.1.4).
- **Reason chosen (source):** Not documented why 20/min (default in `ShelfTapProperties.java`; the test profile sets 5, `server/src/test/resources/application-test.yml`).
- **How it works:** `RateLimitFilter` matches the decoded path and calls `RateLimiter.hit(remoteAddr)`; over the budget it answers 429 with the seconds left. The test sends 5 logins from one IP (401), the 6th gets 429, another IP is unaffected.
- **Note:** KNOWN LIMIT (README): the counter is in memory on one node (`RateLimiter.java:10` comment) and keys on the socket address, so behind a reverse proxy every client shares one IP.

### SEC-06

**Access token (JWT)**: status **VERIFIED**

- **Mechanism:** HS256 JWT, 15 minutes, decoder accepts HS256 only (rejects `alg:none`), claims sub, role, amr (pwd|card), sid (refresh family), did (device), issuer checked
- **Code:** `server/src/main/java/shelftap/server/security/JwtService.java:43`, `server/src/main/java/shelftap/server/security/JwtService.java:54`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:29`
- **Tests (green in this audit):** `AuthTest#loginReturnsTokenPairWithPwdAmr` (server); `AuthTest#expiredTamperedAndForgedAccessTokensAreRejected` (server)
- **Threat stopped / standard:** Forged or replayed access tokens, algorithm-confusion (RFC 8725 §3.1-3.2; MASVS-AUTH-1).
- **Reason chosen (source):** Comment `JwtService.java:27-30`: "The decoder accepts HS256 only, so `alg: none` and key-confusion tokens are rejected." Why HS256 and not RS256: not documented.
- **How it works:** `JwtService.issue` builds the claims and signs with the key from `SHELFTAP_JWT_KEY`; `NimbusJwtDecoder.withSecretKey(key).macAlgorithm(HS256)` plus timestamp and issuer validators verify. The test forges (wrong key), tampers and expires tokens and expects 401.
- **Note:** KNOWN LIMIT (README): an access token stays valid up to 15 minutes after a block, suspension or password change; refresh tokens are revoked at once. Closed after the merge by SEC-84. One shared HMAC key, no key rotation (code: single `jwt.key`).

### SEC-07

**Session tokens: refresh token rotation**: status **VERIFIED**

- **Mechanism:** Opaque 256-bit random refresh token (30 days), only its SHA-256 stored; rotated on every use; reuse of a retired token revokes the whole family; token bound to the device ID (wrong device revokes the family)
- **Code:** `server/src/main/java/shelftap/server/auth/TokenService.java:39`, `server/src/main/java/shelftap/server/auth/TokenService.java:46`, `server/src/main/java/shelftap/server/auth/AuthService.java:103`, `server/src/main/java/shelftap/server/auth/AuthService.java:108`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:30`
- **Tests (green in this audit):** `AuthTest#refreshRotatesAndReuseRevokesTheFamily` (server); `AuthTest#refreshTokenIsBoundToItsDevice` (server); `SecurityTest#secretsAreStoredOnlyAsHashes` (server)
- **Threat stopped / standard:** Stolen refresh token replayed from another device (OAuth 2.0 Security BCP, RFC 9700, refresh-token protection; MASVS-AUTH-1; ASVS 4.0.3 V3.5.2).
- **Reason chosen (source):** Comment `AuthService.java:~99`: "A retired token came back: someone holds a copy. Kill the whole family, the thief and the owner both." Why 30 days: not documented.
- **How it works:** `TokenService.issue` makes 32 random bytes (Base64url) and stores `sha256Hex`. `AuthService.refresh` locks the row, rejects used/revoked/expired, and on a used token revokes the family and answers `TOKEN_REUSED`. The tests replay a token, check the family is dead and the audit row `REUSE_FAMILY_REVOKED` exists, then present the token from another device ID.

### SEC-08

**Logout**: status **VERIFIED**

- **Mechanism:** Logout revokes the refresh family and always answers 204 so a probe learns nothing about token validity
- **Code:** `server/src/main/java/shelftap/server/auth/AuthService.java:124`
- **Tests (green in this audit):** `AuthTest#logoutRevokesTheFamilyAndNeverLeaksTokenValidity` (server)
- **Threat stopped / standard:** Session kept alive after logout (ASVS 4.0.3 V3.3.1).
- **Reason chosen (source):** Comment `AuthService.java:122`: "Always 204 for the caller: a probe learns nothing about which tokens exist."
- **How it works:** `logout` hashes the presented token, revokes its family if found, audits `LOGOUT`. The test logs out, then refresh fails with `TOKEN_INVALID`; logging out with a garbage token still returns 204.
- **Note:** The 15-minute access token outlives logout (SEC-06 limit).

### SEC-09

**First login and password change**: status **VERIFIED**

- **Mechanism:** Staff create the account with a one-time password; `mustChangePassword` gate answers 403 `PASSWORD_CHANGE_REQUIRED` for password tokens except GET /api/me and POST /api/me/password (flag read from the database per request); change needs the current password (counted by lockout), min length 10, must differ, ends every other session
- **Code:** `server/src/main/java/shelftap/server/security/PasswordChangeGateFilter.java:44`, `server/src/main/java/shelftap/server/auth/AuthService.java:133`, `server/src/main/java/shelftap/server/auth/AuthService.java:149`, `server/src/main/java/shelftap/server/member/MeController.java:42`
- **Tests (green in this audit):** `AuthTest#mustChangePasswordGatesEveryMemberEndpointButTheThreeAllowed` (server); `AuthTest#passwordChangeEndsOtherSessionsButKeepsTheCurrentOne` (server); `PasswordChangeGateFilterUnitTest#passwordTokenStillBlockedOnAllRoutesExceptMeAndChangePassword` (server); `SecurityTest#staffRegistersAMemberWhoMustChangeTheOneTimePassword` (server)
- **Threat stopped / standard:** Reuse of the one-time password chosen by staff; session persistence after a password change (ASVS 4.0.3 V2.1.1, V2.5.1, V3.3.1).
- **Reason chosen (source):** Comment `PasswordChangeGateFilter.java:27`: flag is read from the database on each call, "so the gate lifts the moment the password changes". SPEC.md §9 (2026-11-16): members do not self-register; staff create the account after the ID check.
- **How it works:** `PasswordChangeGateFilter` runs after bearer authentication and blocks member routes while `member.mustChangePassword`. `changePassword` checks the current password, rejects reuse, rehashes, clears the flag and calls `revokeAllExcept(currentFamily)`.
- **Note:** Gap: minimum length is 10 (`MeController.java:42`, `MemberController.java:42`); ASVS 4.0.3 V2.1.1 asks for 12. No breached-password check (ASVS V2.1.7). Not in the plan.

### SEC-10

**Staff login (desktop)**: status **VERIFIED**

- **Mechanism:** Separate `/api/staff/login`, roles LIBRARIAN/ADMIN, device ID required, refresh token bound to it, inactive staff cannot refresh
- **Code:** `server/src/main/java/shelftap/server/auth/AuthController.java:55`, `server/src/main/java/shelftap/server/auth/AuthService.java:78`
- **Tests (green in this audit):** `AuthTest#staffLoginRolesAndSeparation` (server); `AuthTest#staffLoginNeedsADeviceAndItsRefreshTokenIsBoundToIt` (server)
- **Threat stopped / standard:** Member token used on staff routes and the reverse (ASVS 4.0.3 V4.1.3).
- **Reason chosen (source):** SPEC.md §1 actors table: staff and member are different actors. Why a separate endpoint: not documented.
- **How it works:** Staff tokens carry `role` LIBRARIAN or ADMIN; `resubject` refuses a refresh when the staff row is inactive.

### SEC-11

**Role-based access, deny by default**: status **VERIFIED**

- **Mechanism:** Route table in `SecurityConfig`: public (login, card challenge/auth, catalog, gate, health), MEMBER (`/api/me/**`, `/api/loans/**`, `/api/reservations/**`), LIBRARIAN/ADMIN (members, cards, desk, fines, cash top-up), everything else `denyAll()`
- **Code:** `server/src/main/java/shelftap/server/security/SecurityConfig.java:77`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:83`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:79`
- **Tests (green in this audit):** `SecurityTest#anUnauthenticatedCallGetsProblemJsonWithAStableCode` (server); `SecurityTest#errorsNeverLeakInternals` (server); `StaffMemberTest#memberEndpointsNeedAStaffToken` (server); `CardLoginTest#staffEndpointsNeedAStaffToken` (server); `DeskCirculationTest#staffCirculationEndpointsRejectMembers` (server); `WalletFlowTest#cashTopupByLibrarianIsAuditedAndMembersCannotUseStaffRoutes` (server)
- **Threat stopped / standard:** Privilege escalation, forgotten endpoint left open (ASVS 4.0.3 V4.1.1, V4.1.3; MASVS-AUTH-1).
- **Reason chosen (source):** Comment `SecurityConfig.java:29-32`: stateless bearer API, "every route not listed below is denied".
- **How it works:** `authorizeHttpRequests` lists method+path matchers and ends with `anyRequest().denyAll()`. `errorsNeverLeakInternals` asserts an unknown route answers 403 with a member token and 401 without. Members and anonymous callers are refused on staff routes in the other named tests.

### SEC-12

**Object ownership (IDOR)**: status **VERIFIED**

- **Mechanism:** Every loan, reservation, fine and top-up is looked up with the caller ID; someone else's object answers 404, not 403, so IDs cannot be probed
- **Code:** `server/src/main/java/shelftap/server/loan/LoanService.java:110`, `server/src/main/java/shelftap/server/loan/FineService.java:48`, `server/src/main/java/shelftap/server/loan/ReservationService.java:75`, `server/src/main/java/shelftap/server/wallet/TopupService.java:75`
- **Tests (green in this audit):** `LoanTest#anotherMembersLoanLooksLikeAnUnknownOne` (server); `DeskCirculationTest#memberSelfReturnOnlyReturnsOwnLoan` (server); `LoanServiceReturnUnitTest#memberCannotReturnAnotherMembersLoan` (server); `FineAndFeeCheckoutUnitTest#rejectsAnotherMembersFine` (server); `WalletFlowTest#qrTopupLifecycleAndOwnershipChecks` (server)
- **Threat stopped / standard:** Reading or acting on another member's records (ASVS 4.0.3 V4.2.1).
- **Reason chosen (source):** Why 404 instead of 403: not documented in code; the behaviour is asserted by `LoanTest#anotherMembersLoanLooksLikeAnUnknownOne`.
- **How it works:** The service layer filters by `memberId` taken from the verified token (`Caller.from(jwt).id()`), never from the request body.

### SEC-13

**Step-up for history and privacy**: status **VERIFIED**

- **Mechanism:** A card-login token (`amr=card`, possession only) is refused on `GET /api/me/history` and `PUT /api/me/privacy` with 403 `STEP_UP_REQUIRED` until the member logs in with a password; a refreshed card session stays a card session
- **Code:** `server/src/main/java/shelftap/server/security/JwtService.java:81`, `server/src/main/java/shelftap/server/member/MeController.java:92`, `server/src/main/java/shelftap/server/member/MeController.java:111`
- **Tests (green in this audit):** `CardLoginTest#aCardSessionLendsButCannotReadHistoryOrChangePrivacy` (server); `DeskCirculationTest#cardSessionWithMustChangePasswordCanCirculateButStillNeedsStepUpForHistory` (server); `StepUpTest#historyAndPrivacyStepUpErrorsKeepTheCardSession` (android); `StepUpTest#stepUpLoginSwapsInThePasswordSessionAndRevokesTheCardOne` (android); `StepUpTest#aWrongPasswordLeavesTheCardSessionUntouched` (android)
- **Threat stopped / standard:** A stolen or borrowed card exposes reading history (ASVS 4.0.3 V3.7.1; MASVS-AUTH-3).
- **Reason chosen (source):** Comment `JwtService.java:80`: "A card tap proves possession only." The server cannot check the card PIN (README limit below).
- **How it works:** `Caller.requirePasswordLogin()` throws `STEP_UP_REQUIRED` unless `amr` contains `pwd`. The Android app swaps the card session for a password session after that error and revokes the card session.
- **Note:** KNOWN LIMIT (README): for `amr=card` the server verifies only possession (C7); the PIN is checked on the chip by the kiosk and cannot be independently verified by the server.

### SEC-14

**Card login over NFC/desk: C7 challenge-response**: status **VERIFIED**

- **Mechanism:** Server issues a 32-byte `SecureRandom` nonce, single use, bound to the card ID, valid 60 s; the card signs SHA-256(cardId ‖ nonce) with RSASSA-PKCS1-v1_5; the server verifies with the public key registered at issue. The nonce is spent before anything else is checked, so a bad signature burns it
- **Code:** `server/src/main/java/shelftap/server/card/CardService.java:33`, `server/src/main/java/shelftap/server/card/CardService.java:70`, `server/src/main/java/shelftap/server/card/CardService.java:86`, `server/src/main/java/shelftap/server/card/CardCrypto.java:60`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:437`
- **Tests (green in this audit):** `CardLoginTest#realAppletSignatureLogsTheMemberIn` (server); `CardLoginTest#aNonceWorksOnceOnly` (server); `CardLoginTest#aBadSignatureFailsAndBurnsTheNonce` (server); `CardLoginTest#aSignatureOverTheWrongNonceFails` (server); `CardLoginTest#aNonceIsBoundToItsCard` (server); `CardLoginTest#aNonceExpiresAfterSixtySeconds` (server); `CardLoginTest#aCardWithoutARegisteredKeyCannotLogIn` (server); `CardLoginTest#cardEndpointsRejectBadAndUnknownIds` (server)
- **Threat stopped / standard:** Card cloning from the public card ID, replay of a recorded signature (MASVS-AUTH-1; RFC 8017 §8.2 RSASSA-PKCS1-v1_5).
- **Reason chosen (source):** `smart-card/card-spec.md` §2 row "Card signature (C7)": RSASSA-PKCS1-v1_5 with SHA-256 over `cardId ‖ nonce`; `SPEC.md` §3.2 C7. Why the card builds the padded block itself: card-spec §9 quirk 3 (`ALG_RSA_SHA_256_PKCS1` missing in the 2.2.2 API).
- **How it works:** `CardService.authenticate` consumes the nonce row (`consume` returns 0 for unknown, used or expired), checks the card is ACTIVE, then `CardCrypto.verify`. `realAppletSignatureLogsTheMemberIn` signs with the real applet in jCardSim (`JCardSimCard`).
- **Note:** Auditor note (not documented): signing needs no PIN and works while the PIN is blocked (`LibraryCardAppletTest#signingWorksWhilePinIsBlocked`), by design. A relay (reader near the card forwarding a live nonce from a server session the attacker started) is not prevented by the protocol; see SEC-13 for what the resulting token can do.

### SEC-15

**Card status checks and session end**: status **VERIFIED**

- **Mechanism:** Only an ACTIVE card gets a challenge or a token; leaving ACTIVE (blocked, lost, revoked) revokes every refresh family opened by that card; REVOKED is final; a revoked card fails C7
- **Code:** `server/src/main/java/shelftap/server/card/CardService.java:67`, `server/src/main/java/shelftap/server/card/CardService.java:223`, `server/src/main/java/shelftap/server/card/CardService.java:191`, `server/src/main/java/shelftap/server/auth/AuthService.java:165`
- **Tests (green in this audit):** `CardLoginTest#aBlockedCardIsRefusedAndItsSessionsEnd` (server); `CardLoginTest#aRevokedCardStaysRevoked` (server); `StaffMemberTest#everyStatusChangeIsAuditedWithTheStaffActor` (server)
- **Threat stopped / standard:** A lost or stolen card keeps working (MASVS-AUTH-1).
- **Reason chosen (source):** `SPEC.md` §3.2: revoking a lost card happens on the server, "A revoked card fails at C7 because the server refuses its card ID".
- **How it works:** `applyStatus` revokes tokens for the card when the new status is not ACTIVE. Refresh also re-checks `cardActive` (`AuthService.resubject`).
- **Note:** A token already issued stays valid up to 15 minutes (SEC-06 limit).

### SEC-16

**Card public key is write-once**: status **VERIFIED**

- **Mechanism:** `PUT /api/cards/{id}/public-key` accepts the same key again (no-op) but a different key answers 409 `KEY_ALREADY_REGISTERED`; a revoked card refuses it
- **Code:** `server/src/main/java/shelftap/server/card/CardService.java:175`
- **Tests (green in this audit):** `CardLoginTest#theRegisteredKeyIsWriteOnce` (server)
- **Threat stopped / standard:** A rogue librarian swaps in their own key to impersonate a member's card (MASVS-AUTH-1).
- **Reason chosen (source):** Not documented beyond the README and the test name; behaviour asserted by the test.
- **How it works:** `registerPublicKey` compares modulus and exponent with the stored key before writing.

### SEC-17

**One live card per member**: status **VERIFIED**

- **Mechanism:** Issuing a new card revokes the member's ACTIVE and BLOCKED cards; a LOST card stays as recorded; every revocation is audited
- **Code:** `server/src/main/java/shelftap/server/card/CardService.java:113`
- **Tests (green in this audit):** `CardLoginTest#issuingANewCardRevokesTheMembersOldOne` (server); `CardLoginTest#issuingRevokesActiveAndBlockedCardsButLeavesALostOneAsRecorded` (server)
- **Threat stopped / standard:** Old card keeps working after replacement.
- **Reason chosen (source):** Comment `server/src/main/java/shelftap/server/card/CardService.java:107`: "one live card per member, card-spec §5.1".
- **How it works:** `issue` loops over `findByMemberIdAndStatusIn(ACTIVE, BLOCKED)` and sets REVOKED.

### SEC-18

**Card admin key derivation**: status **VERIFIED**

- **Mechanism:** K_admin = first 16 bytes of HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId), derived on demand, never stored; K_master only in the server environment
- **Code:** `server/src/main/java/shelftap/server/card/CardCrypto.java:29`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:42`
- **Tests (green in this audit):** `StaffMemberTest#theAdminResponseAnswersTheCardsChallengeAndEveryRequestIsAudited` (server); `StartupTest#missingKeyStopsStartup` (server)
- **Threat stopped / standard:** One leaked card key opens every card; a database dump reveals admin keys (MASVS-CRYPTO-2).
- **Reason chosen (source):** `smart-card/card-spec.md` §2 and §5.1 (admin key derived on the server); why HMAC-SHA256 over a random per-card key table: not documented.
- **How it works:** The test computes the expected response with the documented formula (`expectedAdminResponse`) and asserts the server output equals it, and the response never contains the key. `K_admin` is returned to the desk once, at issue (`IssuedCard`), then wiped (SEC-77).
- **Note:** The unit test uses the same formula as the code, so it proves consistency with card-spec, not that the formula is strong.

### SEC-19

**Unlock and reset PIN: C4 admin response**: status **VERIFIED**

- **Mechanism:** Card gives a single-use 16-byte challenge; the server answers AES-128-ECB(K_admin, challenge) only to a LIBRARIAN/ADMIN, only for an ACTIVE or BLOCKED card; each request is audited with the staff ID, denials included (`CARD_ADMIN_AUTH`)
- **Code:** `server/src/main/java/shelftap/server/card/CardService.java:137`, `server/src/main/java/shelftap/server/card/CardService.java:145`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:78`
- **Tests (green in this audit):** `StaffMemberTest#theAdminResponseAnswersTheCardsChallengeAndEveryRequestIsAudited` (server); `StaffMemberTest#theAdminResponseNeedsAStaffToken` (server); `LibraryCardAppletTest#adminResponseIsCheckedAndChallengeIsSingleUse` (card); `LibraryCardAppletTest#adminResetUnblocksAndKeepsDataReadable` (card)
- **Threat stopped / standard:** Anyone resetting a member's PIN without the librarian's identity check (`SPEC.md` §3.2 C4).
- **Reason chosen (source):** `SPEC.md` §3.2 C4: "Unblock and reset PIN with the admin key, after the librarian checks the member's ID". `card-spec.md` §5.1 "Admin login (C4)".
- **How it works:** The test asserts: 200 for ACTIVE and BLOCKED, 403 `CARD_NOT_ACTIVE` for LOST, 404 for unknown, 400 for a lower-case ID, and one `CARD_ADMIN_AUTH` audit row per outcome (OK, CARD_LOST, NOT_FOUND).

### SEC-20

**The PIN never reaches the server**: status **VERIFIED**

- **Mechanism:** No database column holds a PIN; the PIN is entered on the kiosk/desk and checked on the chip; the Android card login sends no PIN
- **Code:** `server/src/main/java/shelftap/server/card/CardService.java:133`
- **Tests (green in this audit):** `StaffMemberTest#noColumnAnywhereHoldsAPin` (server); `CardLoginTest#cardLoginRunsChallengeAuthenticateAuthAndSendsNoPin` (android)
- **Threat stopped / standard:** PIN theft from a server breach (`SPEC.md` §7).
- **Reason chosen (source):** `SPEC.md` §7 and README: the PIN lives only on the card.
- **How it works:** The test queries `information_schema.columns` for any column whose name contains `pin`. Not covered by a test: the desktop sending a PIN to the server (code has no such call; `HttpLibraryApi` has no PIN field).

### SEC-21

**Kiosk reports a blocked card**: status **VERIFIED**

- **Mechanism:** `POST /api/me/card/blocked`: the card is resolved from the session's refresh family (`refresh_token.card_id`), never from client input; only `amr=card` tokens; only an ACTIVE card changes to BLOCKED; tokens of the card are revoked; audited `CARD_STATUS` actor MEMBER; it cannot unblock
- **Code:** `server/src/main/java/shelftap/server/member/MeController.java:126`, `server/src/main/java/shelftap/server/card/CardService.java:206`, `server/src/main/java/shelftap/server/card/CardService.java:215`
- **Tests (green in this audit):** `CardBlockedUnitTest#blocksTheCardOfThisSessionAndRevokesItsTokens` (server); `CardBlockedUnitTest#passwordSessionWithoutACardIsForbidden` (server); `CardBlockedUnitTest#cannotBlockSomeoneElsesCard` (server)
- **Threat stopped / standard:** A member blocks someone else's card; unblocking without a librarian.
- **Reason chosen (source):** Not documented beyond the README row.
- **How it works:** Mockito unit tests on `CardService`; there is no HTTP-level test of this route (only the unit level is covered).

### SEC-22

**Self-checkout and desk checkout: the server decides**: status **VERIFIED**

- **Mechanism:** One transaction locks the member row then the copy row (fixed order); policy checked: copy lendable, membership active, annual fee not due, no unpaid fine, loan limit 5, reservation hold; a unique partial index allows one open loan per copy
- **Code:** `server/src/main/java/shelftap/server/loan/LoanService.java:65`, `server/src/main/java/shelftap/server/loan/LoanService.java:75`, `server/src/main/java/shelftap/server/loan/LoanService.java:78`, `server/src/main/java/shelftap/server/loan/LoanService.java:81`, `server/src/main/resources/db/migration/V1__schema.sql:70`
- **Tests (green in this audit):** `LoanTest#twoMembersTappingTheSameTagNeverBothWin` (server); `LoanTest#oneMemberTappingManyTagsAtOnceCannotBeatTheLimit` (server); `LoanTest#theSixthLoanHitsTheLimit` (server); `LoanTest#anUnpaidFineBlocksNewLoansUntilPaid` (server); `LoanTest#aSuspendedMemberCannotBorrowOrReserve` (server); `LoanTest#aCopyOnLoanCannotBeTakenAgain` (server); `FineAndFeeCheckoutUnitTest#checkoutIsBlockedWhenAnnualFeeIsDue` (server)
- **Threat stopped / standard:** Double-borrow race (ASVS 4.0.3 V11.1.6), client deciding a loan (`CLAUDE.md` key rule: the app never decides whether a book may leave).
- **Reason chosen (source):** Comment `LoanService.java:57`: "Locks the member row, then the copy row (always in that order, so no deadlock)"; schema comment `V1__schema.sql:69`: database backstop for the row lock.
- **How it works:** The race tests fire 4 parallel taps on one tag (exactly one 201, three 409) and 9 parallel taps by one member against the limit. The app sends only a tag UID (SEC-60).
- **Since addendum 7:** the checks are one eligibility function that also serves the desk tickets and `POST /api/desk/tickets/check`, which lists every reason instead of the first (`TicketTest#checkNamesEveryProblemAndTheCheckoutTheFirst`).

### SEC-23

**Renewals and reservations**: status **VERIFIED**

- **Mechanism:** Policy on the server: one renewal, none if overdue or reserved by someone else; one open reservation per member and title (unique index); holds expire and pass on
- **Code:** `server/src/main/java/shelftap/server/loan/LoanService.java:120`, `server/src/main/java/shelftap/server/loan/LoanService.java:122`, `server/src/main/resources/db/migration/V1__schema.sql:84`
- **Tests (green in this audit):** `LoanTest#renewExtendsOnceThenRefuses` (server); `LoanTest#anOverdueLoanCannotBeRenewed` (server); `LoanTest#renewIsRefusedWhileAnotherMemberWaitsForTheTitle` (server); `LoanTest#reserveAndCancel` (server); `LoanTest#aMemberCannotReserveATitleTheyAlreadyHaveOut` (server)
- **Threat stopped / standard:** Client-side policy bypass.
- **Reason chosen (source):** `SPEC.md` §6.2 loan policy defaults.
- **How it works:** `LoanService.renew` and `ReservationService` evaluate policy under row locks.

### SEC-24

**Desk circulation, member loans/fines views, desk fine payment**: status **VERIFIED**

- **Mechanism:** Staff-only routes; `MemberDetail` carries no loans or history; loans and fines are fetched through dedicated audited endpoints (`MEMBER_LOANS_VIEW`, `MEMBER_FINES_VIEW`); fine payment locks the fine row and refuses a second payment with 409
- **Code:** `server/src/main/java/shelftap/server/member/MemberController.java:84`, `server/src/main/java/shelftap/server/member/MemberController.java:90`, `server/src/main/java/shelftap/server/loan/FineService.java:36`
- **Tests (green in this audit):** `DeskCirculationTest#deskCheckoutReturnFinePaymentAndMemberLoanFineViewsWorkEndToEnd` (server); `DeskCirculationTest#staffCirculationEndpointsRejectMembers` (server); `FineServiceUnitTest#rejectsAlreadyPaidFineWithConflict` (server); `FineServiceUnitTest#paysAnUnpaidFineAndWritesAudit` (server)
- **Threat stopped / standard:** Staff over-reach on personal data; double payment (Law 91/2025/QH15 Điều 3 khoản 2: process only within a specific, clear scope and purpose; see SEC-28).
- **Reason chosen (source):** Not documented beyond the README row.
- **How it works:** Dedicated `auditView` calls write the audit row before returning the list.

### SEC-25

**Gate check (simulated gate)**: status **VERIFIED**

- **Mechanism:** `GET /api/gate/{tagId}` needs the `X-Gate-Key` header, compared in constant time (digest compare), key read from `SHELFTAP_GATE_KEY`; answer is only `{tagId, onLoan}`; bad keys are audited
- **Code:** `server/src/main/java/shelftap/server/loan/GateController.java:43`, `server/src/main/java/shelftap/server/security/Hashing.java:26`, `server/src/main/java/shelftap/server/loan/GateController.java:44`
- **Tests (green in this audit):** `LoanTest#theGateSeesLoanStatusWithItsDeviceKey` (server)
- **Threat stopped / standard:** Gate endpoint used to probe loans; timing attack on the key.
- **Reason chosen (source):** Comment `Hashing.java:24`: compares digests "so the comparison takes the same time whatever the lengths or the first differing byte".
- **How it works:** The test checks correct key (200, yes/no only), wrong key, missing key, key one char short (all 403 `FORBIDDEN`), unknown tag (404), and that a member token is not a gate key.
- **Note:** The gate itself is simulated (`SPEC.md` §8 out of scope). Constant-time is by code reading; no timing test.

### SEC-26

**Audit log**: status **VERIFIED**

- **Mechanism:** Every auth, card, circulation, wallet and staff-read action writes who/what/target/outcome/IP/device ID; the `X-Device-Integrity` header is stored only if it holds known flags; a trigger rejects UPDATE and DELETE on `audit_log`; no foreign keys so the log survives its rows
- **Code:** `server/src/main/java/shelftap/server/audit/AuditService.java:75`, `server/src/main/java/shelftap/server/audit/AuditService.java:93`, `server/src/main/resources/db/migration/V1__schema.sql:149`, `server/src/main/resources/db/migration/V1__schema.sql:155`
- **Tests (green in this audit):** `SecurityTest#theAuditLogCannotBeChangedOrDeleted` (server); `LoanTest#everyCirculationActionAndDenialIsAudited` (server); `StaffMemberTest#everyStatusChangeIsAuditedWithTheStaffActor` (server); `StaffMemberTest#detailHasTheFullRecordAndEveryCardNewestFirstAndIsAudited` (server); `AuthTest#refreshRotatesAndReuseRevokesTheFamily` (server)
- **Threat stopped / standard:** Repudiation and tampering with the trail (ASVS 4.0.3 V7.1; MASVS-n/a server side).
- **Reason chosen (source):** Schema comment `V1__schema.sql:133`: "No foreign keys: the log must outlive and never block the rows it describes." Comment `V1__schema.sql:148`: append-only through SQL row operations.
- **How it works:** `LoanTest#everyCirculationActionAndDenialIsAudited` asserts outcome, actor, device ID, IP and that `X-Device-Integrity: root, emulator, <script>` is stored as `root,emulator`. `SecurityTest` asserts DELETE and UPDATE fail with "append-only".
- **Note:** KNOWN LIMIT (audit finding): the trigger is `before update or delete ... for each row`; it does not stop `TRUNCATE`, a table owner dropping the trigger, or a superuser. Correction to the old README: the Android app sends `X-Device-Integrity` only on login, refresh and card-auth (`Apis.kt:15,18,30`), not on loan calls, so integrity flags appear on the auth audit rows, not on app-originated `LOAN_OUT` rows; the device ID comes from the token on every row.
- **Since addendum 7:** a read repeated within 5 minutes is not written again (SEC-131). New actions: `TICKET_CREATE`, `TICKET_HANDOVER`, `TICKET_CANCEL`, `TICKETS_VIEW`, `MEMBER_BILLS_VIEW`, `MEMBER_PAYMENTS_VIEW`, `WALLET_REFUND`, and `BILLS_PAY` for a refusal. Those whose target is a member are in the retention scrub list (`Retention.java:63`).

### SEC-27

**Reading history: opt-out and retention**: status **VERIFIED**

- **Mechanism:** Member can turn history off (password session only, SEC-13); returned loans lose the member link after 365 days, or at once when history is off; loans with an unpaid fine keep the link until paid, then the fine loses the book; nothing personal in logs
- **Code:** `server/src/main/java/shelftap/server/loan/Retention.java:49`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:75`, `server/src/main/java/shelftap/server/member/MemberService.java:138`, `server/src/main/java/shelftap/server/member/MeController.java:112`
- **Tests (green in this audit):** `PrivacyTest#turningHistoryOffHidesItAndUnlinksWhatIsStored` (server); `PrivacyTest#withHistoryOffAReturnNeverLinksTheLoanToTheMember` (server); `PrivacyTest#retentionUnlinksReturnedLoansAfterTheRetentionPeriod` (server); `PrivacyTest#anUnpaidFineKeepsTheLinkUntilItIsPaidThenTheFineLosesTheBook` (server); `PrivacyTest#historyListsReturnedLoansOnly` (server)
- **Threat stopped / standard:** Long-term profiling of what a member reads (Law 91/2025/QH15 Điều 3 khoản 3: keep data only as long as the purpose needs; Điều 14 khoản 1 điểm b: delete when the purpose is done; reading history is assessed against NĐ 356/2025 Điều 4 khoản 1, see `security/phan-tich-du-lieu-ma-hoa.md` §2; MASVS-PRIVACY-1).
- **Reason chosen (source):** Code comment `ShelfTapProperties.java:74`: "De-identification (Law 91/2025/QH15 Điều 2 khoản 11): returned loans lose their member link after this long." (It named Decree 13/2023, which expired on 2026-01-01; replaced under SEC-83.) Why 365 days: not documented.
- **How it works:** `Retention.anonymise` sets `loan.member_id = null` for returned loans past the cutoff (hourly scheduled run `@Scheduled`, plus `run()` in tests) and detaches paid fines.
- **Note:** LEGAL BASIS CHANGED (audit finding F-1): the earlier README, `CLAUDE.md` and `SPEC.md` cite Decree 13/2023. That decree expired on 2026-01-01 (NĐ 356/2025/NĐ-CP Điều 42 khoản 2). Current basis: Law 91/2025/QH15 and NĐ 356/2025/NĐ-CP. Reading history is assessed against NĐ 356/2025 Điều 4 khoản 1 (sensitive personal data) and protected under khoản 2; the clause-by-clause analysis is in `security/phan-tich-du-lieu-ma-hoa.md` §2. The stale citations in code, UI and spec were replaced (SEC-83).
- **Since addendum 7:** a ticket loses its reservation time with the loan's member link (SEC-129). Closed reservations are deleted since addendum 8 (SEC-135).

### SEC-28

**Staff member search and detail: data minimisation**: status **VERIFIED**

- **Mechanism:** Search list shows the national ID masked (`********1234`) and no phone or date of birth; a CCCD or phone matches only when typed whole; LIKE wildcards escaped and bound as parameters; page size and query length capped; the detail read (full record) is audited `MEMBER_VIEW`; loans/history never in the detail
- **Code:** `server/src/main/java/shelftap/server/member/MemberService.java:93`, `server/src/main/java/shelftap/server/member/MemberService.java:100`, `server/src/main/java/shelftap/server/member/MemberRepository.java:32`, `server/src/main/java/shelftap/server/member/MemberService.java:80`
- **Tests (green in this audit):** `MemberServiceUnitTest#aCccdIsMaskedToItsLastFourDigits` (server); `MemberServiceUnitTest#likeWildcardsAreEscaped` (server); `StaffMemberTest#searchMatchesNamePartsEmailAndOnlyAWholePhoneOrCccd` (server); `StaffMemberTest#searchValidatesItsParameters` (server); `StaffMemberTest#detailHasTheFullRecordAndEveryCardNewestFirstAndIsAudited` (server)
- **Threat stopped / standard:** Staff enumerating national IDs or phone numbers; SQL wildcard abuse (Law 91/2025/QH15 Điều 3 khoản 2: scope and purpose; ASVS 4.0.3 V5.3.4).
- **Reason chosen (source):** Repository comment `MemberRepository.java:28-29`: "the CCCD and the phone only match whole, so a partial national ID or phone number cannot be probed".
- **How it works:** JPQL query with `escape '!'` on name and email, equality on phone and CCCD.
- **Since addendum 7:** search also matches member id, card id, ticket code and the books of open loans and reservations (SEC-130), and the query moved to `member/MemberSearch.java`. The detail adds `card`, the one card that counts, and still no loans or history.

### SEC-29

**Input validation and SQL injection**: status **VERIFIED**

- **Mechanism:** Bean Validation on request records (sizes, formats), JPA/JDBC bind parameters, request body cap 16 KB (413 before reading), page-size cap
- **Code:** `server/src/main/java/shelftap/server/web/RequestSizeFilter.java:29`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:25`, `server/src/main/java/shelftap/server/auth/AuthController.java:19`
- **Tests (green in this audit):** `CatalogTest#likeWildcardsAndSqlInjectionAreInert` (server); `CatalogTest#pagingAndTheSizeCap` (server); `SecurityTest#anOversizedBodyIsRefusedBeforeItIsRead` (server); `SecurityTest#injectionAttemptsInCredentialsJustFail` (server)
- **Threat stopped / standard:** SQL injection, oversized bodies (ASVS 4.0.3 V5.3.4, V5.1.3; MASVS-CODE-4 is the client counterpart).
- **Reason chosen (source):** Comment `RequestSizeFilter.java:15`: a declared Content-Length over the limit is refused, and a chunked body is cut off while it is read. Why 16 KB: not documented.
- **How it works:** The oversize test posts a 20 000-char password and expects 413 `VALIDATION_FAILED`.

### SEC-30

**Uniform errors, no internals**: status **VERIFIED**

- **Mechanism:** Every error leaves as `application/problem+json` with a stable `code`; unexpected faults are logged server-side and never shown; Spring error attributes (message, stack trace, binding errors) disabled; IDs are random UUIDs
- **Code:** `server/src/main/java/shelftap/server/web/GlobalExceptionHandler.java:27`, `server/src/main/resources/application.yml:31`, `server/src/main/java/shelftap/server/web/Problems.java:18`
- **Tests (green in this audit):** `SecurityTest#errorsNeverLeakInternals` (server); `SecurityTest#anUnauthenticatedCallGetsProblemJsonWithAStableCode` (server)
- **Threat stopped / standard:** Information disclosure through error pages (ASVS 4.0.3 V7.4.1).
- **Reason chosen (source):** Comment `GlobalExceptionHandler.java:16`: "Unexpected faults are logged here and never shown to the client."
- **How it works:** The test sends malformed JSON, missing fields, unknown routes and bad IDs and asserts the body never contains `Exception`, `at shelftap`, `org.springframework`, `SQL`, `jdbc` or `postgres`. Server log statements are listed in `evidence/static-checks.txt`: none logs a credential or token; `AnnualFeeJob.java:31` logs a member UUID and an exception message, and the dev seed logs the demo account e-mail (dev profile only).

### SEC-31

**Security headers, no CORS, no CSRF cookie**: status **VERIFIED**

- **Mechanism:** HSTS (1 year, includeSubDomains), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`; CORS and CSRF off because the API is stateless bearer-token
- **Code:** `server/src/main/java/shelftap/server/security/SecurityConfig.java:64`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:66`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:57`
- **Tests (green in this audit):** `SecurityTest#securityHeadersAreOnSuccessAndErrorResponses` (server); `SecurityTest#thereIsNoCorsAndNoCsrfCookie` (server)
- **Threat stopped / standard:** Clickjacking, MIME sniffing, downgrade (ASVS 4.0.3 V14.4.3, V14.4.4, V14.4.5).
- **Reason chosen (source):** Comment `SecurityConfig.java:29-32`: "CSRF is off because there is no cookie session for a forged request to ride on, CORS is off because no browser client exists".
- **How it works:** The test reads headers on public and error paths and checks no cookies are set and no `Access-Control-Allow-Origin` appears for a hostile `Origin`.

### SEC-32

**Actuator health only**: status **VERIFIED**

- **Mechanism:** Only `/actuator/health` is exposed, no details; other actuator paths answer 401/403
- **Code:** `server/src/main/resources/application.yml:39`, `server/src/main/resources/application.yml:42`
- **Tests (green in this audit):** `SecurityTest#onlyHealthIsExposed` (server)
- **Threat stopped / standard:** Information exposure through management endpoints (ASVS 4.0.3 V14.3).
- **Reason chosen (source):** Not documented.
- **How it works:** The test calls `/actuator/health` (200, no `components`) and `/actuator/env` (401 anonymous, 403 member).

### SEC-33

**Secrets from the environment, startup refusal**: status **VERIFIED**

- **Mechanism:** JWT key, K_master, gate key and DB password come from environment variables; a missing, non-Base64 or under-32-byte key stops the server at startup; `.env` is git-ignored and `.env.example` has empty values
- **Code:** `server/src/main/java/shelftap/server/config/Secrets.java:7`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:33`, `server/.env.example:8`, `.gitignore:5`
- **Tests (green in this audit):** `StartupTest#missingKeyStopsStartup` (server); `StartupTest#shortOrMalformedKeyStopsStartup` (server)
- **Threat stopped / standard:** Hard-coded or weak secrets committed to a public repo (OWASP Secrets Management Cheat Sheet).
- **Reason chosen (source):** Comment `Secrets.java:5`: "Messages name the variable, never the value." `.gitignore` comment: "Secrets and dev keys never enter this public repo".
- **How it works:** `ShelfTapProperties` record constructors call `Secrets.check`, so Spring fails to bind and the context does not start.
- **Note:** Dev profile seeds demo accounts only when `SHELFTAP_DEV_*_PASSWORD` variables are set (`DevSeed.java:69`).

### SEC-34

**TLS only on the server**: status **IMPLEMENTED**

- **Mechanism:** HTTPS on 8443 with no plain-HTTP listener; `enabled-protocols: TLSv1.3,TLSv1.2`; keystore from the environment (PKCS12)
- **Code:** `server/src/main/resources/application.yml:27`, `server/src/main/resources/application.yml:22`, `server/scripts/dev-tls.sh:18`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Traffic interception, downgrade (ASVS 4.0.3 V9.1.1, V9.1.2; MASVS-NETWORK-1).
- **Reason chosen (source):** Comment `application.yml:21`: "TLS only: there is no plain HTTP listener."
- **How it works:** Server tests use MockMvc and do not open a TLS socket, so no test asserts the protocol list. Manual: start the server with the dev profile, then `openssl s_client -connect localhost:8443 -tls1_1` must fail and `-tls1_3` succeed; `curl http://localhost:8443/` must fail.

### SEC-35

**Money lives on the server, not on the card**: status **IMPLEMENTED**

- **Mechanism:** Balance is `member.balance_vnd` on the server; the applet has no balance command, so cloning or rolling back a chip cannot create or restore money
- **Code:** `server/src/main/resources/db/migration/V2__wallet.sql:5`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:26`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Clone/rollback of stored value on a smart card (MASVS n/a; design decision).
- **Reason chosen (source):** `SPEC.md` §8: "a stored-value balance on the card would be a second money ledger that has to resist cloning and rollback"; decision logged `SPEC.md` §9 (2026-11-12).
- **How it works:** The applet's command set (`LibraryCardApplet.java` lines for `INS_*`) has issue, PIN, challenge, profile, photo, status, authenticate and public-key commands only. Show: list the INS constants; show `member.balance_vnd` in `V2__wallet.sql`.

### SEC-36

**Wallet debit and credit rules (application level)**: status **VERIFIED**

- **Mechanism:** Credit needs amount > 0; debit refuses when balance < amount (409 `INSUFFICIENT_BALANCE`) before any write; exact-balance debit leaves 0; every change writes exactly one `wallet_tx` row with `balance_after`
- **Code:** `server/src/main/java/shelftap/server/wallet/WalletService.java:72`, `server/src/main/java/shelftap/server/wallet/WalletService.java:71`, `server/src/main/java/shelftap/server/wallet/WalletService.java:65`
- **Tests (green in this audit):** `WalletUnitTest#debitNeverMakesBalanceNegativeAndWritesNoTransaction` (server); `WalletUnitTest#debitOfExactBalanceLeavesZeroAndOneLedgerRow` (server); `WalletUnitTest#creditRejectsNonPositiveAmounts` (server); `WalletTransactionUnitTest#insufficientBalanceReachesTheCallerAsItselfAndItsTransactionCommits` (server); `WalletFlowTest#payFineFromBalanceRulesAndAnnualFeeCollection` (server)
- **Threat stopped / standard:** Negative balances, silent balance changes (ASVS 4.0.3 V11.1; business-logic).
- **Reason chosen (source):** Comment `WalletService.java:19`: "Every balance change locks the member row (PESSIMISTIC_WRITE), enforces balance >= 0".
- **How it works:** `WalletUnitTest` uses Mockito repositories (no database): it proves the Java rules. `WalletFlowTest` runs the real database end to end.
- **Note:** Correction to the old README: "the sum of `amount_vnd` per member always equals the balance" holds by construction (credits are stored positive, debits negative at `WalletService.java:87`, and every change goes through `WalletService`), but no constraint enforces it and no test asserts it. Show it with SQL: `select m.id from member m where m.balance_vnd <> coalesce((select sum(t.amount_vnd) from wallet_tx t where t.member_id = m.id), 0);` returns no rows on a database that only the server touched.

### SEC-37

**Wallet concurrency: row lock**: status **PARTIAL**

- **Mechanism:** Each balance change takes `SELECT ... FOR UPDATE` on the member row (`PESSIMISTIC_WRITE`), so two parallel payments cannot spend the same money; a fine is locked first, then the member row
- **Code:** `server/src/main/java/shelftap/server/member/MemberRepository.java:18`, `server/src/main/java/shelftap/server/wallet/WalletService.java:54`, `server/src/main/java/shelftap/server/loan/FineService.java:31`, `server/src/main/java/shelftap/server/wallet/TopupService.java:86`
- **Tests (green in this audit):** `WalletTransactionUnitTest#insufficientBalanceReachesTheCallerAsItselfAndItsTransactionCommits` (server)
- **Threat stopped / standard:** Double spend through parallel requests (ASVS 4.0.3 V11.1.6).
- **Reason chosen (source):** Comment `WalletService.java:19` and `Member.java:20` (balance only changed under `MemberRepository.lockById`).
- **How it works:** Built: the lock call. Missing: no test fires parallel debits at a real database (the loan race tests in SEC-22 do this for loans only). The unit test asserts `lockById` is called inside a transaction using a mock. Missing part to make it VERIFIED: a `WalletFlowTest`-style race test with 4 parallel `pay-from-balance` calls on a balance that covers one.

### SEC-38

**Wallet database constraints and append-only ledger**: status **IMPLEMENTED**

- **Mechanism:** `CHECK (balance_vnd >= 0)`, `CHECK (balance_after >= 0)`, `CHECK (amount_vnd > 0)` on top-ups; trigger `wallet_tx_append_only` rejects UPDATE and DELETE on `wallet_tx`
- **Code:** `server/src/main/resources/db/migration/V2__wallet.sql:5`, `server/src/main/resources/db/migration/V2__wallet.sql:23`, `server/src/main/resources/db/migration/V2__wallet.sql:35`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** A bug or a rogue SQL session rewriting history or driving a balance negative (database backstop to SEC-36).
- **Reason chosen (source):** Comment `V2__wallet.sql:1-2` and README; why a trigger: same pattern as `audit_log` (`V1__schema.sql:148`).
- **How it works:** No test attempts the SQL. Manual: with the dev database, `update wallet_tx set amount_vnd = 0;` fails with `wallet_tx is append-only`; `update member set balance_vnd = -1;` fails the check constraint. Same limit as SEC-26: TRUNCATE and owner/superuser bypass.

### SEC-39

**QR top-up rules**: status **VERIFIED**

- **Mechanism:** Amount 10.000..2.000.000 VND; order expires after 10 minutes; confirming twice credits once; an expired order cannot be confirmed; someone else's top-up answers 404
- **Code:** `server/src/main/java/shelftap/server/wallet/TopupService.java:21`, `server/src/main/java/shelftap/server/wallet/TopupService.java:23`, `server/src/main/java/shelftap/server/wallet/TopupService.java:86`
- **Tests (green in this audit):** `WalletUnitTest#createRejectsAmountsOutsideTheRangeAndExpiresInTenMinutes` (server); `WalletUnitTest#confirmingATopupTwiceCreditsOnce` (server); `WalletUnitTest#expiredTopupCannotBeConfirmed` (server); `WalletFlowTest#qrTopupLifecycleAndOwnershipChecks` (server); `WalletFlowTest#expiredTopupReportsExpired` (server)
- **Threat stopped / standard:** Replay of a payment confirmation; unlimited credit (a real gateway adds SEC-78).
- **Reason chosen (source):** Limits and TTL are constants in `TopupService.java:21-23`; why those values: not documented.
- **How it works:** `confirm` locks the top-up row and only a PENDING, unexpired order credits; the second call returns the PAID order without a second credit.
- **Since addendum 7:** a `settle` top-up is exactly the shortfall, so the 10.000 and 2.000.000 VND limits do not apply to it (SEC-132).

### SEC-40

**Annual membership fee**: status **VERIFIED**

- **Mechanism:** Nightly job (00:05 library time) and checkout-time check charge the fee when due and funded; checkout is blocked with `MEMBERSHIP_FEE_DUE` while it is overdue; the due date uses the library time zone, not UTC
- **Code:** `server/src/main/java/shelftap/server/wallet/AnnualFeeJob.java:25`, `server/src/main/java/shelftap/server/wallet/FeeService.java:54`, `server/src/main/java/shelftap/server/loan/LoanService.java:75`
- **Tests (green in this audit):** `WalletUnitTest#chargeIfDueChargesExactlyOneYearWhenDueAndFunded` (server); `WalletUnitTest#chargeIfDueDoesNothingWhenNotDueOrNotFunded` (server); `WalletTransactionUnitTest#nightlyJobChargesEachMemberInATransaction` (server); `LibraryZoneFeeUnitTest#feeExpiredYesterdayInLibraryZoneIsChargedAndBlocksCheckout` (server); `LibraryZoneCheckoutUnitTest#feeExpiredYesterdayInLibraryZoneBlocksCheckout` (server); `FineAndFeeCheckoutUnitTest#checkoutIsBlockedWhenAnnualFeeIsDue` (server); `WalletFlowTest#payFineFromBalanceRulesAndAnnualFeeCollection` (server)
- **Threat stopped / standard:** Money-handling integrity: double charge, wrong due date.
- **Reason chosen (source):** `SPEC.md` §6.2 and §8; time-zone reason in `application.yml:46` comment ("The server clock itself stays UTC").
- **How it works:** Per-member transactions in the job so one failure does not stop the rest (`WalletTransactionUnitTest`).
- **Note:** KNOWN LIMIT (README): the nightly job runs on one node, no refund flow.
- **Since addendum 7:** staff can pay the balance back in cash (SEC-132); a paid fee still cannot be refunded.

### SEC-41

**Pay a fine from the balance**: status **VERIFIED**

- **Mechanism:** Member pays only their own unpaid fine: member row locked first, then the fine row (since addendum 7, the order of every payment path, SEC-132); already paid answers 409 `CONFLICT`; insufficient balance leaves the fine unpaid; audited `FINE_PAY` (`OK_BALANCE`, denials included); the Android app calls this route; since 2026-12-25 the desktop kiosk pays through the bills instead (SEC-132)
- **Code:** `server/src/main/java/shelftap/server/loan/FineService.java:47`, `server/src/main/java/shelftap/server/loan/FineService.java:66`, `server/src/main/java/shelftap/server/member/MeController.java:149`
- **Tests (green in this audit):** `FineAndFeeCheckoutUnitTest#paysOwnFineFromBalance` (server); `FineAndFeeCheckoutUnitTest#rejectsAnotherMembersFine` (server); `FineAndFeeCheckoutUnitTest#rejectsAlreadyPaidFine` (server); `FineAndFeeCheckoutUnitTest#insufficientBalanceLeavesFineUnpaid` (server); `WalletFlowTest#payFineFromBalanceRulesAndAnnualFeeCollection` (server)
- **Threat stopped / standard:** Paying another member's fine, double payment.
- **Reason chosen (source):** Comment on `FineService.payFromBalance`: "Member row is locked first, then the fine row" (fixed lock order).
- **How it works:** Server tests prove the server side. The confirmation dialog is client behaviour (`KioskMemberController.java:466-470`, SEC-76).

### SEC-42

**Simulated QR confirmation endpoint is dev only**: status **IMPLEMENTED**

- **Mechanism:** `POST /api/dev/topups/{id}/confirm` exists only under Spring profile `dev` (`@Profile("dev")`); outside `dev` the security rules do not permit the path and `anyRequest().denyAll()` applies; QR content is a simulated string
- **Code:** `server/src/main/java/shelftap/server/wallet/DevTopupController.java:16`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:73`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Free money through an unauthenticated confirm endpoint in production.
- **Reason chosen (source):** Class comment `DevTopupController.java:12`: "Dev-only simulated bank-transfer callback (returns 404 outside profile dev)". Real gateway: SEC-78.
- **How it works:** `WalletFlowTest` (class comment lines 19-20) states it bypasses the endpoint and calls `TopupService.confirm`, so no test hits the route. Manual: run without `dev`: `curl -k -X POST https://localhost:8443/api/dev/topups/<uuid>/confirm` must not return 200; with `dev` it does.

### SEC-43

**Librarian cash top-up**: status **VERIFIED**

- **Mechanism:** `POST /api/members/{id}/wallet/cash-topup` is LIBRARIAN/ADMIN only, audited `WALLET_CASH_TOPUP`, amount limited to 10.000..2.000.000 per request; the desk app asks for confirmation
- **Code:** `server/src/main/java/shelftap/server/wallet/TopupService.java:113`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:79`, `desktop/src/main/java/shelftap/desktop/ui/WalletPaneController.java:90`
- **Tests (green in this audit):** `WalletFlowTest#cashTopupByLibrarianIsAuditedAndMembersCannotUseStaffRoutes` (server)
- **Threat stopped / standard:** Insider credits money without trace.
- **Reason chosen (source):** Not documented beyond README.
- **How it works:** The test checks role refusal for members and the audit row.
- **Note:** KNOWN LIMIT (README): no daily limit per librarian, only the per-request cap.

### SEC-44

**PIN with try limit (C2)**: status **VERIFIED**

- **Mechanism:** `OwnerPIN` with 3 tries; wrong PIN answers `63Cx` (x tries left), a blocked card `6983`; a correct PIN resets the counter; 3 wrong PINs block the card
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:49`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:76`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:253`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:45`
- **Tests (green in this audit):** `LibraryCardAppletTest#threeWrongPinsBlockTheCard` (card); `LibraryCardAppletTest#correctPinResetsTheTryCounter` (card); `JcardsimCardServiceTest#threeWrongPinsBlock` (desktop); `ApduTest#pinStatusWords` (desktop)
- **Threat stopped / standard:** PIN guessing on a card in a hostile reader (Java Card `OwnerPIN` API; ISO/IEC 7816-4 VERIFY).
- **Reason chosen (source):** `smart-card/requirements.md` checkpoint 1: "PIN: create it, change it and verify it, with a limit on wrong attempts"; `SPEC.md` §3.2 C2 and card-spec §3.
- **How it works:** `checkPin` refuses at 0 tries (`6983`), otherwise `pin.check`; the counter is the platform's persistent `OwnerPIN` counter.
- **Note:** The desktop contract tests run the same cases against jCardSim and the fake; the real card is not available (SEC-80).

### SEC-45

**PIN format and weak-PIN rules**: status **VERIFIED**

- **Mechanism:** Applet accepts only 6 ASCII digits (else `6A80`); the desktop additionally rejects six equal digits and straight runs at issue, change and reset (never on VERIFY); PIN fields cleared after use
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:292`, `desktop/src/main/java/shelftap/desktop/util/PinRules.java:38`, `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java:83`
- **Tests (green in this audit):** `LibraryCardAppletTest#issueRejectsNonDigitPinAndWrongLength` (card); `LibraryCardAppletTest#changePinRejectsBadNewPinWithoutUsingATry` (card); `PinRulesTest#requireThrowsWithReason` (desktop); `PinRulesTest#repeatMustMatch` (desktop); `PinRulesTest#rejectsNull` (desktop); `CardFlowsTest#issueRefusesWeakPinsBeforeTouchingServerOrCard` (desktop)
- **Threat stopped / standard:** Trivial PINs; with a 10^6 key space the 3-try limit is the real defence (`SPEC.md` §7).
- **Reason chosen (source):** `PinRules.java` class comment cites `smart-card/mo-ta-bai-toan.md` §6 (file path in comment; the audit did not open it).
- **How it works:** `PinRules.problem` returns a Vietnamese message for each rule; `CardFlows` calls it before any APDU is sent. The parameterized cases `rejectsOneDigitSixTimes`, `rejectsStraightRuns`, `rejectsAnythingButSixAsciiDigits` and `acceptsOrdinaryPins` are logged as `PinRulesTest#[n] "<pin>"` lines (all PASS in `evidence/test-runs/desktop.txt`).

### SEC-46

**Change PIN and reset PIN keep data readable**: status **VERIFIED**

- **Mechanism:** CHANGE PIN checks the old PIN (uses a try), rewraps the data key under the new PIN and updates the PIN inside one `JCSystem` transaction; RESET PIN needs the admin login
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:236`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:267`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:337`
- **Tests (green in this audit):** `LibraryCardAppletTest#changePinKeepsDataReadable` (card); `LibraryCardAppletTest#changePinRejectsBadNewPinWithoutUsingATry` (card); `LibraryCardAppletTest#adminResetUnblocksAndKeepsDataReadable` (card); `JcardsimCardServiceTest#changePin` (desktop); `JcardsimCardServiceTest#adminUnlockAndResetRestoresThreeTries` (desktop)
- **Threat stopped / standard:** A card pulled mid-command left with a PIN and a wrapped key that disagree (card-spec §3).
- **Reason chosen (source):** `smart-card/card-spec.md:38`: "CHANGE PIN and RESET PIN rewrap DK and update the PIN inside one `JCSystem` transaction".
- **How it works:** Jcardsim does not simulate pulling the card mid-transaction; atomicity itself is by code reading.

### SEC-47

**Profile and photo readable only after PIN**: status **VERIFIED**

- **Mechanism:** READ/UPDATE PROFILE and photo commands need `pin.isValidated()` (or admin session); photo chunks must arrive in order; lengths checked
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:531`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:347`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:385`
- **Tests (green in this audit):** `LibraryCardAppletTest#profileNeedsPinToReadAndRoundTrips` (card); `LibraryCardAppletTest#profileLengthIsChecked` (card); `LibraryCardAppletTest#eightKilobytePhotoRoundTrips` (card); `LibraryCardAppletTest#photoChunksMustArriveInOrder` (card); `JcardsimCardServiceTest#reinsertRequiresPinAgain` (desktop); `JcardsimCardServiceTest#issueThenReadProfileBack` (desktop)
- **Threat stopped / standard:** Reading a member's name, ID number and photo from a lost card without the PIN (Law 91/2025/QH15 Điều 3 khoản 4: technical and organisational protection measures; name and photo are basic data, ID number is basic data under NĐ 356/2025 Điều 3 khoản 7).
- **Reason chosen (source):** `SPEC.md` §3.1 table: profile and photo are AES-encrypted, readable "After a correct PIN"; §7: "The card's personal data is useless without the PIN".
- **How it works:** Tests assert a read without PIN is refused and, after the PIN, the exact bytes come back.

### SEC-48

**AES encryption at rest on the card and key wrapping**: status **IMPLEMENTED**

- **Mechanism:** Profile and photo stored as `IV ‖ AES-128-CBC(DK, IV, data)` with a fresh IV per write; the random 16-byte data key DK exists only as two wrapped copies: `wrapPin = AES-128-ECB(KEK_pin, DK)` with `KEK_pin = SHA-256(salt ‖ PIN)[0..16)`, and `wrapAdmin = AES-128-ECB(K_admin, DK)`; DK unwrapped into a transient key, cleared on select and deselect
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:114`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:108`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:284`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:130`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Reading personal data from the chip memory (MASVS-CRYPTO-1/2 concept; NIST SP 800-38A for CBC).
- **Reason chosen (source):** `smart-card/card-spec.md` §2 table; ECB for the key wrap: card-spec.md:21 "(one random block, so ECB leaks nothing)". Wrapping DK adds protection only if the PIN check is bypassed: card-spec.md:30.
- **How it works:** jCardSim does not let a test read EEPROM, so no test shows the stored bytes are ciphertext; `profileNeedsPinToReadAndRoundTrips` shows the round trip only. Show on the real card: dump the applet memory (or use jCardSim reflection) and check that `profile` is not the plaintext TLV.
- **Note:** KNOWN LIMIT (documented, `SPEC.md` §7 and card-spec.md:30): KEK is one SHA-256 over a 6-digit PIN, so someone who dumps the chip can brute-force 10^6 PINs offline; protection rests on chip tamper resistance and the 3-try limit.

### SEC-49

**On-card RSA key pair and signature (C7 on the card)**: status **VERIFIED**

- **Mechanism:** RSA-2048 key pair generated on the card at ISSUE; only the public key is readable (`GET PUBLIC KEY`); AUTHENTICATE signs SHA-256(cardId ‖ nonce) in two 128-byte halves (the second only right after the first); no command returns the private key
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:207`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:437`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:481`
- **Tests (green in this audit):** `LibraryCardAppletTest#signatureVerifiesWithPublicKey` (card); `LibraryCardAppletTest#signaturePartTwoOnlyRightAfterPartOne` (card); `LibraryCardAppletTest#signingWorksWhilePinIsBlocked` (card); `LibraryCardAppletTest#unknownInstructionAndClass` (card); `JcardsimCardServiceTest#signatureVerifiesWithCardPublicKey` (desktop); `CardLoginTest#realAppletSignatureLogsTheMemberIn` (server)
- **Threat stopped / standard:** Card cloning (the private key cannot be copied if it never leaves the chip).
- **Reason chosen (source):** `smart-card/requirements.md` checkpoint 2: "Authenticate the card with RSA (public-key cryptography)"; card-spec §2.
- **How it works:** "Never leaves the chip" is shown by the command table: the INS constants (`LibraryCardApplet.java:26-39`) contain no private-key export, and `unknownInstructionAndClass` shows other instructions are refused. jCardSim cannot prove tamper resistance of real hardware.

### SEC-50

**Admin login on the card (C4 side)**: status **VERIFIED**

- **Mechanism:** `GET CHALLENGE` returns 16 random bytes and sets a pending flag; `ADMIN AUTH` clears the flag whatever the outcome, compares the answer without early exit, and only then unwraps DK from `wrapAdmin` and sets the admin flag
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:303`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:316`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:324`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:334`
- **Tests (green in this audit):** `LibraryCardAppletTest#adminResponseIsCheckedAndChallengeIsSingleUse` (card); `JcardsimCardServiceTest#adminChallengeIsSingleUse` (desktop); `JcardsimCardServiceTest#wrongLengthAdminResponseIsRejectedAndConsumesChallenge` (desktop)
- **Threat stopped / standard:** Replay of an old admin response; timing leak of the comparison.
- **Reason chosen (source):** Code comment `LibraryCardApplet.java:~318`: "single use, whatever the outcome". Constant-time compare: not documented; by code reading.
- **How it works:** The XOR-accumulate loop is a constant-time comparison by code reading, not by a timing test.

### SEC-51

**Session state cleared on select and deselect**: status **VERIFIED**

- **Mechanism:** `select()` and `deselect()` reset the PIN validation, DK, KEK, admin and challenge flags and zero the scratch buffer
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:121`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:126`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:130`
- **Tests (green in this audit):** `JcardsimCardServiceTest#reinsertRequiresPinAgain` (desktop); `JcardsimCardServiceTest#noCardInTheReaderRefusesEveryCommand` (desktop)
- **Threat stopped / standard:** The next person at a kiosk reuses the previous member's validated session.
- **Reason chosen (source):** Comment `LibraryCardApplet.java:122`: jCardSim does not clear transient-deselect keys on re-select (§9 quirk 6), so the applet clears them itself.
- **How it works:** The contract test re-inserts the card and expects a PIN again.

### SEC-52

**Contactless refusal: NFC cannot read or change personal data**: status **IMPLEMENTED**

- **Mechanism:** Over contactless type A/B the applet accepts only GET STATUS, AUTHENTICATE and GET PUBLIC KEY; every other command returns `6986`, so a phone can never issue, rewrite or read a card or send a PIN
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:154`, `card/src/main/java/shelftap/card/LibraryCardApplet.java:504`, `android/app/src/main/kotlin/shelftap/android/nfc/Apdu.kt:72`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** A hostile NFC reader (or the phone app) exchanging the PIN or reading the profile over the air (skimming).
- **Reason chosen (source):** `smart-card/card-spec.md:49` "Contactless rule"; test limit stated in card-spec.md:152 (quirk 7: `APDU.getProtocol()` always reports contact in jCardSim) and :157 "Check on the real card when it arrives".
- **How it works:** Cannot be automated with jCardSim. Manual on the real card: from an Android phone send `80 20 00 00 06 <PIN>` (VERIFY) over NFC; expected status `6986`. Also check the Android client only builds the allowed commands (`CardClientTest#apduBytesAreExactlyTheCardSpec` ran green).

### SEC-53

**Refresh token at rest: AES-256-GCM blob**: status **VERIFIED**

- **Mechanism:** Blob format `version(1) | iv(12) | ciphertext+tag(128-bit)`, fresh random IV per encryption, AAD binding; a changed blob, wrong key or different AAD is rejected (`AEADBadTagException`)
- **Code:** `android/app/src/main/kotlin/shelftap/android/security/AesGcm.kt:17`, `android/app/src/main/kotlin/shelftap/android/security/AesGcm.kt:15`, `android/app/src/main/kotlin/shelftap/android/security/AesGcm.kt:38`
- **Tests (green in this audit):** `AesGcmTest#roundTrips` (android); `AesGcmTest#blobIsVersionIvCiphertextAndEveryEncryptionUsesAFreshIv` (android); `AesGcmTest#aChangedBlobIsRejected` (android); `AesGcmTest#aDifferentKeyOrAadIsRejected` (android); `AesGcmTest#rejectsABlobThatIsNotOurs` (android)
- **Threat stopped / standard:** Token theft from app storage; tampering with the stored blob (NIST SP 800-38D GCM; MASVS-STORAGE-1, MASVS-CRYPTO-1).
- **Reason chosen (source):** Comment `AesGcm.kt:10`: "AES-256-GCM blob format shared by the Keystore keys and the software lock secret". The 12-byte IV and 128-bit tag are the standard AES-GCM parameters; NIST SP 800-38D is the GCM specification (its text was not re-read in this audit).
- **How it works:** Pure-JVM unit test with a software key; the Android Keystore binding is SEC-54.

### SEC-54

**Refresh token key in the Android Keystore (StrongBox when present)**: status **IMPLEMENTED**

- **Mechanism:** AES-256-GCM key generated inside `AndroidKeyStore` (non-exportable), `setRandomizedEncryptionRequired(true)`, StrongBox requested and falling back to the TEE when absent; token kept in DataStore excluded from every backup
- **Code:** `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:177`, `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:210`, `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:195`, `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:183`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Extracting the key from a rooted or imaged device (MASVS-STORAGE-1, MASVS-CRYPTO-2).
- **Reason chosen (source):** Class comment `KeystoreRefreshTokenVault.kt:29-30`: "both AES-256-GCM, keys non-exportable in the Android Keystore, StrongBox when present". Why StrongBox with TEE fallback: not documented.
- **How it works:** Instrumented tests exist in `android/app/src/androidTest/.../KeystoreRefreshTokenVaultTest.kt` (`theTokenIsNotOnDiskInPlaintext`, `theKeystoreKeyIsNonExportableAes256InHardware`, `aTamperedBlobIsReportedAsInvalidatedNotReturned`, `theLockKeyNeedsABiometricForEveryUse`) but need a device or emulator; they were not run in this audit (no device, JVM unit tests only), so they are not VERIFIED. Show: `cd android && ./gradlew connectedDebugAndroidTest --tests "*KeystoreRefreshTokenVaultTest"` on a phone.

### SEC-55

**Optional biometric lock on the stored token**: status **PARTIAL**

- **Mechanism:** With the lock on, the token is sealed by a software secret S, and S is sealed by a Keystore key needing a fresh strong-biometric match (BiometricPrompt + CryptoObject, `BIOMETRIC_STRONG`, key invalidated on new enrolment); S lives in memory only while unlocked; backgrounding locks and drops the access token
- **Code:** `android/app/src/main/kotlin/shelftap/android/security/BiometricLock.kt:15`, `android/app/src/main/kotlin/shelftap/android/security/BiometricLock.kt:38`, `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:197`, `android/app/src/main/kotlin/shelftap/android/security/KeystoreRefreshTokenVault.kt:197`
- **Tests (green in this audit):** `BiometricLockFlowTest#aLockedVaultStartsLockedAndMakesNoNetworkCall` (android); `BiometricLockFlowTest#unlockThenRefreshRotatesTheTokenAndActivates` (android); `BiometricLockFlowTest#cancellingThePromptStaysLockedWithoutANetworkCall` (android); `BiometricLockFlowTest#aKilledLockKeyWipesEverythingAndTellsTheUser` (android); `BiometricLockFlowTest#goingToTheBackgroundLocksAndDropsTheAccessToken` (android); `BiometricLockFlowTest#withoutALockTheBackgroundDoesNothing` (android); `BiometricLockFlowTest#logoutWhileLockedStillWipesLocally` (android)
- **Threat stopped / standard:** A thief with an unlocked phone opening the app (MASVS-AUTH-2).
- **Reason chosen (source):** Comment `KeystoreRefreshTokenVault.kt:31-35` explains why S exists (token rotation re-seals without a prompt).
- **How it works:** Built and verified with fakes: the lock/unlock/background/key-killed flow (`BiometricLockFlowTest` with fake vault). Missing: the real BiometricPrompt and key invalidation were never run on a phone with an enrolled fingerprint (README known limit; the `androidTest` for it was not run).

### SEC-56

**Token refresh, reuse handling and sign-out**: status **VERIFIED**

- **Mechanism:** One refresh and one retry per 401, rotated token stored; `TOKEN_REUSED` wipes the vault and logs out with a red notice; expired refresh logs out; a server error during refresh keeps the session; sign-out revokes server-side then wipes local state, and still wipes when the server is unreachable; password is not saved in screen state
- **Code:** `android/app/src/main/kotlin/shelftap/android/api/Net.kt:58`, `android/app/src/main/kotlin/shelftap/android/session/SessionManager.kt:186`, `android/app/src/main/kotlin/shelftap/android/session/SessionManager.kt:121`, `android/app/src/main/kotlin/shelftap/android/ui/LoginScreens.kt:184`
- **Tests (green in this audit):** `AuthRefreshTest#tokenInvalidRefreshesOnceRetriesOnceAndRotatesTheStoredToken` (android); `AuthRefreshTest#aSecond401AfterTheRefreshIsFinalAndDoesNotLoop` (android); `AuthRefreshTest#tokenReusedOnRefreshWipesTheVaultAndLogsOut` (android); `AuthRefreshTest#expiredRefreshTokenLogsOutAsSessionExpired` (android); `AuthRefreshTest#aServerErrorDuringRefreshKeepsTheSessionAndTheStoredToken` (android); `AuthRefreshTest#logoutRevokesServerSideThenWipesLocalState` (android); `AuthRefreshTest#logoutStillWipesWhenTheServerIsUnreachable` (android); `AuthRefreshTest#loginSendsIntegrityAndDeviceIdAndStoresOnlyTheRefreshToken` (android)
- **Threat stopped / standard:** Stolen token replay; leftover session on a shared phone (ASVS 4.0.3 V3.3.1; MASVS-AUTH-1).
- **Reason chosen (source):** Server side reasons in SEC-07/08. The access token is held in memory only (README row; `SessionManager`).
- **How it works:** The "password not in saved state" part is code reading (`LoginScreens.kt:177,184`: `remember`, not `rememberSaveable`), not a test.

### SEC-57

**Automatic sign-out after inactivity**: status **PARTIAL**

- **Mechanism:** `InactivityTracker` with a build-time limit (`INACTIVITY_LIMIT_MS`); touched by user interaction, checked when the app returns to the foreground
- **Code:** `android/app/src/main/kotlin/shelftap/android/session/InactivityTracker.kt:4`, `android/app/src/main/kotlin/shelftap/android/MainActivity.kt:78`, `android/app/src/main/kotlin/shelftap/android/AppContainer.kt:88`
- **Tests (green in this audit):** `InactivityTrackerTest#expiresAfterTheLimitAndTouchResetsIt` (android)
- **Threat stopped / standard:** Unattended unlocked phone (MASVS-AUTH-2).
- **Reason chosen (source):** Limit comes from Gradle (`android/app/build.gradle.kts` `inactivityMinutes`); why that value: not documented.
- **How it works:** The tracker logic is tested; the wiring in `MainActivity` (touch on input, check on resume, sign-out) is not covered by a unit test.

### SEC-58

**Per-install device ID**: status **IMPLEMENTED**

- **Mechanism:** Random UUID created once, kept in DataStore, sent with login/refresh/card-auth; the server binds refresh tokens to it (SEC-07)
- **Code:** `android/app/src/main/kotlin/shelftap/android/data/DeviceIdStore.kt:16`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Refresh-token replay from another device.
- **Reason chosen (source):** Not documented beyond SEC-07.
- **How it works:** No unit test of the store; `AuthRefreshTest#loginSendsIntegrityAndDeviceId...` asserts the ID is sent. Manual: clear app data, log in, compare `device_id` in the audit log.

### SEC-59

**Card login over NFC (phone side)**: status **VERIFIED**

- **Mechanism:** SELECT applet, GET STATUS, server challenge, two AUTHENTICATE APDUs, server verifies; the phone sends no PIN and only builds the NFC-allowed commands; a refused card never reaches the server
- **Code:** `android/app/src/main/kotlin/shelftap/android/nfc/Apdu.kt:30`, `android/app/src/main/kotlin/shelftap/android/nfc/Apdu.kt:39`, `android/app/src/main/kotlin/shelftap/android/session/SessionManager.kt:107`
- **Tests (green in this audit):** `CardClientTest#apduBytesAreExactlyTheCardSpec` (android); `CardClientTest#nonceMustBe32Bytes` (android); `CardClientTest#signSendsTheNonceThenPart2AndConcatenatesTheTwoHalvesIn256Bytes` (android); `CardClientTest#aRefusedCommandSurfacesItsStatusWord` (android); `CardLoginTest#cardLoginRunsChallengeAuthenticateAuthAndSendsNoPin` (android); `CardLoginTest#aRefusedCardNeverReachesTheServer` (android)
- **Threat stopped / standard:** PIN or profile exposed over the air (see SEC-52).
- **Reason chosen (source):** `SPEC.md` §2.1: the phone reads the card only for its own login. Header comment `Apdu.kt:23`: "only the NFC-allowed commands".
- **How it works:** Scripted fake `CardLink`; the real applet over real NFC was not run (SEC-80).

### SEC-60

**Book tags: read the UID only, no tag password, no tag write**: status **IMPLEMENTED**

- **Mechanism:** The app reads the ISO 15693 tag UID (`NfcV`) and sends a loan request; the code has no write or password command for tags; the server decides (SEC-22)
- **Code:** `android/app/src/main/kotlin/shelftap/android/nfc/TagReader.kt:40`, `android/app/src/main/kotlin/shelftap/android/nfc/TagId.kt:9`
- **Tests (green in this audit):** `TagIdTest#formatsEightBytesAsSixteenUpperHexWithoutReversingThem` (android); `TagIdTest#rejectsAnythingThatIsNotAnEightByteUid` (android)
- **Threat stopped / standard:** App-side tampering with tags; app deciding a loan (`CLAUDE.md` key security rule).
- **Reason chosen (source):** `CLAUDE.md` Project section: "the member app never holds a tag password and never decides whether a book may leave".
- **How it works:** Tests prove the UID formatting only. "No write/password" is shown by search: `grep -rn "transceive\|NfcV" android/app/src/main/kotlin` finds `transceive` only in the card `CardLink` (`Apdu.kt:20,95`) and `NfcV.get` only for the UID (`TagReader.kt:40`).

### SEC-61

**Manifest and platform hardening**: status **IMPLEMENTED**

- **Mechanism:** `allowBackup=false`, data-extraction rules exclude cloud backup and device transfer (every domain), `usesCleartextTraffic=false`, only `MainActivity` exported, the exported `ProfileInstallReceiver` removed, the due-date receiver not exported
- **Code:** `android/app/src/main/AndroidManifest.xml:25`, `android/app/src/main/AndroidManifest.xml:28`, `android/app/src/main/AndroidManifest.xml:35`, `android/app/src/main/AndroidManifest.xml:47`, `android/app/src/main/AndroidManifest.xml:53`, `android/app/src/main/res/xml/data_extraction_rules.xml:4`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Data extraction by adb backup or cloud restore; other apps launching components (MASVS-STORAGE-2, MASVS-PLATFORM-1).
- **Reason chosen (source):** Manifest comments: "The only exported component. Book tags and cards are read in-app (reader mode); no tech/NDEF intent filters." and the ProfileInstall comment.
- **How it works:** Static configuration, no test. Show: `apkanalyzer manifest print app-debug.apk` and check the five attributes; `adb backup` returns an empty archive.

### SEC-62

**NFC read only in the foreground**: status **IMPLEMENTED**

- **Mechanism:** Reader mode is enabled for the card or book-tag flags while a scan screen is up and disabled otherwise; no NDEF/tech intent filters
- **Code:** `android/app/src/main/kotlin/shelftap/android/nfc/TagReader.kt:29`, `android/app/src/main/kotlin/shelftap/android/nfc/TagReader.kt:33`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Another app or a tag launching ShelfTap, background reads.
- **Reason chosen (source):** Manifest comment (see SEC-61).
- **How it works:** The instrumented `NfcGateTest` (screen gating) exists under `androidTest` and was not run. Show on a phone: with the app in the background tap a tag; nothing opens.

### SEC-63

**Screenshot and overlay protection**: status **IMPLEMENTED**

- **Mechanism:** `FLAG_SECURE` on the whole window (no screenshots, hidden in recents), `setRecentsScreenshotEnabled(false)` on Android 13+, `filterTouchesWhenObscured` on the root view
- **Code:** `android/app/src/main/kotlin/shelftap/android/MainActivity.kt:42`, `android/app/src/main/kotlin/shelftap/android/MainActivity.kt:43`, `android/app/src/main/kotlin/shelftap/android/MainActivity.kt:55`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Screen capture of personal data; tapjacking (MASVS-PLATFORM-3, MASVS-STORAGE-2).
- **Reason chosen (source):** Not documented. Correction to the old README: it said "Screens with personal data set FLAG_SECURE"; the code sets it on the whole window, i.e. every screen.
- **How it works:** Show on a phone: take a screenshot on any screen (blocked); open recents (blank thumbnail).

### SEC-64

**R8 shrink and log stripping**: status **IMPLEMENTED**

- **Mechanism:** Release build: `isMinifyEnabled`, `isShrinkResources`, R8 rule `-assumenosideeffects` removes `android.util.Log` v/d/i/w/e/wtf/println; app code has no `Log.` call at all
- **Code:** `android/app/build.gradle.kts:53`, `android/app/proguard-rules.pro:2`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Reverse engineering, token or PII in logs (MASVS-RESILIENCE-3, MASVS-STORAGE-2; ASVS 4.0.3 V7.1.1).
- **Reason chosen (source):** Comment `android/app/proguard-rules.pro:1`: "nothing the app or a library logs survives R8 (tokens and PII are never logged anyway)". See `evidence/static-checks.txt` for the grep showing no `Log.` calls.
- **How it works:** Obfuscation raises effort only; it is not a security boundary. Show: build `assembleRelease`, decompile with jadx, check names are short and `Log` calls are gone.

### SEC-65

**Certificate pinning (release)**: status **IMPLEMENTED** (was KNOWN LIMIT until addendum 2)

- **Mechanism:** OkHttp `CertificatePinner` with SPKI pins from `shelftap.apiPins` (format checked at build time); release builds without pins print a Gradle warning and are not pinned; debug builds are never pinned
- **Code:** `android/app/src/main/kotlin/shelftap/android/api/Net.kt:52`, `android/app/build.gradle.kts:24`, `android/app/build.gradle.kts:12`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Man-in-the-middle with a rogue CA certificate (MASVS-NETWORK-2).
- **Reason chosen (source):** Comment `android/app/src/main/kotlin/shelftap/android/api/Net.kt:36` and Gradle warning text: "release built WITHOUT certificate pinning (shelftap.apiPins is empty)".
- **How it works:** Built: the mechanism. Gap: no pins are configured and there is no production server yet (README), so no shipped build is pinned. No test creates a pinned client against a wrong certificate.
- **Addendum 2 (2026-12-15):** CI builds every release with three pins, the Let's Encrypt roots ISRG Root X1, ISRG Root X2 and Root YE (repository variable `SHELFTAP_API_PINS`, `deploy/README.md`). The live chain is leaf, YE1, Root YE (cross-signed by X2), X2 (cross-signed by X1), so a phone that trusts any of the three passes. Checked by hand: the live APK loaded the catalog on the emulator with no pinning error. Pinning roots trusts any Let's Encrypt certificate for the host, weaker than a leaf pin, and is why Caddy is limited to Let's Encrypt; SEC-97 covers the pinned TLS handshake test.

### SEC-66

**TLS only in the app**: status **IMPLEMENTED**

- **Mechanism:** `ConnectionSpec.RESTRICTED_TLS` (TLS 1.2/1.3 modern suites), no redirects, `cleartextTrafficPermitted=false`, system CAs only in release; user CAs trusted only through `debug-overrides` (debuggable builds) and in the `measure` timing build
- **Code:** `android/app/src/main/kotlin/shelftap/android/api/Net.kt:42`, `android/app/src/main/res/xml/network_security_config.xml:4`, `android/app/src/main/res/xml/network_security_config.xml:10`, `android/app/src/measure/res/xml/network_security_config.xml:11`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Traffic interception and downgrade (MASVS-NETWORK-1; ASVS 4.0.3 V9.1.1).
- **Reason chosen (source):** Comments in both `network_security_config.xml` files ("Release: TLS only, system CAs only"; measure build "Never ship this build").
- **How it works:** No unit test of the OkHttp client TLS settings (`ApiHarness` uses a mock server). Manual: with a proxy CA installed as a user CA, the release build must refuse to connect.
- **Note:** Risk to name in the report: the `measure` build type trusts user CAs and is signed with the debug key (`build.gradle.kts`, `create("measure")`); it must never be distributed.

### SEC-67

**Device integrity signals (warn, never decide)**: status **VERIFIED**

- **Mechanism:** Root (su paths, root apps, `test-keys`), emulator, debugger/debuggable and signing-certificate mismatch are evaluated into flags, shown as a banner and sent in `X-Device-Integrity` on login, refresh and card-auth; the server stores only known flags; the app never blocks on them
- **Code:** `android/app/src/main/kotlin/shelftap/android/security/Integrity.kt:27`, `android/app/src/main/kotlin/shelftap/android/security/IntegrityChecker.kt:20`, `android/app/src/main/kotlin/shelftap/android/api/Apis.kt:15`, `server/src/main/java/shelftap/server/audit/AuditService.java:93`
- **Tests (green in this audit):** `IntegrityTest#aCleanDeviceIsOk` (android); `IntegrityTest#rootSignals` (android); `IntegrityTest#emulatorSignals` (android); `IntegrityTest#debuggerOrDebuggableBuild` (android); `IntegrityTest#tamperedWhenTheSigningCertDiffers` (android); `IntegrityTest#headerListsFlagsInApiOrder` (android); `LoanTest#everyCirculationActionAndDenialIsAudited` (server)
- **Threat stopped / standard:** Running on a compromised platform or a repackaged APK (MASVS-RESILIENCE-1, MASVS-RESILIENCE-2).
- **Reason chosen (source):** Comment `android/app/src/main/kotlin/shelftap/android/ui/Common.kt:128` "Warns, never blocks: the server is told the same flags". Why warn-only: not documented.
- **How it works:** `IntegrityTest` covers the decision logic on supplied signals; reading the real device (file existence, package list, signing certificate) is `IntegrityChecker` and was not exercised on a device.
- **Note:** KNOWN LIMIT: client-side checks can be hooked or bypassed on a rooted device; there is no server-verified attestation (no Play Integrity API in the code).

### SEC-68

**Due-date reminders: scheduling logic**: status **VERIFIED**

- **Mechanism:** Computed on the phone from the loan list; one inexact alarm per due day, none for returned or overdue loans, titles only when one loan is due that day, off by default, cancelled on setting off, notification permission denied, sign-out or key loss; no push service
- **Code:** `android/app/src/main/kotlin/shelftap/android/reminder/DueReminderPlanner.kt:14`, `android/app/src/main/kotlin/shelftap/android/reminder/DueNotification.kt:34`, `android/app/src/main/kotlin/shelftap/android/reminder/ReminderService.kt:19`
- **Tests (green in this audit):** `ReminderTest#a loan due the day after tomorrow gets a reminder tomorrow at 7 30` (android); `ReminderTest#loans due the same day share one reminder and it names no book` (android); `ReminderTest#a single loan carries its title` (android); `ReminderTest#nothing is set while the setting is off, and what was set is cancelled` (android); `ReminderTest#nothing is set when Android does not allow notifications` (android); `ReminderTest#cancelAll cancels every alarm that was set` (android); `ReminderTest#bind sets alarms while active and cancels when the session ends but not when it is only paused` (android); `ReminderTest#turning the setting off cancels at once even while the session is active` (android)
- **Threat stopped / standard:** Reading-habit data leaving the phone to a third-party push service (MASVS-PRIVACY-1).
- **Reason chosen (source):** README row and `ReminderService` design: no server or third-party push, so nothing about loans leaves the app.
- **How it works:** `setAndAllowWhileIdle` is an inexact alarm, so no exact-alarm permission is needed.
- **Note:** KNOWN LIMIT (README): alarms are re-set only when the app opens and the loans load; after a reboot or a desk return a reminder can be missing or fire once for a returned book.

### SEC-69

**Due-date notification: lock-screen privacy and non-exported receiver**: status **IMPLEMENTED**

- **Mechanism:** Notification visibility PRIVATE with a public version that says only that a book is due (default on); alarms go to a receiver that is not exported; `PendingIntent.FLAG_IMMUTABLE`
- **Code:** `android/app/src/main/kotlin/shelftap/android/reminder/DueNotification.kt:95`, `android/app/src/main/kotlin/shelftap/android/reminder/DueNotification.kt:44`, `android/app/src/main/AndroidManifest.xml:47`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Shoulder-surfing a locked phone (MASVS-PRIVACY-1/-2, MASVS-PLATFORM-1).
- **Reason chosen (source):** Not documented beyond the README row.
- **How it works:** No automated test of the notification builder. Show on a phone: set a reminder, lock the phone, read the notification.

### SEC-70

**Recommendations computed on the phone; history setting respected**: status **VERIFIED**

- **Mechanism:** Suggestions are built on the device from loans, reservations and (only when history is on and the login is a password login) history; with history off the history endpoint is never called; everything is cleared when the session ends
- **Code:** `android/app/src/main/kotlin/shelftap/android/recommend/RecommendationService.kt:25`, `android/app/src/main/kotlin/shelftap/android/recommend/RecommendationService.kt:29`
- **Tests (green in this audit):** `RecommendationServiceTest#withTheHistorySwitchedOffTheHistoryIsNeverRead` (android); `RecommendationServiceTest#aCardLoginSuggestsFromWhatIsOnLoanAndSaysSo` (android); `RecommendationServiceTest#leavingTheSessionClearsEverything` (android); `RecommendationServiceTest#aFirstLoadStaysInsideTheServersTwentyRequestsAMinute` (android)
- **Threat stopped / standard:** Profiling of reading history; hitting the credential rate limit.
- **Reason chosen (source):** Not in the old README (feature added by the optimization work). Behaviour stated in the test names; why on-device: not documented.
- **How it works:** Pure Kotlin unit tests with a fake `RecommendSource`.

### SEC-71

**No sensitive logging; stable error mapping**: status **IMPLEMENTED**

- **Mechanism:** The app has no `android.util.Log` call; API errors map to codes and the app shows server detail by code, never by the raw detail text
- **Code:** `android/app/src/main/kotlin/shelftap/android/api/ApiException.kt:32`, `android/app/src/main/kotlin/shelftap/android/api/Net.kt:27`
- **Tests (green in this audit):** `ErrorMappingTest#selfCheckoutShowsTheServersAnswerByCodeAndNeverByDetail` (android); `ErrorMappingTest#everyDocumentedCodeMapsAndNothingElseDoes` (android)
- **Threat stopped / standard:** Tokens or personal data in logs (ASVS 4.0.3 V7.1.1; MASVS-STORAGE-2).
- **Reason chosen (source):** See SEC-64.
- **How it works:** Error mapping is tested; "no Log call" is a static check recorded in `evidence/static-checks.txt` (not a test).

### SEC-72

**Desktop TLS trust and hostname verification**: status **VERIFIED**

- **Mechanism:** `HttpClient` with TLS and hostname verification on; trust = JDK default CAs plus exactly one extra certificate, only for a loopback server; only `https` base URLs; redirects never followed
- **Code:** `desktop/src/main/java/shelftap/desktop/api/DevTrust.java:55`, `desktop/src/main/java/shelftap/desktop/api/HttpLibraryApi.java:122`, `desktop/src/main/java/shelftap/desktop/api/HttpLibraryApi.java:109`, `desktop/src/main/java/shelftap/desktop/api/DevTrust.java:47`
- **Tests (green in this audit):** `HttpLibraryApiTest#aServerWithAnotherSelfSignedCertificateIsRejected` (desktop); `HttpLibraryApiTest#theTrustedCertificateOnTheWrongHostIsRejected` (desktop); `HttpLibraryApiTest#jdkDefaultsAloneRejectTheDevCertificate` (desktop); `HttpLibraryApiTest#theConfiguredCertificateIsTrustedThroughThePublicConstructor` (desktop); `HttpLibraryApiTest#aCertificateFileWithTwoCertificatesIsRefused` (desktop); `HttpLibraryApiTest#plainHttpIsRefused` (desktop); `HttpLibraryApiTest#theDevCertificateIsOnlyPickedUpForALoopbackServer` (desktop); `HttpMemberSessionTest#memberSessionEnforcesHttpsAndTlsTrust` (desktop)
- **Threat stopped / standard:** Interception of staff and kiosk traffic (MASVS-NETWORK-1/-2 concept; ASVS 4.0.3 V9.1.1).
- **Reason chosen (source):** Class comment `DevTrust.java:23-25`: trust = JDK default CAs plus exactly one extra certificate; the JDK trust managers do the hostname check.
- **How it works:** Tests start a local TLS server (`TestTls`) and check wrong certificate, right certificate on the wrong host, JDK-only trust, two-certificate file, plain HTTP.
- **Note:** Desktop pins one dev certificate by file; there is no production certificate yet.

### SEC-73

**Desktop tokens in memory only; refresh and logout**: status **VERIFIED**

- **Mechanism:** Access and refresh tokens are fields of the API object, never written to disk or logs; one refresh on 401 (concurrent 401s share one refresh), early refresh near expiry; `logout()` revokes the refresh token server-side and wipes the fields even offline; `toString` hides secrets
- **Code:** `desktop/src/main/java/shelftap/desktop/api/HttpLibraryApi.java:66`, `desktop/src/main/java/shelftap/desktop/api/HttpLibraryApi.java:169`, `desktop/src/main/java/shelftap/desktop/api/HttpMemberSession.java:40`, `desktop/src/main/java/shelftap/desktop/api/HttpMemberSession.java:168`
- **Tests (green in this audit):** `HttpLibraryApiTest#logoutRevokesTheRefreshTokenAndForgetsTheSession` (desktop); `HttpLibraryApiTest#a401RefreshesOnceAndRetriesWithTheNewToken` (desktop); `HttpLibraryApiTest#concurrent401sShareOneRefresh` (desktop); `HttpLibraryApiTest#aRefusedRefreshEndsTheSession` (desktop); `HttpMemberSessionTest#cardAuthAndMemberCirculationLifecycleAndLogout` (desktop); `FakeLibraryApiTest#secretsStayOutOfToString` (desktop)
- **Threat stopped / standard:** Token left behind on a shared kiosk or desk PC (MASVS-STORAGE-1; ASVS 4.0.3 V3.3.1).
- **Reason chosen (source):** Class comments `HttpLibraryApi.java:40` and `HttpMemberSession.java:25`: "Tokens live strictly in RAM (never written to disk)".
- **How it works:** The wipe/revoke behaviour is tested. "Never on disk" is a static check: `grep` for file-write APIs in `desktop/src/main` finds none (see `evidence/static-checks.txt`).

### SEC-74

**Kiosk: card is authenticated before the PIN is asked**: status **VERIFIED**

- **Mechanism:** `authenticateCard` runs C8 status then C7 challenge-response through the member session before the PIN prompt; revoked or forged cards fail immediately
- **Code:** `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java:203`
- **Tests (green in this audit):** `CardFlowsTest#kioskAuthenticateCardRunsBeforePinAndRejectsRevokedCards` (desktop); `FakeMemberSessionTest#revokedOrBadSignatureCardFailsAuth` (desktop); `HttpMemberSessionTest#cardAuthAndMemberCirculationLifecycleAndLogout` (desktop)
- **Threat stopped / standard:** A cloned or revoked card reaching the PIN stage (`SPEC.md` §3.3 step 2).
- **Reason chosen (source):** `SPEC.md` §3.3: "Bad signature or revoked card: stop" before the PIN.
- **How it works:** Flow-level tests with the fake card and fake session; the screen sequence itself is in the skipped UI test (SEC-76).

### SEC-75

**Kiosk: three wrong PINs block the card and report it**: status **VERIFIED**

- **Mechanism:** On `BLOCKED` the kiosk reports it with no librarian; a failed report is shown as a warning but the card stays blocked. Since SEC-119 (2026-12-16) the kiosk has no session at that point, so it calls `POST /api/cards/{cardId}/blocked` with the card's plain signature over a fresh nonce instead of `POST /api/me/card/blocked` (which still works from an existing card session)
- **Code:** `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java:287`, `desktop/src/main/java/shelftap/desktop/api/HttpMemberSession.java:136`
- **Tests (green in this audit):** `CardFlowsTest#kioskThreeWrongPinsReportBlockedThroughTheMemberSessionWithoutALibrarian` (desktop); `CardFlowsTest#kioskBlockedReportWithoutASessionIsAWarning` (desktop); `CardFlowsTest#blockedReportFailureIsAWarningNotACrash` (desktop); `CardFlowsTest#threeWrongPinsBlockTheCardAndTheServerCard` (desktop); `FakeMemberSessionTest#reportBlockedBlocksTheCardOfTheSessionAndEndsIt` (desktop); `CardBlockedUnitTest#blocksTheCardOfThisSessionAndRevokesItsTokens` (server)
- **Threat stopped / standard:** Unlimited PIN guessing at an unattended kiosk.
- **Reason chosen (source):** See SEC-21 and SEC-44.
- **How it works:** Combined with SEC-44 (the chip itself blocks after 3).

### SEC-76

**Kiosk session end: card removal, 60 s idle, wipe, logout, confirmation before paying**: status **IMPLEMENTED**

- **Mechanism:** Session ends on card removal, **Kết thúc**, 60 s idle, card blocked or replaced; then `POST /api/auth/logout`, profile, photo, wallet and loan tables cleared, open dialogs closed; paying the bills from the balance asks for confirmation. Idle time is paused only while the QR top-up dialog is open
- **Code:** `desktop/src/main/java/shelftap/desktop/ui/KioskMemberController.java:54`, `desktop/src/main/java/shelftap/desktop/ui/KioskMemberController.java:218`, `desktop/src/main/java/shelftap/desktop/ui/KioskMemberController.java:318`, `desktop/src/main/java/shelftap/desktop/ui/KioskMemberController.java:185`, `desktop/src/main/java/shelftap/desktop/ui/KioskMemberController.java:466`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Next person at the kiosk sees or uses the previous member's session (ATM-style session design).
- **Reason chosen (source):** Class comment `KioskMemberController.java:47-49` and `SPEC.md` §4 ("Ends session automatically on card removal, Kết thúc, or 60 seconds of inactivity"). Why 60 s: not documented.
- **How it works:** The UI tests `KioskFlowTest` (5) and `FxmlLoadTest` (2) exist but all 7 were SKIPPED in this audit: the JVM here is a headless JRE (no `libawt_xawt.so`) so `assumeFalse(GraphicsEnvironment.isHeadless())` skips them (see `evidence/test-runs/desktop.txt`). Show on a desktop with a display: `./gradlew :desktop:test` shows them passing, or run `SHELFTAP_API=fake ./gradlew :desktop:run`, insert the simulated card and wait 60 s.
- **Note:** Correction to the old README: "time in an open dialog is not counted" is true only for the QR top-up dialog (`modalOpen`); the confirmation and history dialogs reset the timer on input but do not pause it (`KioskMemberController.java:539-540`). The idle end and the confirmation are client behaviour; the server checks every payment anyway (SEC-41).

### SEC-77

**Secrets wiped from memory after use on the desktop**: status **IMPLEMENTED**

- **Mechanism:** APDU command buffers carrying a PIN or K_admin are zeroed after sending; the issued admin key is zeroed as soon as ISSUE is sent; PIN fields cleared
- **Code:** `desktop/src/main/java/shelftap/desktop/card/ApduCardService.java:39`, `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java:108`, `desktop/src/main/java/shelftap/desktop/ui/KioskHomeController.java:142`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Secrets recovered from a memory dump of the desk PC.
- **Reason chosen (source):** Comment `ApduCardService.java:34`: "Sends a command whose data holds a PIN or K_admin, then wipes the command and the given secret buffers." Java `String` PINs from text fields cannot be wiped; JavaFX `PasswordField` returns `String`.
- **How it works:** No test checks buffer contents after use.
- **Note:** Limit: the PIN passes through a Java `String` from the JavaFX text field and cannot be zeroed.

### SEC-78

**Real payment gateway callback**: status **PLANNED**

- **Mechanism:** Replace the dev-only confirm endpoint with a gateway webhook that verifies an HMAC signature over the body with a shared secret, checks amount and order, and is idempotent
- **Code:** `server/src/main/java/shelftap/server/wallet/DevTopupController.java:12`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Forged payment callbacks (SEC-42 is the placeholder).
- **Reason chosen (source):** `SPEC.md` §8 lists "real payment gateway integration" as out of scope; README row on the simulated confirmation names the required design.
- **How it works:** No code exists. Idempotency of confirm (SEC-39) is already in place.

### SEC-79

**Column encryption for CCCD, date of birth and phone**: status **PLANNED**

- **Mechanism:** These member fields are stored in clear in PostgreSQL (`member.cccd`, `date_of_birth`, `phone`); the CCCD has a unique index
- **Code:** `server/src/main/resources/db/migration/V1__schema.sql:8`, `server/src/main/resources/db/migration/V1__schema.sql:7`, `server/src/main/resources/db/migration/V1__schema.sql:18`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Database dump or SQL injection exposing identity data (Law 91/2025/QH15 Điều 3 khoản 4; phone and ID number are basic data, NĐ 356/2025 Điều 3 khoản 7; MASVS n/a).
- **Reason chosen (source):** README known limit: "Column encryption is a candidate next step". The server search needs equality on whole CCCD/phone (SEC-28), so encryption would need a deterministic or blind-index scheme: not decided.
- **How it works:** No code exists. The server-to-database connection also has no TLS by default (`application.yml` datasource url `jdbc:postgresql://localhost:5432`).

### SEC-80

**Real card: CAP file, JCOP install, contactless rule on hardware**: status **PLANNED**

- **Mechanism:** No CAP file is built; Oracle Java Card SDK and ant-javacard are not set up; the applet runs only in jCardSim, so SEC-52 and the RSA key generation time are unchecked
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:22`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Gap between simulator and chip.
- **Reason chosen (source):** `CLAUDE.md` (Card code rules): "A CAP file for the real card is not built yet"; `SPEC.md` §2.1 hardware; card-spec.md:157 "Check on the real card when it arrives".
- **How it works:** List to check on the card: RSA-2048 key generation time, 256-byte NOPAD signing, `6986` from a phone, EEPROM after ISSUE with an 8 KB photo.

### SEC-81

**Admin functions: manage librarian accounts, loan policy, card keys**: status **PARTIAL** (was PLANNED until 2026-12-15)

- **Update 2026-12-15:** the librarian accounts part is built and tested: `/api/staff/**` answers role `ADMIN` only (a librarian gets 403 on every route), with a fresh login for changes (`server/src/main/java/shelftap/server/member/StaffController.java`, `StaffService.java`), and the desktop has an Admin screen (`desktop/src/main/java/shelftap/desktop/ui/AdminController.java`). Tests `StaffAdminTest` (8: me, librarian forbidden, create/list/log in, duplicates and weak passwords refused, deactivation ends sessions, role change ends sessions, no self-demotion, password reset), green in the 2026-12-15 server run. Still not built, by the owner's decision: loan policy editing (stays configuration, `SPEC.md` §6.2) and card key management (one `K_master`, no rotation). The original audit entry below describes the state on 2026-12-08.

- **Mechanism:** `SPEC.md` §1 gives the Admin actor these duties; the server has role `ADMIN` but no endpoint or desktop screen manages staff accounts, policy or keys (policy is configuration; staff rows come from seed/DB)
- **Code:** `server/src/main/java/shelftap/server/member/Staff.java:17`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:79`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Account lifecycle depends on manual database work.
- **Reason chosen (source):** `SPEC.md` §1 actors table ("Admin | Desktop app | Manages librarian accounts, loan policy and card keys").
- **How it works:** Evidence of absence: `SecurityConfig.java` route table has no admin-only route; every staff route accepts LIBRARIAN or ADMIN.

### SEC-82

**Production TLS certificate, pins and server**: status **IMPLEMENTED** (was PLANNED until addendum 2)

- **Mechanism:** Done on 2026-12-15 as a demo deployment: one VPS, Let's Encrypt certificate through Caddy, release builds pinned to the Let's Encrypt roots (SEC-65, SEC-100 to SEC-104). Before that: no production server, certificate or `shelftap.apiPins` value existed; dev uses a self-signed certificate from `server/scripts/dev-tls.sh`
- **Code:** `deploy/compose.yml:1`, `deploy/Caddyfile:1`, `.github/workflows/ci.yml:58`; dev: `server/scripts/dev-tls.sh:18`
- **Tests (green in this audit):** none
- **Threat stopped / standard:** Closes SEC-65 and gives SEC-72 a real certificate.
- **Reason chosen (source):** README known limit: "There is no production server yet."; default release URL is `https://api.shelftap.example/` (`android/app/build.gradle.kts:11`).
- **How it works:** CI passes `-Pshelftap.apiBaseUrl` and `-Pshelftap.apiPins` from repository variables and deploys after the tests pass. Checks are listed in addendum 2.

### SEC-83

**Legal citations point to the current law, not the expired Decree 13/2023**: status **IMPLEMENTED**

- **Mechanism:** Not a security mechanism: a legal-basis reference kept current. Decree 13/2023/NĐ-CP expired on 2026-01-01 (NĐ 356/2025/NĐ-CP Điều 42 khoản 2). Every live citation of it (spec lines, API contract, code comments, a test comment, two UI strings, two optimization docs) now names the current basis: Luật Bảo vệ dữ liệu cá nhân 91/2025/QH15 and NĐ 356/2025/NĐ-CP, both in force from 2026-01-01. Wording follows `security/phan-tich-du-lieu-ma-hoa.md` §2: reading history is not asserted as sensitive data under a specific clause; the project protects it at the sensitive level by choice, assessed against NĐ 356/2025 Điều 4 khoản 1, access limits per khoản 2; de-identification of returned loans is Luật 91/2025/QH15 Điều 2 khoản 11. Left unchanged on purpose: `server/src/main/resources/db/migration/V1__schema.sql:59` (an applied Flyway migration: any byte change breaks checksum validation on every existing database), and recorded artefacts that capture a past state (`optimization/ui-ux/audit/**/*.tsv` screen captures, `optimization/study/**`, and the teammate's design mockups `optimization/ui-ux-mockup/**`; none was updated).
- **Code:** `CLAUDE.md:16`, `SPEC.md:143`, `server/API.md:65`, `server/API.md:121`, `server/src/main/java/shelftap/server/loan/Retention.java:18`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:74`, `server/src/main/java/shelftap/server/member/MemberService.java:75`, `server/src/test/java/shelftap/server/PrivacyTest.java:16`, `android/app/src/main/kotlin/shelftap/android/reminder/ReminderPrefs.kt:15`, `android/app/src/main/res/values/strings.xml:174` (vi, now "Luật 91/2025/QH15"), `android/app/src/main/res/values-en/strings.xml:175` (en, now "Law 91/2025/QH15"), `optimization/ux-test.md:18`, `optimization/ui-ux-plan.md:168`, `optimization/ui-ux-plan.md:434`
- **Tests (green in this audit):** none (comments, strings and docs only; no behaviour changes). The Android caption text is not asserted by any unit test. Proof is the grep in `security/evidence/static-checks.txt` (section SEC-83); the server and Android unit suites were re-run after the edit and stay green.
- **Threat stopped / standard:** None. Risk removed: the app showed members a legal citation that no longer applies (`account_history_keep_caption`), and the spec and code comments gave a wrong legal reason for history opt-out and retention (SEC-27, SEC-28).
- **Reason chosen (source):** Law 91/2025/QH15 Điều 38 khoản 1 (effective 2026-01-01) and NĐ 356/2025/NĐ-CP Điều 42 khoản 1 and 2, texts in https://vbpl.vn/van-ban/chi-tiet/luat-bao-ve-du-lieu-ca-nhan-so-91-2025-qh15--179252 and https://vbpl.vn/van-ban/chi-tiet/nghi-dinh-so-356-2025-nd-cp-quy-dinh-chi-tiet-mot-so-dieu-va-bien-phap-thi-hanh-luat-bao-ve-du-lieu-ca-nhan--187276. vbpl.vn lists Decree 13/2023 as "Hết hiệu lực toàn bộ". The UI string uses the law number only ("Luật 91/2025/QH15" / "Law 91/2025/QH15"), the same length class as the old "(Nghị định 13/2023)", so the caption wraps as before.
- **How it works:** Each citation was replaced in place on the same line, so the `path:line` references in other rows still hold. The behaviour behind them (history opt-out, 365-day anonymisation) is unchanged and is covered by SEC-27 and SEC-28. To show it by hand: `git grep -nE '13/2023|Decree 13|Nghị định 13'` finds only the files named above as left unchanged and the `security/` lines that say the decree expired.

### SEC-84

**A revoked session's access token is refused at once**: status **VERIFIED**

- **Mechanism:** A revoked session's access token is refused at once. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/security/SessionRevokedFilter.java:24`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:91`
- **Tests (green in the addendum run):** `SessionListTest#endingAnotherSessionRefusesItsTokensAtOnce` (server); `SessionListTest#aLogoutEndsTheAccessTokenAtOnceToo` (server); `SessionListTest#endingTheCurrentSessionSignsThisDeviceOutAtOnce` (server); `MemberStatusTest#suspendingEndsEverySessionAtOnceAndRefreshFails` (server)
- **Threat stopped / standard:** A stolen or left-behind access token keeps working for up to 15 minutes after logout, password change, card block, suspension or erasure (ASVS 4.0.3 V3.3.1, V3.5.2; RFC 9700 §4.14).
- **Reason chosen (source):** `security/standards-check.md` (finding on the 15-minute window).
- **How it works:** After the bearer token is validated, `SessionRevokedFilter` looks up the token's refresh family (`sid`) with one indexed query; a family that is revoked answers 401 `TOKEN_INVALID`. Every path that ends a session revokes the family, so the access token dies with it.
- **Note:** This removes the audit's known limit "access token stays valid up to 15 minutes after a block" (SEC-06, SEC-15).

### SEC-85

**Session list and revocation for the member**: status **VERIFIED**

- **Mechanism:** Session list and revocation for the member. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/auth/SessionService.java:42`, `server/src/main/java/shelftap/server/auth/SessionService.java:96`, `server/src/main/java/shelftap/server/auth/SessionService.java:109`, `server/src/main/java/shelftap/server/member/MeController.java:112`
- **Tests (green in the addendum run):** `SessionListTest#theListShowsMyLoginsNewestFirstWithNamesAndMarksTheCurrentOne` (server); `SessionListTest#aRefreshKeepsTheSameSessionAndItsNameAndMovesLastUsed` (server); `SessionListTest#deviceNamesAreCleanedAndBounded` (server); `SessionListTest#endingSomeoneElsesSessionLooksLikeEndingAnUnknownOne` (server); `SessionListTest#signingOutEverywhereElseKeepsOnlyTheCurrentSession` (server); `SessionListTest#aCardSessionMayLookButNotEnd` (server); `SessionListTest#staffTokensDoNotReachTheMemberSessionEndpoints` (server); `SessionsApiTest#endingOneSessionIsADeleteOnItsId` (android); `SessionsViewModelTest#aCardSessionIsAskedForThePasswordAndTheActionRunsAgain` (android)
- **Threat stopped / standard:** A member cannot see or end a session on a lost phone or a shared device (ASVS 4.0.3 V3.3.1; MASVS-AUTH-2).
- **Reason chosen (source):** `security/standards-check.md` (no session list) and the API contract `server/API.md` (`/api/me/sessions`).
- **How it works:** `GET /api/me/sessions` lists live refresh families with device name, method and times; `DELETE /api/me/sessions/{id}` and `DELETE /api/me/sessions` revoke one or all others. Another member's session id answers like an unknown one. A card session may list but not end (step-up, SEC-87). The Android "Signed-in devices" screen calls these routes.

### SEC-86

**Session limits: at most 5 per member, 90-day absolute life**: status **VERIFIED**

- **Mechanism:** Session limits: at most 5 per member, 90-day absolute life. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/auth/SessionService.java:81`, `server/src/main/java/shelftap/server/auth/TokenService.java:64`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:32`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:73`
- **Tests (green in the addendum run):** `SessionListTest#aSixthLoginEndsTheLeastRecentlyUsedSession` (server); `SessionListTest#expiredSessionsDoNotCountTowardsTheLimit` (server); `SessionListTest#theLimitIsPerMember` (server); `SessionGapsTest#aSessionUsedEvery29DaysEndsAtTheAbsoluteLimit` (server); `SessionGapsTest#theAbsoluteLimitCountsFromTheLoginNotFromTheLastRefresh` (server)
- **Threat stopped / standard:** A refresh token used at least once every 30 days lives for ever; unbounded parallel sessions (ASVS 4.0.3 V3.3.2; NIST SP 800-63B-4 reauthentication).
- **Reason chosen (source):** 90 days is the owner's choice, recorded in the branch docs; NIST SP 800-63B-4 advises at most 30 days at AAL1. 5 sessions: not documented why 5.
- **How it works:** Every rotation keeps the family's login time; a token's expiry is the earlier of the 30-day sliding limit and login + 90 days (`shelftap.jwt.refresh-absolute-ttl`). Before a new member session is created, the least recently used live sessions beyond 4 are revoked.
- **Note:** 90 days is longer than the NIST AAL1 advice.

### SEC-87

**Step-up with freshness: a password login from the last 15 minutes**: status **VERIFIED**

- **Mechanism:** Step-up with freshness: a password login from the last 15 minutes. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/security/JwtService.java:78`, `server/src/main/java/shelftap/server/security/JwtService.java:98`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:75`
- **Tests (green in the addendum run):** `StepUpFreshnessTest#theTokenCarriesTheLoginTimeAndARefreshKeepsIt` (server); `StepUpFreshnessTest#aFreshPasswordLoginMayReadHistoryAndAnOldOneMustTypeThePasswordAgain` (server); `StepUpFreshnessTest#privacyAndEndingSessionsNeedAFreshLoginToo` (server); `StepUpFreshnessTest#aTokenWithoutAuthTimeCountsAsOld` (server); `DataRightsTest#anOldPasswordLoginOrACardSessionMustTypeThePasswordAgain` (server)
- **Threat stopped / standard:** Someone who picks up an unlocked phone with a weeks-old session reads the reading history, exports the data or erases the account (ASVS 4.0.3 V3.7.1).
- **Reason chosen (source):** `security/standards-check.md` (step-up checked only `amr`, not age).
- **How it works:** The access token carries `auth_time` (RFC 9068), the time of the password login; a refresh keeps it. `requireFreshPasswordLogin` refuses with `STEP_UP_REQUIRED` when the login is a card login, has no `auth_time`, or is older than `shelftap.auth.step-up-age` (15 minutes). Used by history, privacy, ending sessions, export and erasure.
- **Note:** Extends SEC-13, which checks only that the login was a password login.

### SEC-88

**Access tokens are typed (`at+jwt`) and audience-bound**: status **VERIFIED**

- **Mechanism:** Access tokens are typed (`at+jwt`) and audience-bound. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/security/JwtService.java:37`, `server/src/main/java/shelftap/server/security/JwtService.java:54`, `server/src/main/java/shelftap/server/security/JwtService.java:70`
- **Tests (green in the addendum run):** `TokenShapeTest#theTokenTheServerIssuesIsTypedAndHasAnAudience` (server); `TokenShapeTest#onlyTheRightShapeIsAccepted` (server)
- **Threat stopped / standard:** A JWT signed with the same key for another purpose is accepted as an access token (RFC 8725 §3.11, §3.9; RFC 9068 §2.1, §4).
- **Reason chosen (source):** `security/standards-check.md` (no `typ`, no `aud`).
- **How it works:** Issued tokens have header `typ: at+jwt` and claim `aud: shelftap-api`; the decoder refuses another type or a missing or different audience.
- **Note:** Still one shared HS256 key (SEC-06).

### SEC-89

**Per-caller rate limit for signed-in requests**: status **VERIFIED**

- **Mechanism:** Per-caller rate limit for signed-in requests. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/web/UserRateLimitFilter.java:20`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:81`
- **Tests (green in the addendum run):** `UserRateLimitTest#theSixthRequestInTheWindowIsRefusedWithRetryAfterAndTheBudgetComesBack` (server); `UserRateLimitTest#sessionsOfOneAccountShareTheBudget` (server)
- **Threat stopped / standard:** One account floods the API (scraping, abuse of a stolen token) (ASVS 4.0.3 V11.1.4).
- **Reason chosen (source):** `security/standards-check.md` (only credential endpoints were limited).
- **How it works:** After authentication, each subject has a fixed window of 120 requests a minute (`shelftap.rate-limit.user-max-requests`; the test profile lowers it); over budget it answers 429 `RATE_LIMITED` with `Retry-After`. All sessions of one account share the budget.
- **Note:** In memory on one node, like SEC-05.

### SEC-90

**Password policy: 8 to 128 characters and a blocklist, with the reason returned**: status **VERIFIED**

- **Mechanism:** Password policy: 8 to 128 characters and a blocklist, with the reason returned. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/security/PasswordPolicy.java:28`, `server/src/main/java/shelftap/server/member/MeController.java:47`
- **Tests (green in the addendum run):** `PasswordPolicyTest#aLongPhraseIsFine` (server); `PasswordPolicyTest#commonPasswordsAreRefusedWhateverTheCaseSpacesOrPunctuation` (server); `PasswordPolicyTest#trivialPatternsAreRefused` (server); `PasswordPolicyTest#contextWordsAreRefused` (server); `PasswordPolicyTest#eightCharactersCountLettersAndDigitsOnly` (server); `PasswordPolicyApiTest#sevenCharactersAreTooShortAndEightAreEnough` (server); `PasswordPolicyApiTest#eightCharactersOfMostlyPunctuationAreRefusedWithTheReason` (server); `PasswordPolicyApiTest#aWeakPasswordIsRefusedWithItsReason` (server); `PasswordPolicyApiTest#thePasswordIsStillCheckedForTheCurrentOneFirst` (server)
- **Threat stopped / standard:** Short or common passwords fall to online guessing despite lockout (NIST SP 800-63B-4 §3.1.1.2; ASVS 4.0.3 V2.1.1, V2.1.7).
- **Reason chosen (source):** NIST SP 800-63B-4 (blocklist, no composition rules). **Deviation, by project decision (2026-12-16, for the demo):** the standard asks at least 15 characters when the password is the only factor and accepts 8 only as part of multi-factor authentication (§3.1.1.2); ShelfTap uses 8 for a password that is the only factor of a member or staff sign-in. The risk is accepted: online guessing stays limited by the account lockout (SEC-04), the per-IP rate limit (SEC-05) and the blocklist, and a stolen hash is still Argon2id (SEC-01). The 15-character minimum stays the recommended setting for production.
- **How it works:** A member's new password must have 8 to 128 characters and is refused when, ignoring case, spaces and punctuation, it is on a short hand-made list, a trivial pattern, or contains the member's email or name; the reason is returned in the problem detail.
- **Note:** The list is not a breach corpus. One-time passwords issued by staff follow the same 8 to 128 characters and policy (SEC-09, SEC-114). Because the minimum is now 8, the policy also counts letters and digits only: a password such as `ab-cd-ef` has 8 characters but 6 once the dashes are ignored, and is refused with the reason "too short once spaces and punctuation are ignored".

### SEC-91

**Staff suspend and reactivate a member and see or end the member's sessions**: status **VERIFIED**

- **Mechanism:** Staff suspend and reactivate a member and see or end the member's sessions. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/member/MemberService.java:137`, `server/src/main/java/shelftap/server/member/MemberController.java:67`, `server/src/main/java/shelftap/server/auth/SessionService.java:55`, `server/src/main/java/shelftap/server/auth/SessionService.java:62`
- **Tests (green in the addendum run):** `MemberStatusTest#suspendingEndsEverySessionAtOnceAndRefreshFails` (server); `MemberStatusTest#aSuspendedMemberCanLogInButCannotBorrowAndIsServedAgainWhenReactivated` (server); `MemberStatusTest#anUnknownMemberABadStatusAndAMemberTokenAreRefused` (server); `SessionGapsTest#aSuspendedMemberCannotRefreshTheirSession` (server); `SessionListTest#staffSeesAndEndsEveryActiveSessionOfAMember` (server); `SessionListTest#aMemberTokenCannotUseTheStaffSessionEndpoints` (server)
- **Threat stopped / standard:** A compromised or misbehaving account keeps borrowing; staff cannot end a session on a device the member lost (ASVS 4.0.3 V3.3.1, V4.1.1).
- **Reason chosen (source):** `SPEC.md` (Suspended status) and `security/standards-check.md`.
- **How it works:** `PUT /api/members/{id}/status` locks the member row, saves the status, audits `MEMBER_STATUS` and, when suspending, revokes every session. A suspended member may log in (to see fines) but cannot borrow, renew or reserve. `GET`/`DELETE /api/members/{id}/sessions` are staff-only.

### SEC-92

**Right of access: the member downloads everything the server keeps**: status **VERIFIED**

- **Mechanism:** Right of access: the member downloads everything the server keeps. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/member/DataRightsService.java:89`, `server/src/main/java/shelftap/server/member/MeController.java:131`
- **Tests (green in the addendum run):** `DataRightsTest#theExportHoldsEverythingKeptAboutTheMember` (server); `MyDataViewModelTest#theExportIsFetchedAndHandedToTheWriter` (android); `MyDataViewModelTest#anOldLoginIsAskedForThePasswordAndTheExportRunsAgain` (android)
- **Threat stopped / standard:** The member cannot learn what is kept about them (Law 91/2025/QH15 right of access; MASVS-PRIVACY-3).
- **Reason chosen (source):** Law 91/2025/QH15 (data subject rights), `server/API.md` (`GET /api/me/export`).
- **How it works:** Returns profile, current loans, history (empty when off), reservations, fines, the whole wallet ledger and top-up orders, sessions and cards; audited `DATA_EXPORT`; needs a fresh password login (SEC-87). The Android "My data" screen writes it to a file the member picks.

### SEC-93

**Right to erasure, refused while the library or the member still has a claim**: status **VERIFIED**

- **Mechanism:** Right to erasure, refused while the library or the member still has a claim. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/member/DataRightsService.java:126`, `server/src/main/java/shelftap/server/member/MeController.java:137`
- **Tests (green in the addendum run):** `DataRightsTest#erasureRemovesTheMemberAndEverythingThatPointedAtThem` (server); `DataRightsTest#erasureIsRefusedWhileABookIsOutOrAFineIsUnpaidAndNothingChanges` (server); `DataRightsTest#erasureIsRefusedWhileTheWalletHasABalanceOrALedgerAndAnUnpaidTopupIsDeleted` (server); `DataRightsTest#aWrongPasswordErasesNothingAndCountsTowardsTheLockout` (server); `DataRightsTest#erasureDeletesTheMembersCards` (server); `DataRightsTest#theEmailAndCccdCanBeRegisteredAgainAfterErasure` (server); `MyDataViewModelTest#erasingSendsThePasswordAndSignsThisDeviceOut` (android); `MyDataViewModelTest#anAccountWithOpenItemsStaysAndTheMemberIsTold` (android)
- **Threat stopped / standard:** Personal data kept after the member leaves (Law 91/2025/QH15 right to deletion, Điều 14).
- **Reason chosen (source):** Law 91/2025/QH15 Điều 14; refusal rules: the library's open claims (books, fines) and, since the wallet merge, the member's money and the append-only ledger.
- **How it works:** Needs the password (counted by the lockout) and a fresh login. Refused with `ACCOUNT_HAS_OPEN_ITEMS` while a book is out, a fine is unpaid, or the wallet has a balance or any ledger row. Otherwise returned loans lose the member link, reservations are cancelled and deleted, fines, unpaid top-ups and cards are deleted, sessions end, the reading audit rows lose their actor and the member row goes.
- **Note:** A member who ever had a wallet transaction cannot erase online; the desk settles it by hand (no flow for that yet).

### SEC-94

**Audit retention: who-and-where cleared on history-off, erasure and after 365 days**: status **VERIFIED**

- **Mechanism:** Audit retention: who-and-where cleared on history-off, erasure and after 365 days. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/loan/Retention.java:63`, `server/src/main/java/shelftap/server/loan/Retention.java:73`, `server/src/main/resources/db/migration/V6__audit_retention.sql:7`, `server/src/main/java/shelftap/server/config/ShelfTapProperties.java:87`
- **Tests (green in the addendum run):** `AuditRetentionTest#historyOffAlsoClearsTheRefusedAttemptsAndTheReservationRowsOfTheMember` (server); `AuditRetentionTest#afterTheRetentionPeriodEveryRowLosesWhoAndWhereAndAMemberIdTarget` (server); `AuditRetentionTest#theDatabaseRefusesToClearARecentSecurityRowOrToChangeAnythingElse` (server); `AuditRetentionTest#theRetentionPeriodHasAFloorOfThirtyDays` (server); `SessionGapsTest#turningHistoryOffLeavesNoAuditRowThatTiesTheMemberToTheBook` (server); `SessionGapsTest#theAuditLogStaysAppendOnlyForEverythingElse` (server)
- **Threat stopped / standard:** The append-only audit log keeps the member-to-book link that history-off and retention remove elsewhere (Law 91/2025/QH15 storage limitation, Điều 3 khoản 3).
- **Reason chosen (source):** `security/standards-check.md` (audit rows defeated history-off).
- **How it works:** The trigger allows one kind of update only: actor, IP and device to NULL (and a member-id target after 30 days), for borrowing and reservation rows at any time and for every row older than 30 days. History-off and erasure clear the member's reading rows; a nightly job clears every row older than `shelftap.privacy.audit-retention` (365 days, not below 30). DELETE stays blocked.
- **Note:** TRUNCATE and a dropped trigger still bypass it (SEC-26).

### SEC-95

**Self-checkout `Idempotency-Key`, `ALREADY_BORROWED_BY_YOU` and concurrency tests**: status **VERIFIED**

- **Mechanism:** Self-checkout `Idempotency-Key`, `ALREADY_BORROWED_BY_YOU` and concurrency tests. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `server/src/main/java/shelftap/server/loan/LoanController.java:41`, `server/src/main/java/shelftap/server/loan/LoanService.java:81`, `server/src/main/java/shelftap/server/loan/LoanService.java:141`, `server/src/main/resources/db/migration/V7__idempotency_key.sql:1`, `android/app/src/main/kotlin/shelftap/android/api/Apis.kt:79`
- **Tests (green in the addendum run):** `IdempotencyTest#aRetryWithTheSameKeyReturnsTheSameLoanAndDoesNothingElse` (server); `IdempotencyTest#twoRequestsWithOneKeyAtOnceMakeOneLoan` (server); `IdempotencyTest#aKeyUsedForAnotherTagIsRefused` (server); `IdempotencyTest#aRefusedAttemptStoresNoKeySoALaterRetryCanSucceed` (server); `IdempotencyTest#oldKeysAreDeletedByTheMaintenanceJob` (server); `LoanConcurrencyTest#twoMembersTappingOneTagExactlyOneWins` (server); `LoanConcurrencyTest#oneSlotLeftAndTwoBooksAtOnceNeverExceedsTheLimit` (server); `LoanConcurrencyTest#twoDesksReturningTheSameOverdueLoanChargeOneFine` (server); `CheckoutKeyTest#everyTapCarriesItsOwnKey` (android)
- **Threat stopped / standard:** A retried request after a lost answer, or two taps at once, creates a second loan, a wrong denial or a double fine (ASVS 4.0.3 V11.1.2 business logic).
- **Reason chosen (source):** `security/standards-check.md` (concurrency) and `server/API.md`.
- **How it works:** One key per tap (1 to 64 of `A-Z a-z 0-9 _ -`); a retry with the same key and tag by the same member within 48 hours returns the original loan; the member row lock serialises two calls with one key; keys are deleted after 48 hours. Concurrency tests run real parallel transactions against PostgreSQL.
- **Note:** Covers SEC-22's race claims with tests.

### SEC-96

**Inactivity limit survives the app process being killed; sign-in counts as activity**: status **PARTIAL**

- **Mechanism:** Inactivity limit survives the app process being killed; sign-in counts as activity. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `android/app/src/main/kotlin/shelftap/android/data/ActivityStore.kt:14`, `android/app/src/main/kotlin/shelftap/android/session/InactivityTracker.kt:4`
- **Tests (green in the addendum run):** `ActivityStoreTest#aClockSetBackCountsAsIdleForEver` (android); `ColdStartIdleTest#restoreAfterTheIdleLimitEndsTheSessionInsteadOfRenewingIt` (android); `ColdStartIdleTest#aBiometricLockedVaultStaysLockedWhateverTheIdleTime` (android); `UnlockIdleTest#aCardTapIsActivityEvenThoughNoTouchReachesTheScreen` (android); `UnlockIdleTest#aTokenRenewalIsNotActivity` (android)
- **Threat stopped / standard:** Killing and reopening the app resets the 5-minute idle timer (MASVS-AUTH-2).
- **Reason chosen (source):** `security/standards-check.md` (idle limit lost on cold start).
- **How it works:** The time of the last interaction is saved (`ActivityStore`); on cold start a session idle past the limit is wiped instead of refreshed. Password, card and fingerprint sign-in count as activity; a token renewal does not.
- **Note:** PARTIAL: the parts are unit-tested; the wiring in the activity has run on an emulator only, not on a phone (extends SEC-57).

### SEC-97

**A release build needs two certificate pins; pinning tested with a real TLS handshake**: status **VERIFIED**

- **Mechanism:** A release build needs two certificate pins; pinning tested with a real TLS handshake. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `android/app/build.gradle.kts:27`, `android/app/src/main/kotlin/shelftap/android/api/Net.kt:52`
- **Tests (green in the addendum run):** `PinningTest#theCurrentKeyAsOnePinOfTwoIsAccepted` (android); `PinningTest#whenOnlyOtherKeysArePinnedTheConnectionIsRefusedEvenThoughTheCertificateIsTrusted` (android); `PinningTest#withoutPinsNothingIsPinned` (android)
- **Threat stopped / standard:** A release is shipped without pins by accident; a pin set with one key locks every installed app out at the next certificate change (MASVS-NETWORK-2).
- **Reason chosen (source):** `security/standards-check.md` (pinning built but unconfigured); comment at `android/app/build.gradle.kts:25`.
- **How it works:** The Gradle build fails a release unless `shelftap.apiPins` has two distinct `sha256/...` pins, or `-Pshelftap.allowUnpinnedRelease=true` is passed. The test runs a local TLS server: the current key as one of two pins connects; only other keys refuse even a trusted certificate.
- **Note:** The build gate itself has no test. Since 2026-12-15 CI builds pinned releases for the demo server (SEC-65, SEC-82).

### SEC-98

**Certificate Transparency from Android 16**: status **IMPLEMENTED**

- **Mechanism:** Certificate Transparency from Android 16. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `android/app/src/main/res/xml-v36/network_security_config.xml:10`
- **Tests (green in the addendum run):** none
- **Threat stopped / standard:** A mis-issued certificate for the API host is accepted (MASVS-NETWORK-1).
- **Reason chosen (source):** Android 16 network security config adds `<certificateTransparency>`.
- **How it works:** The `xml-v36` config turns CT on for API 36 and up. By hand: install a build on an Android 16 device and point it at a server with a certificate missing from CT logs; the connection must fail.
- **Note:** Not tried on a device.

### SEC-99

**CI and Dependabot**: status **IMPLEMENTED**

- **Mechanism:** CI and Dependabot. Merged after the audit; `path:line` at the merge with main (see the addendum).
- **Code:** `.github/workflows/ci.yml:1`, `.github/dependabot.yml:1`
- **Tests (green in the addendum run):** none
- **Threat stopped / standard:** A change that breaks a security test, or a vulnerable dependency, goes unnoticed (ASVS 4.0.3 V14.2.1).
- **Reason chosen (source):** `security/standards-check.md`.
- **How it works:** The workflow runs the card, server, desktop and Android unit tests; Dependabot proposes Gradle and Actions updates. By hand: push a branch to GitHub and check the Actions tab.
- **Note:** Neither had run when the addendum was written. Since 2026-12-15 both run on GitHub: the server, Android and deploy jobs pass on `main`; the `Dependency graph` job fails because the repository's dependency graph setting is off, so dependency review does not work yet; Dependabot opened its first pull requests (actions updates).

### SEC-100

**Deployment host hardening**: status **IMPLEMENTED**

- **Mechanism:** Key-only SSH (password and keyboard-interactive login off), a separate `deploy` user for CI, firewall open on 22, 80 and 443 only, server and database unpublished on a private Docker network. Added in the deployment addendum (2026-12-15).
- **Code:** `deploy/vps-setup.sh:14`, `deploy/vps-setup.sh:21`, `deploy/vps-setup.sh:23`, `deploy/compose.yml:1`
- **Tests (green in addendum 2):** none
- **Threat stopped / standard:** Password guessing and direct access to the database or the plain-HTTP server port from the internet (ASVS 4.0.3 V14.1; CIS Ubuntu SSH guidance).
- **Reason chosen (source):** `deploy/README.md`; the root password was shared in a chat during setup, so it was replaced and password login turned off.
- **How it works:** Checked by hand on 2026-12-15: `sshd -T` shows `passwordauthentication no`, a password login is refused with `Permission denied (publickey)`, `ufw status` lists only OpenSSH, 80/tcp, 443/tcp and 443/udp, and `docker ps` publishes only Caddy.
- **Note:** Root can still log in with a key. Automatic security updates were not checked.

### SEC-101

**HTTPS at the edge and trusted proxy headers**: status **IMPLEMENTED**

- **Mechanism:** Caddy terminates TLS with a Let's Encrypt certificate (Let's Encrypt only, no fallback CA), redirects HTTP with 308 and forwards only `/api/*` and `/actuator/health`. The server runs plain HTTP inside the private network and trusts `X-Forwarded-For`/`-Proto` from Caddy's fixed address only.
- **Code:** `deploy/Caddyfile:3`, `deploy/Caddyfile:9`, `deploy/compose.yml:44`, `deploy/compose.yml:46`
- **Tests (green in addendum 2):** none
- **Threat stopped / standard:** Traffic interception (MASVS-NETWORK-1), and a client choosing its own IP for the rate limit and the audit log by sending `X-Forwarded-For` (SEC-05, SEC-26).
- **Reason chosen (source):** `application.yml` comment on `forward-headers-strategy`: set both settings, and only behind a proxy.
- **How it works:** Checked by hand on 2026-12-15 against `https://103-188-242-182.sslip.io`: certificate issuer `Let's Encrypt YE1`; `http://` answers 308 to `https://`; `/actuator/env` answers 404; responses carry HSTS, which Spring sends only on a request it sees as secure, so the server accepted `X-Forwarded-Proto` from Caddy. The same checks passed on a local copy of the stack first.
- **Note:** The server-side TLS of SEC-34 (8443) is off in this deployment; TLS ends at Caddy, on the same host.

### SEC-102

**Release signing key and CI secrets**: status **IMPLEMENTED**

- **Mechanism:** The release APK is signed by a key that is never in the repo: CI decodes it from a GitHub Actions secret into the runner's temp directory, signs, and deletes it. The deploy SSH key and the known host keys are Actions secrets too; server secrets are made on the VPS by `make-env.sh` (mode 600) and never leave it in CI.
- **Code:** `android/app/build.gradle.kts:57`, `.github/workflows/ci.yml:81`, `deploy/make-env.sh:10`
- **Tests (green in addendum 2):** none
- **Threat stopped / standard:** A forged update or a leaked signing or server key (MASVS-RESILIENCE-2, ASVS 4.0.3 V14.2; `.gitignore` covers `*.p12`, `.env`).
- **Reason chosen (source):** `deploy/README.md` (Release signing).
- **How it works:** Checked by hand: `apksigner verify --print-certs` on the APK downloaded from the live site shows the certificate SHA-256 that the app's signature check expects (`SIGNING_CERT_SHA256`, SEC-67).
- **Note:** The `deploy` user is in the `docker` group, which is root-equivalent on the host; a leaked deploy key is a leaked server (T49).

### SEC-103

**Database backups**: status **IMPLEMENTED**

- **Mechanism:** Nightly `pg_dump` at 02:30, gzipped, 14 days kept.
- **Code:** `deploy/vps-setup.sh:31`
- **Tests (green in addendum 2):** none
- **Threat stopped / standard:** Data loss from a bad migration, an operator mistake or a broken disk (ASVS 4.0.3 V8.1).
- **Reason chosen (source):** `deploy/README.md` (Operations).
- **How it works:** A cron job runs `docker compose exec -T db pg_dump` as `deploy`. Restore steps are in `deploy/README.md`.
- **Note:** The first run is the night after setup and was not checked. Backups sit on the same VPS, with no off-site copy, and a restore has not been rehearsed (T50).

### SEC-104

**The public demo server runs the dev profile**: status **KNOWN LIMIT**

- **Mechanism:** The deployment starts the server with `SPRING_PROFILES_ACTIVE=dev`: the demo catalog, a demo librarian and member with random passwords, and the simulated QR top-up confirmation (SEC-42).
- **Code:** `deploy/compose.yml:39`
- **Tests (green in addendum 2):** none
- **Threat stopped / standard:** None; this row records a gap. On the public demo anyone with a member account can confirm their own top-up (T41).
- **Reason chosen (source):** Owner's choice for the course demo, 2026-12-15: there is no other way yet to create the first librarian or load a catalog.
- **How it works:** Set `SHELFTAP_PROFILE` in `.env` to switch it off; the default profile creates no accounts and no catalog. Use made-up data only.

## Addendum 3 (2026-12-15): audit round 1

Fresh runs in this branch: `./gradlew :card:test --rerun-tasks` 23/23, `./gradlew :server:test --rerun-tasks` 264/264 (Docker for Testcontainers). Desktop and Android are not changed by this addendum. The findings are S1 to S18 of the audit of 2026-12-15; this addendum covers S1 (partly), S2, S3 (without a second factor), S4, S5, S6, S14, S18 and the docs half of S7; what was deferred is SEC-116.

### SEC-105

**Staff web login in cookie mode**: status **VERIFIED**

- **Mechanism:** With `X-ShelfTap-Client: web` the staff refresh token goes into an `HttpOnly; Secure; SameSite=Strict; Path=/api/auth` cookie `st_rt` and out of the body; the three cookie routes need that header and an `Origin` equal to `shelftap.web-origin`.
- **Code:** `server/src/main/java/shelftap/server/auth/WebClientMode.java:19`, `server/src/main/java/shelftap/server/auth/AuthController.java:62`, `server/src/main/java/shelftap/server/auth/AuthService.java` (`refresh(..., staffOnly)`)
- **Tests (green in addendum 3):** `WebCookieModeTest` (7 tests: cookie attributes, no token in the body, header-less behaviour unchanged, wrong or missing Origin is 403 on login, refresh and logout, rotation and reuse detection, no cookie is 401, a member token in the cookie is invalid and not consumed, logout clears the cookie)
- **Threat stopped / standard:** XSS reading a long-lived refresh token (S4, ASVS 3.4); cross-site request riding the cookie (CSRF).
- **Reason chosen (source):** `security/README.md` S4 fix text; the Origin check plus the custom header and SameSite=Strict are three independent layers.
- **How it works:** The cookie is only sent to `/api/auth/*`, so `/api/staff/*` and the rest never see it. A web client holds only the 15-minute access token, in memory.
- **Note:** The Origin must match exactly: a path, a trailing slash, `http` instead of `https` or a sub-domain is refused. If `SHELFTAP_WEB_ORIGIN` is empty the mode answers 403.

### SEC-106

**Staff sessions: 12 h idle, 24 h absolute**: status **VERIFIED**

- **Mechanism:** A staff refresh token expires 12 hours after its last use and a staff session 24 hours after its login (`shelftap.auth.staff-refresh-idle`, `staff-refresh-absolute`); members keep 30/90 days.
- **Code:** `server/src/main/java/shelftap/server/auth/TokenService.java:73`
- **Tests (green in addendum 3):** `StaffSessionTest#aStaffRefreshTokenIdlesOutAfterTwelveHours`, `#aStaffSessionEndsTwentyFourHoursAfterTheLoginHoweverBusy`, `#membersKeepTheirLongSessions`
- **Threat stopped / standard:** A stolen staff token lasting 30 to 90 days (S3, ASVS 3.3).
- **Reason chosen (source):** `security/README.md` S3 fix text.
- **How it works:** `TokenService.issue` picks the idle and absolute limits by subject type.

### SEC-107

**Staff step-up: 5-minute password login, POST /api/staff/reauth**: status **VERIFIED**

- **Mechanism:** Staff create/edit, staff password reset, card issue, card key registration, cash top-up and, since addendum 7, cash refund (SEC-132) answer `STEP_UP_REQUIRED` unless the token's `auth_time` is at most 5 minutes old; `POST /api/staff/reauth` takes the password again and returns a fresh access token of the same session.
- **Code:** `server/src/main/java/shelftap/server/security/StaffStepUpFilter.java:28`, `server/src/main/java/shelftap/server/auth/AuthService.java:96`
- **Tests (green in addendum 3):** `StaffSessionTest#theDangerousActionsNeedALoginNoOlderThanFiveMinutes`, `#aTokenRefreshDoesNotRenewTheLoginTime`, `#aLibrarianNeedsItForCardsAndCashAndAMemberStaysForbidden`, `#aWrongPasswordAtReauthIsRefusedAndCountsTowardTheLockout`, `#reauthIsForStaffOnly`; `StaffStepUpFilterUnitTest#exactlyTheDangerousRoutesNeedAFreshLogin`
- **Threat stopped / standard:** A stolen or left-open staff session creating an admin or moving money in one call (S3, ASVS 2.7.1, 3.7.1).
- **Reason chosen (source):** `security/README.md` S3. A filter in front of the routes, so a new route cannot forget the check; the route list is in the filter and in API.md.
- **How it works:** `reauth` shares the staff lockout with the login. A token refresh keeps the original `auth_time`; only a login or `reauth` renews it.
- **Note:** There is no second factor (the owner decided against TOTP/WebAuthn): this is password re-entry only.

### SEC-108

**Staff forced password change and own password change**: status **VERIFIED**

- **Mechanism:** A staff account created by an admin has `must_change_password`; until the person changes it, it can only call `GET /api/staff/me`, `POST /api/staff/me/password` and `/api/auth/*` (403 `PASSWORD_CHANGE_REQUIRED`). The change needs the current password and the member password policy (8 to 128 characters), and ends the account's other sessions.
- **Code:** `server/src/main/java/shelftap/server/security/StaffPasswordGateFilter.java:25`, `server/src/main/java/shelftap/server/auth/AuthService.java:112`, `server/src/main/resources/db/migration/V11__staff_session_hardening.sql`
- **Tests (green in addendum 3):** `StaffSessionTest#anAccountAnAdminCreatedMustChangeItsPasswordFirst`, `#changingYourPasswordEndsYourOtherSessionsButNotThisOne`, `#anAdminResetNeedsNoChangeAfterwards`, `#theForcedChangeLeavesMembersAndOrdinaryStaffAlone`; `StaffStepUpFilterUnitTest#aForcedChangeAccountMayOnlyReadItselfChangeItsPasswordAndUseAuth`
- **Threat stopped / standard:** An admin knowing every staff password; no self-service change (S3, ASVS 2.1.5).
- **Reason chosen (source):** `security/README.md` S3; same flag-from-the-database design as the member gate.
- **How it works:** The flag is read from the database on each call, so the gate lifts the moment the password changes.
- **Note (2026-12-23, owner decision):** A password an admin sets later (`POST /api/staff/{staffId}/password`, and `POST /api/members/{memberId}/password` for members) skips the password policy and clears the flag, so the admin knows that password until the person changes it. The threat above is only stopped for the first password of a new account.

### SEC-109

**PIN-bound card login**: status **VERIFIED**

- **Mechanism:** Applet INS 64 AUTHENTICATE PIN signs SHA-256("PIN1" ‖ cardId ‖ nonce) and answers 6982 until VERIFY PIN ran in the session; `POST /api/cards/{id}/auth` with `mode: "CARD_PIN"` verifies that message and issues `amr: ["card","pin"]`; the plain command and mode are unchanged.
- **Code:** `card/src/main/java/shelftap/card/LibraryCardApplet.java:446`, `server/src/main/java/shelftap/server/card/CardCrypto.java:66`, `server/src/main/java/shelftap/server/card/CardService.java:98`, `smart-card/card-spec.md` §5
- **Tests (green in addendum 3):** `LibraryCardAppletTest` (6 tests: PIN-bound signature domain, plain command unchanged, refusal before VERIFY PIN, after a wrong or blocked PIN and a new session, state/length/P1 errors, the NFC allow-list); `CardLoginTest#aPinSignatureInModeCardPinGivesCardAndPinAndTheRefreshKeepsIt`, `#theTwoSignatureKindsDoNotCrossOver`, `#theCardRefusesToSignForThePinUntilThePinWasVerified`
- **Threat stopped / standard:** A lost or skimmed card, or a patched kiosk, logging in without the PIN (S2, ASVS 2.8, ISO 7816-4 verification).
- **Reason chosen (source):** `security/README.md` S2: a second command with a different signature domain.
- **How it works:** The 4-byte prefix is a domain separator, so neither signature verifies as the other. Over contactless the applet answers 6986 (not in the allow-list), and VERIFY PIN is contact only anyway.
- **Note:** Only the allow-list is tested for NFC: jCardSim reports a contact link (card-spec §9, quirk 7); the media detection needs the real card (SEC-52).

### SEC-110

**Money routes need a password or a PIN-proved card session**: status **VERIFIED**

- **Mechanism:** `POST /api/me/topups`, `POST /api/me/fines/{id}/pay-from-balance` and the annual fee need `amr` to contain `pwd` or `pin`: the fee is collected at a password login and at a `CARD_PIN` login, never at a plain tap; a tap alone gets 403 `STEP_UP_REQUIRED` on the two routes. A password login whose balance is short still succeeds and the fee stays due. Loans, returns, renewals and reservations stay open to a tap.
- **Code:** `server/src/main/java/shelftap/server/security/JwtService.java:99`, `server/src/main/java/shelftap/server/member/MeController.java`, `server/src/main/java/shelftap/server/card/CardService.java:98`
- **Tests (green in addendum 3):** `CardLoginTest#moneyRoutesNeedThePinOrThePassword`, `#theAnnualFeeIsCollectedAtAPinLoginAndNotAtATap`
- **Threat stopped / standard:** Spending a member's wallet with a stolen or skimmed card (S2, S1 step 3).
- **Reason chosen (source):** `security/README.md` S2.
- **How it works:** `Caller.requireMoneyAuth()` in the controllers.

### SEC-111

**Dev top-up confirm hardening**: status **VERIFIED**

- **Mechanism:** `POST /api/dev/topups/{id}/confirm` is no longer public: it needs a MEMBER token that owns the top-up, with `pwd` or `pin`; a member may credit at most `shelftap.wallet.dev-topup-daily-cap` (5 000 000 VND) a day this way; the route and its security rule exist in profile dev only; the server logs a WARN at startup in profile dev.
- **Code:** `server/src/main/java/shelftap/server/wallet/DevTopupController.java:22`, `server/src/main/java/shelftap/server/security/DevRoutes.java:11`, `server/src/main/java/shelftap/server/wallet/TopupService.java:91`, `server/src/main/java/shelftap/server/dev/DevProfileWarning.java`
- **Tests (green in addendum 3):** `DevTopupTest` (3 tests), `WalletFlowTest#theDevConfirmRouteDoesNotExistOutsideProfileDev`, `DevProfileWarningTest` (2 tests), `WalletUnitTest`
- **Threat stopped / standard:** Anyone with a member account (or no account) crediting unlimited money on the public demo (S1, ASVS 4.1, 11.1).
- **Reason chosen (source):** `security/README.md` S1 (partial): the owner keeps the dev profile on the course VPS.
- **How it works:** The security rule comes from a `RouteRules` bean that only profile dev registers; `SecurityConfig` applies it before its final deny-all.
- **Note:** Still credits money nobody paid; a real gateway webhook is PLANNED (SEC-78). The desktop kiosk must send the member token to this route (desktop beta).

### SEC-112

**Rate limits per route group, gate and public catalog**: status **VERIFIED**

- **Mechanism:** One fixed-window bucket per client address and route group: member login, staff login, refresh, card challenge/auth (20/min), gate (300/min) and public `GET /api/titles*`, `/api/catalog` (120/min). A wrong or missing gate key writes at most one `GATE_CHECK`/`BAD_KEY` audit row per address and minute.
- **Code:** `server/src/main/java/shelftap/server/web/RateLimitFilter.java:20`, `server/src/main/java/shelftap/server/loan/GateController.java:50`
- **Tests (green in addendum 3):** `RateLimitTest#everyRouteGroupHasItsOwnBudgetPerAddress`, `#theGateAndThePublicCatalogAreLimitedToo`, `#aFloodOfBadGateKeysWritesOneAuditRowPerAddressAndMinute`, `#theSixthCredentialRequestFromOneIpIsRefusedWithRetryAfter`, `#theBudgetComesBackWhenTheWindowPasses`
- **Threat stopped / standard:** One busy address starving everyone behind a campus NAT; an unbounded, undeletable audit table filled by a flood (S5, S6, API4:2023).
- **Reason chosen (source):** `security/README.md` S5, S6.
- **How it works:** `RateLimitFilter` matches method and decoded path to a group; each group has its own key and limit (`shelftap.rate-limit.*`).
- **Note:** In memory, one node (SEC-05). Caddy has no rate limit yet.

### SEC-113

**Lockout per account and address, with a per-account ceiling**: status **VERIFIED**

- **Mechanism:** Failed logins are counted twice: per account and client address (5 in 15 minutes locks that account for that address) and per account alone (50 in 15 minutes, `shelftap.auth.max-failed-logins-per-account`, locks it for everybody).
- **Code:** `server/src/main/java/shelftap/server/auth/LockoutService.java:46`
- **Tests (green in addendum 3):** `LockoutPerAddressTest` (4 tests: one address cannot lock the owner out elsewhere, the same for staff, many addresses add up to the ceiling, an unknown email counts like a known one)
- **Threat stopped / standard:** Anyone locking the admin out from one address for 15 minutes, repeatedly (S6).
- **Reason chosen (source):** `security/README.md` S6.
- **How it works:** `LockoutService` reads the address from the current request; success clears both counters.
- **Note:** Only the ceiling can still be used for denial of service, and there is no alert on a staff lockout.

### SEC-114

**Initial member password and cover URLs**: status **VERIFIED**

- **Mechanism:** The one-time password staff set at `POST /api/members` is 8 to 128 characters and goes through `PasswordPolicy` (SEC-90); a title's `coverUrl` must be `https://`.
- **Code:** `server/src/main/java/shelftap/server/member/MemberService.java:154`, `server/src/main/java/shelftap/server/member/MemberController.java`, `server/src/main/java/shelftap/server/catalog/CatalogAdminController.java:32`
- **Tests (green in addendum 3):** `PasswordPolicyApiTest#theInitialPasswordOfARegisteredMemberFollowsThePolicyToo`, `CatalogAdminTest#invalidTitleInputIsRejected`
- **Threat stopped / standard:** A guessable first password; a plaintext cover fetched by every member's phone (S14, S18).
- **Reason chosen (source):** `security/README.md` S14, S18.
- **How it works:** Same refusal reasons as a password change.
- **Note:** The cover host is not restricted (SEC-116).

### SEC-115

**Backups, web origin and README claim**: status **IMPLEMENTED**

- **Mechanism:** Backups are written with `umask 077` into a directory only `deploy` opens; `compose.yml` sets `SHELFTAP_WEB_ORIGIN` from `SHELFTAP_DOMAIN`; `deploy/README.md` no longer says `.env` encrypts data at rest.
- **Code:** `deploy/vps-setup.sh:33`, `deploy/compose.yml:57`, `deploy/README.md`
- **Tests (green in addendum 3):** none (shell and config; checked by reading)
- **Threat stopped / standard:** A backup readable by any local user; a false statement that data is encrypted at rest (S7 docs half, ASVS 6.1).
- **Reason chosen (source):** `security/README.md` S7.
- **How it works:** The cron line and `chmod 700` are in `vps-setup.sh`; a VPS that already ran the script needs them by hand.
- **Note:** Backups are still unencrypted and on the same disk (SEC-103).

### SEC-116

**Deferred findings of the 2026-12-15 audit**: status **KNOWN LIMIT**

- **Mechanism:** Not built in this round: S3 second factor (owner's decision), S7 encryption of date of birth and phone and of the backups (the CCCD is done, SEC-79), ~~S8 database roles~~ (done, SEC-118), ~~S10 environment approval~~ (done, SEC-117), SHA-pinned actions and rootless Docker, S11 second approver, S12 desk money caps, S15 JWT key rotation, S16 device-bound refresh, S18 cover host allow-list, and the desktop items S13 and S17.
- **Code:** `security/README.md` (Known limits)
- **Tests (green in addendum 3):** none
- **Threat stopped / standard:** These gaps are listed in the order of the audit; each has its reason in `security/README.md`.
- **Reason chosen (source):** Owner's scoping of audit round 1, 2026-12-15.
- **How it works:** See Known limits.

### SEC-117

**Deploy is a manual step**: status **IMPLEMENTED**

- **Mechanism:** A push to `main` only builds and tests. The `deploy` job runs when someone starts the `CI` workflow on `main` (`workflow_dispatch`) and is attached to the `production` environment, so a repository admin can add required reviewers to it.
- **Code:** `.github/workflows/ci.yml` (`on.workflow_dispatch`, job `deploy`)
- **Tests (green in addendum 4):** none (workflow file; a workflow runs only on a GitHub runner)
- **Threat stopped / standard:** A push, or a stolen write token, reaching the production server without a deliberate step (S10).
- **Reason chosen (source):** `security/README.md` S10.
- **How it works:** `deploy/README.md`: run the workflow from the Actions page or `gh workflow run CI --ref main`.
- **Note:** Required reviewers on the `production` environment need a repository admin and are not set yet.

### SEC-118

**The server connects as a rows-only database role**: status **VERIFIED**

- **Mechanism:** Flyway migrates as the owner; after every migrate `AppDbRole` creates or updates the role in `spring.datasource.username` with login, schema usage and select/insert/update/delete on the tables, no DELETE on `audit_log`, no UPDATE or DELETE on `wallet_tx`, nothing on `flyway_schema_history`. It owns nothing.
- **Code:** `server/src/main/java/shelftap/server/config/AppDbRole.java`, `server/src/main/resources/application.yml`, `deploy/compose.yml`
- **Tests (green in addendum 4):** `AppDbRoleTest#theServerConnectsAsAnUnprivilegedRoleThatOwnsNothing`, `AppDbRoleTest#itCannotChangeTheSchemaOrSwitchOffTheTriggers`, `AppDbRoleTest#itCannotTruncateOrDeleteTheLogsOrReadTheMigrationHistory`, `AppDbRoleTest#itCanStillChangeRows` (and every integration test runs as that role)
- **Threat stopped / standard:** A SQL flaw dropping or altering a table, truncating, or switching off the audit and ledger triggers (S8).
- **Reason chosen (source):** `security/README.md` S8.
- **How it works:** The grants are re-applied on every start, so a table added by a later migration is covered. With no `SHELFTAP_DB_APP_USER` the server runs as the owner and logs a warning.
- **Note:** The owner's password is in the same `.env`, so a full server compromise still reaches it.

### SEC-119

**A plain card tap logs in only on a phone signed in with the password**: status **VERIFIED**

- **Mechanism:** Mode `CARD` (possession only, the card refuses PIN entry over NFC) is accepted only from a `deviceId` where the card's member signed in with the password within 90 days; otherwise 403 `DEVICE_NOT_TRUSTED`, after the signature check and audited. Ending a phone's session, signing out elsewhere, a password change, staff ending all sessions and erasure remove the trust. The kiosk (`CARD_PIN`) is not affected; before the PIN it asks only for a challenge and a blocked card is reported with `POST /api/cards/{cardId}/blocked`.
- **Code:** `server/src/main/java/shelftap/server/auth/TrustedDevices.java`, `server/src/main/java/shelftap/server/card/CardService.java`, `server/src/main/resources/db/migration/V12__trusted_device.sql`
- **Tests (green in addendum 4):** `CardLoginTest#aTapOnAPhoneThatNeverSignedInWithThePasswordIsRefused`, `CardLoginTest#aPasswordLoginOnThePhoneLetsTheTapInThereOnly`, `CardLoginTest#theTrustLapsesNinetyDaysAfterTheLastPasswordLogin`, `CardLoginTest#signingOutEverywhereElseForgetsTheOtherPhones`, `CardLoginTest#theKioskReportsABlockedCardWithTheCardsSignatureAndNoSession`, `CardLoginTest#aBlockedReportNeedsTheCardsOwnFreshSignature`
- **Threat stopped / standard:** A found or skimmed card logging in on the finder's own phone (SEC-13).
- **Reason chosen (source):** `security/README.md`, known limits.
- **How it works:** `trusted_device` holds (member, device, time of the last password login); `V12` trusts the phones of live password sessions of the last 90 days.
- **Note:** The `deviceId` is a client-chosen UUID kept in the app's storage, so someone who copies it from an unlocked phone could still pass.

### SEC-120

**Release pins: the server's own key and an offline backup key**: status **IMPLEMENTED**

- **Mechanism:** Caddy keeps one P-256 key across renewals (`tls { key_type p256; reuse_private_keys }`); `deploy/api-pins.txt` holds its pin and the pin of a backup key kept offline, and CI builds every release with both.
- **Code:** `deploy/api-pins.txt`, `deploy/Caddyfile`, `.github/workflows/ci.yml`
- **Tests (green in addendum 4):** none (checked by hand 2026-12-15: the pin matches the live certificate and Caddy's stored key, `curl --pinnedpubkey` passes with the set and fails with the backup alone; the move to the backup key was not rehearsed)
- **Threat stopped / standard:** Any other certificate for the host, even a real Let's Encrypt one, passing the pin (MASVS-NETWORK-2).
- **Reason chosen (source):** `security/README.md` SEC-120.
- **How it works:** `deploy/README.md`, Certificate pins.
- **Note:** If both keys are lost, installed apps reach the server only after a new APK is installed from the download page.

## Addendum 5 (2026-12-16): self-registration, email codes, password change and recovery

Fresh run in this branch: `./gradlew :server:test` (Docker for Testcontainers). The new tests are `RegistrationTest`, `PasswordFlowsTest`, `IdentityTest`, `StaffAndMemberMailTest`, `RecoveryPageTest`, `ResendMailerTest` and `RateLimitTest#registrationAndRecoveryHaveTheirOwnPerAddressBuckets`. Android, web and desktop clients of these routes are built by other branches.

### SEC-121

**Email codes: 6 digits, hashed, short-lived, attempt-capped, throttled**: status **VERIFIED**

- **Mechanism:** A code (registration, password change, recovery) is 6 digits from `SecureRandom`, stored only as HMAC-SHA-256 of `purpose|email|code` under a key derived from `SHELFTAP_PII_KEY`, compared in constant time, valid 10 minutes. Five wrong tries burn it (each wrong try is committed in its own transaction, so the count survives the error). A new code for the same purpose and email replaces the old one, and a code of one purpose does not open another. Sends are throttled per purpose and email: one per 60 s, five per hour, then 429 with `Retry-After`. A code is used up only when the action it guards succeeded.
- **Code:** `server/src/main/java/shelftap/server/account/EmailCodes.java`, `server/src/main/resources/db/migration/V14__accounts.sql`
- **Tests (green in addendum 5):** `RegistrationTest#theWholeFlowCreatesAnUnverifiedReaderAndLogsThemIn`, `RegistrationTest#fiveWrongCodesBurnItEvenForTheRightCode`, `RegistrationTest#aCodeExpiresAfterTenMinutes`, `RegistrationTest#aNewCodeReplacesTheOldOne`, `RegistrationTest#sendsAreThrottledPerEmailOneAMinuteAndFiveAnHour`, `PasswordFlowsTest#aRegistrationOrRecoveryCodeIsNotInterchangeableWithAPasswordChangeCode`
- **Threat stopped / standard:** Guessing a code (10^6 values, 5 tries), mail bombing one address, a stolen database revealing live codes (T52). OWASP ASVS V6.6 (out-of-band verifier: random, hashed, 10-minute life, single use), NIST SP 800-63B-4 §3.1.3.
- **Reason chosen (source):** Owner's request for email codes with full security, 2026-12-16.
- **How it works:** Tables `email_code` (one live row per purpose and email) and `email_code_send` (the throttle's log). The mail goes out through Gmail SMTP (`mail/SmtpMailer.java`) or Resend (`mail/ResendMailer.java`); a refused mail stores nothing and costs no throttle slot (503 `MAIL_UNAVAILABLE`).
- **Note:** The throttle and the per-address limits are per node in the database and in memory respectively; the code table is shared, the address bucket is not (see T4).

### SEC-122

**Self-registration: no enumeration, no account before the password, no loans before the desk**: status **VERIFIED**

- **Mechanism:** `POST /api/register/email` answers 202 with the same body for a new address and an existing member (the member gets a mail that says so, no code) and passes the same throttle. `verify` turns a correct code into a single-use registration token (32 random bytes, stored as SHA-256, 15 minutes, bound to the email). `complete` checks the password policy (the email and name count as context words) before the token is used up, so a weak password leaves it usable, and only then creates the member: type PUBLIC, `identityVerified` false. Nothing is written to `member` before that. `POST /api/loans` and `POST /api/desk/loans` answer 403 `IDENTITY_NOT_VERIFIED` until the desk saves the profile it checked against the ID (`PUT /api/members/{id}`).
- **Code:** `server/src/main/java/shelftap/server/account/RegistrationService.java`, `AccountController.java`, `server/src/main/java/shelftap/server/loan/LoanService.java`, `server/src/main/java/shelftap/server/member/MemberService.java`
- **Tests (green in addendum 5):** `RegistrationTest#anExistingMemberGetsTheSameAnswerAndNoCode`, `RegistrationTest#aWeakOrShortPasswordLeavesTheTokenUsable`, `RegistrationTest#aTokenExpiresAfterFifteenMinutesAndAnUnknownOneIsRefused`, `RegistrationTest#aSecondVerificationReplacesTheFirstToken`, `RegistrationTest#anEmailThatBecameAMemberMeanwhileIsAConflict`, `RegistrationTest#aRefusedMailStoresNothingAndCostsNoThrottle`, `IdentityTest#anUnverifiedMemberCannotBorrowAtTheKioskOrTheDeskButCanReserveAndReadTheWallet`, `IdentityTest#staffSeeTheFlagAndNullsAndSavingTheProfileVerifies`
- **Threat stopped / standard:** Finding which emails have accounts through the new public routes (T51); a throwaway account borrowing books without a checked identity. OWASP ASVS V2.2 (no account enumeration), V2.5.
- **Reason chosen (source):** Owner's request, 2026-12-16: the account exists only after the password is set; identity is verified at the desk.
- **How it works:** `account_token` holds the registration token hash. Every new route has its own per-address bucket (`register`, `recovery`, 20 a minute).
- **Note:** Timing of the existing-member and new-email paths is not measured; both do the same database write and mail round trip.

### SEC-123

**Member password change: email code as second factor, 10-day rule, notification**: status **VERIFIED**

- **Mechanism:** `POST /api/me/password/code` (password login only, 403 `STEP_UP_REQUIRED` on a card session) mails a code; `POST /api/me/password` checks, in this order, the code, the current password (counted by the login lockout), the 10-day rule from `passwordChangedAt` (409 `PASSWORD_CHANGE_TOO_SOON` with `nextAllowedAt`, skipped while `mustChangePassword`) and the policy. Success ends every other session and mails a notice with the time, the device name and a one-time recovery link.
- **Code:** `server/src/main/java/shelftap/server/auth/AuthService.java`, `server/src/main/java/shelftap/server/member/MeController.java`
- **Tests (green in addendum 5):** `PasswordFlowsTest#theCodeMailGoesToTheMemberAndTheFormNeedsIt`, `PasswordFlowsTest#aWrongCodeCountsAndFiveBurnTheCode`, `PasswordFlowsTest#theCodeIsCheckedFirstThenThePasswordThenThePolicyAndOnlySuccessUsesItUp`, `PasswordFlowsTest#theTenDayRuleBlocksTheCodeAndTheFormUntilItIsOver`, `PasswordFlowsTest#theForcedFirstChangeNeedsACodeButNotTheTenDayWait`, `PasswordFlowsTest#aChangeMailsANotificationWithADeviceNameAndARecoveryLink`, `CardLoginTest#aCardSessionCannotAskForAPasswordChangeCode`
- **Threat stopped / standard:** Someone with an unlocked phone or the current password changing it without the mailbox, and changing it again and again (T53). NIST SP 800-63B-4: the 8-character minimum is acceptable with a second factor, and a change notice to the subscriber is required.
- **Reason chosen (source):** Owner's request, 2026-12-16.
- **How it works:** The code is used up only on success, so a typo in the form does not cost a new code.
- **Note:** The mailbox is the second factor, so a mailbox on the same stolen phone is not independent.

### SEC-124

**Recovery link: "Not you? Change password now"**: status **VERIFIED**

- **Mechanism:** The notice carries `SHELFTAP_PUBLIC_URL/account/recover?token=…` (32 random bytes, stored as SHA-256, 7 days, single use, one live token per member). The page the server serves there asks for a code mailed to the account, then a new password. `POST /api/recovery/complete` ignores the 10-day rule, ends every session and trusted device, clears the login lockout, sets `passwordChangedAt` and sends a confirmation without a link. A wrong code, a weak password or a short one leaves the token usable; the audit log has `PASSWORD_RECOVERY`.
- **Code:** `server/src/main/java/shelftap/server/account/RecoveryService.java`, `RecoveryPageController.java`, `server/src/main/resources/account/`
- **Tests (green in addendum 5):** `PasswordFlowsTest#theRecoveryLinkSetsANewPasswordInsideTheTenDaysAndEndsEverySession`, `PasswordFlowsTest#aWrongWeakOrShortAttemptLeavesTheTokenAndTheCodeUsable`, `PasswordFlowsTest#fiveWrongRecoveryCodesBurnTheCodeButNotTheLink`, `PasswordFlowsTest#anUnknownExpiredOrReplacedLinkIsRefused`, `PasswordFlowsTest#recoveryClearsAnAccountLockout`, `PasswordFlowsTest#recoveryCodesAreThrottledAndAMailFailureStoresNothing`, `RecoveryPageTest#thePageItsScriptAndItsStyleAreServedWithoutALoginUnderAStrictCsp`
- **Threat stopped / standard:** A password changed by someone else staying changed because the 10-day rule blocks the owner (T53). The link alone does nothing: it needs the code from the mailbox.
- **Reason chosen (source):** Owner's request, 2026-12-16.
- **How it works:** The page is served by the API with `script-src 'self'` and no inline script or style; Caddy routes `/account/*` to the server.
- **Note:** The token is in a URL, so it can reach browser history; the page sends `no-referrer` and `no-store`, and a used or replaced token is dead.

### SEC-125

**The log mailer prints codes and initial passwords in profile dev**: status **KNOWN LIMIT**

- **Mechanism:** Without SMTP values (`SHELFTAP_SMTP_USER`, `SHELFTAP_SMTP_PASSWORD`) and `RESEND_API_KEY` the server only logs mails: recipient and subject always, the body (a code, an initial password) only when profile `dev` is active, so a demo can read a code from `docker compose logs server`. With both SMTP values the mail goes through Gmail SMTP over required STARTTLS (server identity verified); else with a Resend key it goes to Resend over TLS; either way it is never logged.
- **Code:** `server/src/main/java/shelftap/server/mail/LogMailer.java`, `server/src/main/java/shelftap/server/mail/MailConfig.java`
- **Tests (green in addendum 5):** none (`ResendMailerTest#theLogMailerAcceptsEverything` only checks it does not fail)
- **Threat stopped / standard:** None; this row records a gap. Anyone who can read the server log reads codes and initial passwords of the demo.
- **Reason chosen (source):** Owner's choice for the course demo, 2026-12-16: a demo without a mail provider key still works. The public demo already runs profile dev (SEC-104).
- **How it works:** Put `SHELFTAP_SMTP_USER` and `SHELFTAP_SMTP_PASSWORD` (Google app password) or `RESEND_API_KEY` in `.env` (`deploy/README.md`); the log mailer is then not used.

### SEC-126

**Forgot password from the login screen: no enumeration, code from the mailbox, no 10-day rule**: status **VERIFIED**

- **Mechanism:** `POST /api/recovery/forgot` answers 202 with the same body for a member and a stranger and runs the same per-email throttle (one a minute, five an hour); only a member gets the recovery code mail. `POST /api/recovery/forgot/complete` checks the code for the normalised email (an unknown email or no live code is `CODE_EXPIRED`, five wrong tries burn the code), then the password policy, and only then uses the code up. Effects as the recovery link (SEC-124): the 10-day rule is ignored, every session and trusted device ends, the login lockout clears, a confirmation mail goes out, audit `PASSWORD_RECOVERY`.
- **Code:** `server/src/main/java/shelftap/server/account/RecoveryService.java` (`forgot`, `forgotComplete`), `AccountController.java`
- **Tests (green in addendum 5):** `ForgotPasswordTest#aMemberGetsACodeAndSetsANewPasswordEvenInsideTheTenDays`, `ForgotPasswordTest#anUnknownEmailGetsTheSameAnswerNoMailAndCodeExpired`, `ForgotPasswordTest#sendsAreThrottledAndAMailFailureStoresNothing`, `ForgotPasswordTest#aWrongOrWeakAttemptCountsButLeavesTheCodeUsableAndFiveBurnIt`, `ForgotPasswordTest#aMemberWithNoLiveCodeAndATokenlessCodeFromAnotherPurposeAreRefused`, `ForgotPasswordTest#recoveryClearsAnAccountLockout`
- **Threat stopped / standard:** Finding which emails are members through the forgot route (T51); guessing the code (T52); a member locked out who cannot wait 10 days. OWASP ASVS V2.5 (recovery), V2.2.
- **Reason chosen (source):** Owner's request, 2026-12-16 (forgot password on the Android login).
- **How it works:** Reuses the `RECOVERY` code purpose of SEC-121; no link token is needed.
- **Note:** A mail outage answers 503 for a member and 202 for a stranger, so an outage briefly tells the two apart. Timing of the two paths is not measured.

## Addendum 6 (2026-12-24): CAN on the trusted phone, admin request log

Fresh run in this branch: `./gradlew :server:test` (Docker for Testcontainers) and, for SEC-127 and SEC-128, `./gradlew testDebugUnitTest` in `android/`.

### SEC-127

**CCCD CAN given to and kept on the trusted phone**: status **VERIFIED**

- **Mechanism:** Only a member's password login answers `cccdCan` (the last 6 digits of `member.cccd`), and only when the desk verified the identity; refresh, staff, card and CCCD logins never do. The app keeps it with the member's id, name and email in one AES-GCM blob under its own Android Keystore key, for at most 3 accounts (`max_trusted_accounts`, least recently used dropped). It deletes an account after 90 days without a password login, when the member removes it from the CCCD list or erases their library account, on password change or recovery, a refused refresh (`TOKEN_INVALID`, `TOKEN_REUSED`), `DEVICE_NOT_TRUSTED`, or a password login that returns no CAN, and all accounts when the biometric lock key is invalidated. Signing out and an idle logout keep the trust.
- **Code:** `server/src/main/java/shelftap/server/auth/AuthService.java`, `server/src/main/java/shelftap/server/auth/TokenPair.java`, `android/app/src/main/kotlin/shelftap/android/data/TrustedAccountStore.kt`, `android/app/src/main/kotlin/shelftap/android/session/SessionManager.kt`, `android/app/src/main/kotlin/shelftap/android/security/KeystoreKey.kt`
- **Tests (green in addendum 6):** `AuthTest#theCccdCanComesOnlyWithAMemberPasswordLoginOfAVerifiedIdentity`, `TrustedAccountStoreTest#keepsAtMostTheMaximumAndDropsTheLeastRecentlyUsed`, `TrustedAccountStoreTest#theListTheScreensWatchHoldsOnlyWhatIsStillTrusted`, `TrustedAccountStoreTest#aSecondPasswordLoginReplacesTheCanAndAddsNoEntry`, `TrustedAccountStoreTest#ninetyDaysWithoutAPasswordLoginDeletesTheCanWhenItIsRead`, `TrustedAccountStoreTest#endingTheSessionsTrustDeletesThatAccountOnly`, `TrustedAccountStoreTest#theFileHoldsNoCanNameOrEmailInTheClear`, `TrustedAccountStoreTest#aBlobThatCannotBeOpenedIsNoTrust`, `TrustedLoginTest#aPasswordLoginWithACanTrustsTheAccount`, `TrustedLoginTest#aPasswordLoginWithNoCccdOnFileForgetsTheAccount`, `TrustedLoginTest#signingOutKeepsTheAccountAndItsCan`, `TrustedLoginTest#threeAccountsStayThroughSignOuts`, `TrustedLoginTest#removingAnAccountFromTheListForgetsThatOneOnly`, `TrustedLoginTest#erasingTheAccountForgetsIt`, `TrustedLoginTest#anIdleLogoutKeepsIt`, `TrustedLoginTest#aRefreshRefusedByTheServerForgetsIt`, `TrustedLoginTest#aRefreshThatOnlyFailsKeepsIt`, `TrustedLoginTest#aLockKeyInvalidatedByANewFingerprintForgetsEveryAccount`, `TrustedLoginTest#changingThePasswordForgetsIt`, `TrustedLoginTest#recoveringThePasswordForgetsIt`, `TrustedLoginTest#aCccdLoginTheServerNoLongerTrustsForgetsThePickedAccount`
- **Threat stopped / standard:** An account whose identity nobody checked learning a CAN; the CAN read from the app's files or a backup (MASVS-STORAGE-1). It does not stop the holder of an unlocked trusted phone and the card: the CCCD login is possession only (SEC-119).
- **Reason chosen (source):** `TODO.md` item 1 (owner's request: sign in with the chip CCCD without typing the CAN).
- **How it works:** `server/API.md` `POST /api/auth/login`; `smart-card/cccd-login.md`.
- **Note:** The unit tests seal the blob with a software AES key, so the Keystore key is not tested on a device. A session ended or a password changed somewhere else reaches the phone only at its next refresh or CCCD tap; until then the CAN stays stored, and the server already refuses the login.

### SEC-128

**Admin request log without reading history**: status **VERIFIED**

- **Mechanism:** Every `/api` request is recorded with time, route template, status, error code, account, device and address; never a body, a query string or a path value. Borrow, renew, return and reserve rows of a member with history off carry no account, device or address, and lose them when history is turned off or the account erased. Only `ADMIN` reads it, each read is audited (`REQUEST_LOG_VIEW`), and rows are deleted after 30 days. The Android app sends its install id as `X-Device-Id` to the API host only.
- **Code:** `server/src/main/java/shelftap/server/requestlog/RequestLogFilter.java`, `server/src/main/java/shelftap/server/requestlog/RequestLogStore.java`, `server/src/main/java/shelftap/server/requestlog/RequestLogController.java`, `server/src/main/java/shelftap/server/loan/Retention.java`, `server/src/main/resources/db/migration/V19__request_log.sql`, `android/app/src/main/kotlin/shelftap/android/api/Net.kt`
- **Tests (green in addendum 6):** `RequestLogTest#anAnonymousRequestKeepsTheRouteTemplateAndTheClaimedDeviceOnly`, `RequestLogTest#aSignedInRequestNamesTheAccountAndTheSessionsDevice`, `RequestLogTest#onlyAnAdminReadsItAndReadingIsAudited`, `RequestLogTest#readingIsNotTiedToAMemberWhoKeepsNoHistory`, `RequestLogTest#rowsAreDeletedAfterThirtyDays`, `DeviceHeaderTest#onlyTheApiHostGetsTheDeviceIdAlsoAcrossARedirect`
- **Threat stopped / standard:** An action nobody can trace afterwards (OWASP A09:2025), without the log becoming a second reading history (Law 91/2025/QH15).
- **Reason chosen (source):** `TODO.md` item 5.
- **How it works:** A filter outside the security chain queues one row per request; a writer inserts them in batches. `server/API.md` "Request log".
- **Note:** The queue holds 10 000 rows; under a flood rows are dropped, and the server logs how many. `X-Device-Id` is a client claim.

## Addendum 7 (2026-12-25): borrowing tickets, staff search, bills and payments

Fresh run in this branch: `./gradlew :server:test` (Docker for Testcontainers): 430 tests, 0 failed, 4 skipped. `path:line` references are at `3930033`; no server main code changed since. The staff web that calls these routes is in `web/`; at that commit the Android and desktop screens were not built; they were added later the same day.

### SEC-129

**Borrowing tickets: staff only, and a closed ticket names nobody**: status **VERIFIED**

- **Mechanism:** A ticket (`PM-000123`) is the record a reservation or a loan carries. The `ticket` table has no member column: the status and the member come from the reservation or the loan. Only `LIBRARIAN` and `ADMIN` reach `/api/desk/tickets/**`. A returned, cancelled or expired ticket answers with `memberId` and `memberName` null, is found only by its exact code, and never through the member filter. When a loan loses its member, `ticket.created_at` is overwritten with the loan's `out_at`, so a reservation time does not point back at the member.
- **Code:** `server/src/main/java/shelftap/server/loan/TicketViews.java:85`, `server/src/main/java/shelftap/server/loan/TicketDesk.java`, `server/src/main/java/shelftap/server/loan/LoanService.java:316`, `server/src/main/java/shelftap/server/loan/Retention.java:117`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:96`, `server/src/main/resources/db/migration/V21__ticket.sql`
- **Tests (green in addendum 7):** `TicketTest#aReservationCarriesItsTicketIntoTheLoanAndOnlyTheCodeFindsItOnceClosed`, `TicketTest#aReturnedLoanCannotBeTracedThroughItsTicket`, `TicketTest#ticketsAreStaffOnlyAndAnUnknownFilterIsRefused`, `TicketTest#turningHistoryOffLaterTakesTheReservationTimeOffTheTicket`, `TicketTest#theRetentionRunTakesTheReservationTimeOffTheTicket`
- **Threat stopped / standard:** Staff reading what a member used to borrow (Law 91/2025/QH15 Điều 3 khoản 2 and 3).
- **Reason chosen (source):** `TODO.md` item 17: "staff never see reading history"; `server/API.md` "Tickets".
- **How it works:** Ticket reads are audited `TICKETS_VIEW`; `TICKET_CREATE`, `TICKET_HANDOVER` and `TICKET_CANCEL` record changes. No test asserts these four audit rows.
- **Note:** The new `created_at` is tested on a return with history off (`LoanService.java:316`) and, for loans already returned (`Retention.java:117`), on turning history off later and on the 365-day retention run. Since addendum 8 the fulfilled reservation itself is deleted with history off and by the retention run (SEC-135).

### SEC-130

**Staff search by any key looks at open loans and reservations only**: status **VERIFIED**

- **Mechanism:** `GET /api/members` also matches a member id, card id, ticket code, and the barcode, tag, ISBN or title (from 3 characters) of the member's open loans and reservations. `GET /api/desk/titles` also matches a copy, a ticket code, and a member through open tickets. A returned loan or a closed reservation never matches a member. A page that matched through a book or a member writes `TICKETS_VIEW`. The search text is bound, capped at 100 characters and not logged: the request log keeps route templates (SEC-128) and `deploy/Caddyfile` has no `log` directive.
- **Code:** `server/src/main/java/shelftap/server/member/MemberSearch.java:67`, `server/src/main/java/shelftap/server/catalog/DeskTitles.java:63`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:94`
- **Tests (green in addendum 7):** `DeskSearchTest#membersAndTitlesAreFoundByABookOnlyWhileItIsOpen`, `DeskSearchTest#aHeldCopyAndTheOneCardThatCounts`
- **Threat stopped / standard:** The desk search turning into a lookup of who has read a book.
- **Reason chosen (source):** `TODO.md` item 18; `server/API.md` `GET /api/members`.
- **How it works:** The first test returns the book and then finds no member by its barcode or ticket code, and no title by the member's CCCD.
- **Note:** Staff do learn who has a given book now: that is the desk's job. That a closed reservation does not match is read from the query; it, the `TICKETS_VIEW` row of a search and the absence of the search text from logs have no test of their own.

### SEC-131

**A repeated read is audited once in five minutes**: status **VERIFIED**

- **Mechanism:** An audit row whose action ends in `_VIEW` is not written when the same actor, action, target and outcome was written in the last 5 minutes. A row about a change is never skipped.
- **Code:** `server/src/main/java/shelftap/server/audit/AuditService.java:81`, `server/src/main/resources/db/migration/V22__audit_view_index.sql`
- **Tests (green in addendum 7):** `DeskSearchTest#aRepeatedViewIsLoggedOnceInFiveMinutesAndAChangeAlways`
- **Threat stopped / standard:** Staff pages that refresh every 20 s burying the trail in identical rows.
- **Reason chosen (source):** `server/API.md` (audit); `TODO.md` item 18.
- **How it works:** The server looks for the earlier row, through the index of `V22`, before it writes.
- **Note:** KNOWN LIMIT: a repeat leaves no audit row, so a second read from another device or address inside the window is not in `audit_log` (the request log, SEC-128, still records each request for 30 days). The row of a search names no member (`members` or `titles`), so different searches inside the window leave one row.

### SEC-132

**Paying what is owed, and cash back at the desk**: status **VERIFIED**

- **Mechanism:** A member reads their own bills (annual fee and overdue fines) and pays all of them from the balance (`POST /api/me/bills/pay`, password or card-PIN session, all or nothing) or tops up exactly the shortfall (`settle`); confirming twice credits once. Staff read bills and payment history (audited) and pay part or all of the balance back in cash: the refund needs a password login at most 5 minutes old, cannot exceed the balance, and writes a `REFUND_CASH` ledger row and `WALLET_REFUND`. A payment from the balance locks the member row, then the fine. Card sessions are exempt from the password-change gate on the two member routes, as on the other wallet routes.
- **Code:** `server/src/main/java/shelftap/server/wallet/BillService.java:110`, `server/src/main/java/shelftap/server/wallet/TopupService.java:73`, `server/src/main/java/shelftap/server/wallet/WalletService.java:102`, `server/src/main/java/shelftap/server/member/MeController.java:216`, `server/src/main/java/shelftap/server/security/StaffStepUpFilter.java`, `server/src/main/java/shelftap/server/security/PasswordChangeGateFilter.java`, `server/src/main/resources/db/migration/V23__bills.sql`
- **Tests (green in addendum 7):** `BillTest#payingFromTheBalanceIsAllOrNothingAndTheRestCanBeTakenBackInCash`, `BillTest#settlingPaysExactlyWhatIsOwedAndConfirmingTwiceCreditsOnce`, `CardLoginTest#aCardSessionReadsTheBillsButCannotPayThem`
- **Threat stopped / standard:** Paying more than is owed, a double credit, cash leaving on a left-open staff session, a member refunding themselves.
- **Reason chosen (source):** `TODO.md` item 19; `server/API.md` (bills, refund).
- **How it works:** The tests cover all or nothing, the exact settle amount, confirming twice, a refund above the balance, a member token (403), an old staff login (`STEP_UP_REQUIRED`) and a card-tap session, which passes the password-change gate to read the bills and is refused at `bills/pay` (`STEP_UP_REQUIRED`).
- **Note:** No test checks the `WALLET_REFUND`, `MEMBER_BILLS_VIEW` and `MEMBER_PAYMENTS_VIEW` rows or races two payments. No paid fee or fine can be refunded and nothing returns to a bank. One librarian refunds alone: no second approver and no daily cap (S12).

## Addendum 8 (2026-12-25): lost and damaged books, closed reservations

Fresh run in this branch: `./gradlew :server:test` (Docker for Testcontainers): 445 tests, 0 failed, 4 skipped. `path:line` references are at `9fbe09e`. These rows cover the server; the Android, web and desktop screens are built separately and are not evidence here.

### SEC-133

**A report charges nothing; one librarian decision charges once**: status **VERIFIED**

- **Mechanism:** A member can report only their own open loan (someone else's answers 404) and cannot withdraw a report the server opened. A report (`loan_report`, no member column, no free text) changes no money. Only `LIBRARIAN` and `ADMIN` reach `resolve`; it locks the copy, then the loan, so of two desks the second finds the loan closed (409), and a unique index allows one fine per loan and kind. The decision is a return through the same code: the member link stays only while something is owed. The member is mailed the decision and the amounts after the commit, never the book's title; a mail that fails undoes nothing.
- **Code:** `server/src/main/java/shelftap/server/loan/LossService.java:87`, `server/src/main/java/shelftap/server/loan/LossService.java:119`, `server/src/main/java/shelftap/server/loan/LoanService.java:318`, `server/src/main/java/shelftap/server/account/AccountMails.java:139`, `server/src/main/resources/db/migration/V24__lost_damaged.sql`
- **Tests (green in addendum 8):** `LossTest#aReportWaitsForTheDeskAndOnlyItsOwnerCanMakeOrWithdrawIt`, `LossTest#twoDesksAtOnceChargeOnceAndTheMemberIsMailedWithoutTheTitle`, `LossTest#aMailThatFailsDoesNotUndoTheDecision`, `LossTest#aLoanWithAnOverdueFineAndAChargeShowsBothEverywhere`, `LossTest#theMaintenanceRunReportsALongOverdueLoanOnceForever`, `LossTest#aCardSessionMayReportLikeItMayRenewEvenOnAOneTimePassword`
- **Threat stopped / standard:** A member charged by a tap or a clock, charged twice, or reporting another member's book.
- **Reason chosen (source):** `SPEC.md` §6.5; `server/API.md` "Lost and damaged books".
- **How it works:** The amounts come from the server (the title's price or the default); the librarian may change the charge within 0 to 10000000 VND. Report audit rows and request-log rows are reading actions: retention and "history off" clear their actor, IP and device.
- **Note:** One librarian decides and can set the charge to 0 alone; the audit row (`TICKET_RESOLVE`) says the outcome, not the amount, which is in `fine`. A card tap can open or withdraw a report, as it can renew.

### SEC-134

**A copy found again is refunded once, and leads to no member after unlinking**: status **VERIFIED**

- **Mechanism:** `POST /api/desk/copies/{copyId}/found` (and `PUT` from `LOST` to `LENDABLE`) is staff only and locks the borrower, then the copy. An unpaid `LOST` charge is deleted; a paid one is credited as `CHARGE_REFUND`, at most once per fine (unique index on the ledger). The borrower is taken only from the copy's last loan, and only while it still names one: after retention or "history off" unlinked it, the answer is 0 and no ledger row is written.
- **Code:** `server/src/main/java/shelftap/server/loan/LossService.java:193`, `server/src/main/java/shelftap/server/catalog/CatalogAdmin.java:162`, `server/src/main/resources/db/migration/V24__lost_damaged.sql`
- **Tests (green in addendum 8):** `LossTest#aCopyFoundTwiceIsRefundedOnce`, `LossTest#findingAnUnpaidLostCopyVoidsTheChargeAndKeepsTheOverdueFine`, `LossTest#afterTheLoanIsUnlinkedFindingTheCopyRevealsNothing`, `RedesignMigrationTest` (V24 on a filled database)
- **Threat stopped / standard:** A double refund; the found book used to learn who had it (Law 91/2025/QH15 Điều 3 khoản 2 and 3).
- **Reason chosen (source):** `server/API.md` "Found again": privacy wins over the automatic refund.
- **How it works:** The money goes to the member's balance, from where the desk can pay it back in cash (SEC-132).
- **Note:** KNOWN LIMIT: for an unlinked loan the desk has to refund by hand, from the member's own receipt.

### SEC-135

**Closed reservations go with the reading history**: status **VERIFIED**

- **Mechanism:** With history off, a member's fulfilled, cancelled and expired reservations are deleted at the switch and then each one as it closes; the retention run deletes every closed one older than the retention period. The ticket of a cancelled or expired one goes with it, a fulfilled one's ticket stays with the loan. `GET /api/me/reservations` gives a session without a password login of the last 15 minutes (a card tap included) only `WAITING` and `READY`.
- **Code:** `server/src/main/java/shelftap/server/loan/Retention.java:135`, `server/src/main/java/shelftap/server/loan/ReservationService.java:292`, `server/src/main/java/shelftap/server/member/MeController.java:209`
- **Tests (green in addendum 8):** `LossTest#closedReservationsGoWithHistoryOffAndACardTapSeesOnlyOpenOnes`, `LossTest#theRetentionRunDeletesOldClosedReservations`, `LossTest#withHistoryOffAReportLosesItsActorOnceTheLoanEnds`
- **Threat stopped / standard:** A stolen card or an old session listing what a member wanted to read; reading data kept past its purpose (Law 91/2025/QH15 Điều 3 khoản 3, Điều 14).
- **Reason chosen (source):** `TODO.md` item 21.
- **How it works:** The deletes run inside the same transaction as the switch, the close or the maintenance run.
- **Note:** `idempotency_key` still links a member to a self-checkout loan for 48 hours.

### SEC-136

**Self-service return is kiosk-only (`amr=pin`)**: status **VERIFIED**

- **Mechanism:** `POST /api/me/returns` requires an access token whose `amr` contains `pin` (`CARD_PIN` proved over a contact card session with PIN). Password, plain NFC card and CCCD sessions are refused with `403 STEP_UP_REQUIRED`. `PasswordChangeGateFilter` narrows its card-session exemption for `POST /api/me/returns` to `amr=pin` only, so a plain card session with `mustChangePassword` gets `403 PASSWORD_CHANGE_REQUIRED`.
- **Code:** `server/src/main/java/shelftap/server/member/MeController.java:190`, `server/src/main/java/shelftap/server/security/PasswordChangeGateFilter.java:75`
- **Tests (green in addendum 9):** `LibrarianWorkflowTest#memberReturnsRequiresCardPinKioskSession`, `LibrarianWorkflowTest#kioskReturnWorksWithMustChangePasswordOnlyWithPin`, `PasswordChangeGateFilterUnitTest#cardPinTokenBypassesPasswordChangeGateOnReturnRouteButPlainCardDoesNot`, `DeskCirculationTest#memberSelfReturnOnlyReturnsOwnLoan`
- **Threat stopped / standard:** A member closing a loan remotely from home using a previously copied or photographed static NFC tag UID (accountability / ASVS V4.1).
- **Reason chosen (source):** `WORKFLOW.md` §4–§6 and `server/API.md` `POST /api/me/returns`.
- **How it works:** `MeController.returnBook` checks `caller.pinLogin()` before looking up the tag or loan. `PasswordChangeGateFilter.isCardExempt` takes `hasPinClaim(jwt)` and allows `/api/me/returns` only when true.
- **Note:** KNOWN LIMIT: a cloned static UID still works at an unsupervised kiosk; physical deployment requires staff sightline or a return drop box (`WORKFLOW.md` §5–§6).

### SEC-137

**Staff exit check uses the staff token and exposes no member data**: status **VERIFIED**

- **Mechanism:** `POST /api/desk/exit-check` requires `LIBRARIAN` or `ADMIN` and accepts `{ code }` in the JSON body (tag UID upper-cased or trimmed barcode), never in the URL path. It returns `{ copyId, title, coverUrl, barcode, onLoan }` with no member name or ID, and writes audit row `EXIT_CHECK` with `copyId` as target and `ON_LOAN` or `NOT_ON_LOAN` as outcome (never logging the tag or barcode). The separate gate key (`X-Gate-Key` on `GET /api/gate/{tagId}`) never enters the staff phone.
- **Code:** `server/src/main/java/shelftap/server/loan/DeskLookupService.java:95`, `server/src/main/java/shelftap/server/loan/DeskController.java:81`, `server/src/main/java/shelftap/server/security/SecurityConfig.java:92`
- **Tests (green in addendum 9):** `LibrarianWorkflowTest#exitCheckReportsLoanStatusWithoutMemberDataAndAuditsCopyId`
- **Threat stopped / standard:** Embedding a shared static gate secret in a mobile APK; screenshots faking a valid loan; swapped stickers (visual cover/barcode check); leaking who borrowed a book (Law 91/2025/QH15 Điều 3 khoản 2, ASVS V4.1/V7.1).
- **Reason chosen (source):** `WORKFLOW.md` §4–§5 and `server/API.md` `POST /api/desk/exit-check`.
- **How it works:** The route runs under the staff JWT and looks up the copy and open loan in SQL, returning only book metadata and `onLoan`. `PUT /api/copies/{copyId}/tag` also refuses changing a tag while the copy is on loan (`409 CONFLICT`), so a loaned tag cannot be moved onto another book to pass the exit check.
- **Note:** KNOWN LIMIT: without doorway HF/RFID gate antennas there is no passive walk-through detection; cheap static UIDs can still be cloned (`WORKFLOW.md` §6).

### SEC-138

**Librarian session on the phone is isolated from member state and omits money/card functions**: status **PARTIAL**

- **Mechanism:** Staff login uses `POST /api/staff/login` into distinct states `SessionState.StaffActive(role)` and `SessionState.StaffPasswordChangeRequired` (never `Active` or `PasswordChangeRequired`). The role claim in the access JWT is read only to pick screens; the server verifies the token and role on every call. The staff refresh token uses the same Keystore `RefreshTokenVault` bound to `deviceId` (12 h idle / 24 h max server-side, SEC-106). Because `SessionState.signedIn` includes both staff states, the app idle limit and optional biometric lock (`lockIfEnabled`) apply to staff sessions too. `sessionCue` maps both staff states to `SessionCue.ENDED`, so no member worker (`ReservationReadyMonitor`, `ReminderService`) runs, no `/api/me/*` call fires, and the previous member's scheduled alarms and notified reservation IDs are cleared on staff login. `StaffApi` omits member names from its DTOs (`HoldRow`, `DeskLookup`, `ExitCheck`, `ClearRow`) and exposes no money, cash, refund, card, staff-account or policy routes.
- **Code:** `android/app/src/main/kotlin/shelftap/android/session/SessionState.kt:20`, `android/app/src/main/kotlin/shelftap/android/session/SessionManager.kt:125`, `android/app/src/main/kotlin/shelftap/android/session/SessionManager.kt:312`, `android/app/src/main/kotlin/shelftap/android/reminder/SessionCues.kt:11`, `android/app/src/main/kotlin/shelftap/android/api/StaffApi.kt:117`, `android/app/src/main/kotlin/shelftap/android/ui/staff/ExitViewModel.kt:33`
- **Tests (green in addendum 9):** `StaffSessionTest#staffLoginSendsUsernameAndDeviceAndTheRolePicksTheState`, `StaffSessionTest#aForcedPasswordChangeStaysAStaffState`, `StaffSessionTest#aTokenWithoutAStaffRoleIsNotTakenAsAStaffSession`, `StaffSessionTest#aRestoredSessionIsRoutedByTheRoleOfTheNewAccessToken`, `StaffSessionTest#theIdleLimitEndsAStaffSessionToo`, `StaffSessionTest#aStaffSessionStartsNoMemberWorkerAndEndsTheMembersAlarms`, `StaffApiTest#deskCallsUseTheContractsPathsAndBodies`, `StaffViewModelsTest#theExitVerdictIsAlwaysTheLastBooks`, `StaffViewModelsTest#aTapOnTheHoldsShelfDoesTheMoveOfItsList`, `StaffViewModelsTest#aReturnSaysWhereTheBookGoesAndCanBeShelvedOnce` (Android JVM unit tests on branch `adhoc-1228-3s-librarian-android`)
- **Threat stopped / standard:** Staff login inheriting member workers or showing a previous member's due alarms/notifications; privilege confusion in the UI; member names leaking onto the phone holds list; exposing card/wallet/admin surfaces on a handheld scanner (MASVS AUTH-1/AUTH-2, STORAGE-1, PRIVACY-1; Law 91/2025/QH15 Điều 3 khoản 2).
- **Reason chosen (source):** `WORKFLOW.md` §1/§4/§6 and `design.md` §D.
- **How it works:** `staffLogin` refuses any access token lacking a `LIBRARIAN`/`ADMIN` role claim (`403 FORBIDDEN`) and clears `trusted.signedIn(null)` so a revoked staff session never drops a member's trusted CCCD account. `adopt` routes purely by `staffRole(accessToken)` and `mustChangePassword`. `ExitViewModel` cancels any in-flight check when a new tag arrives and treats 404/failure as non-green so stale answers never appear as permission to leave.
- **Note:** **PARTIAL** because only JVM unit tests cover the above; the Keystore vault (`SEC-54`), optional biometric lock (`SEC-55`), and cold-start idle check (`SEC-96`) have not been run on a physical phone with an enrolled fingerprint, and no Android instrumented test exercises `staffLogin` end-to-end. **Known limit:** an unlocked staff phone with an active session can still perform desk lookups, returns, holds moves, tag edits and exit checks until the session ends (12 h idle / 24 h max or revocation).

## Known limits and gaps

| Limit | SEC | Source |
|---|---|---|
| ~~Access token stays valid up to 15 minutes after a block, suspension or password change~~. Closed by the merge: a revoked session's access token is refused at once | SEC-06, SEC-15, SEC-84 | README; addendum |
| Rate limiter is in memory on one node and keys on the socket address (behind a proxy all clients share one IP unless the two settings commented in `application.yml` are set; the deployment sets them, SEC-101); the per-caller limit (SEC-89) has the same single-node limit | SEC-05, SEC-89 | README; `RateLimiter.java:10` |
| Lockout keys on account plus client address (5 in 15 minutes) with a per-account ceiling of 50 across addresses; the ceiling can still be used to lock an account for everybody, and there is no staff-lockout alert | SEC-04, SEC-113 | Addendum 3 |
| The deferred findings of the 2026-12-15 audit: staff second factor (declined), column and backup encryption, SHA pins (database roles and the CI environment are done, SEC-117, SEC-118), insider card issue, desk money caps, JWT key rotation, device-bound refresh, cover host allow-list, desktop items | SEC-116, SEC-79, SEC-103 | Addendum 3 |
| The log mailer prints codes and initial passwords while profile dev is active and SMTP values and `RESEND_API_KEY` are not set (demo only) | SEC-125, SEC-104 | Addendum 5 |
| Member date of birth and phone are stored in clear in PostgreSQL (the CCCD is encrypted since migration V10, SEC-79); the DB connection has no TLS by default | SEC-79 | README (column encryption "a candidate next step"); `application.yml` datasource URL (audit) |
| ~~There is no production server, so no release with real pins exists~~. Closed by addendum 2: CI builds pinned releases for the demo server. A release build without two pins still fails unless `-Pshelftap.allowUnpinnedRelease=true` is passed | SEC-65, SEC-82, SEC-97 | README; `android/app/build.gradle.kts:27` |
| ~~Release builds pin the Let's Encrypt roots, not the server key, so any Let's Encrypt certificate for the host passes; a Let's Encrypt root change needs a new APK before the switch~~. Closed by SEC-120: the pins are the server's own key and an offline backup key. The cost is that the server key must not be lost (`deploy/README.md`, Certificate pins) | SEC-65, SEC-120 | Addendum 4 |
| The public demo server runs the dev profile: demo accounts and the simulated top-up confirmation are live there. The confirmation now needs the owner's token and has a daily cap (SEC-111) but still credits unpaid money | SEC-104, SEC-42, SEC-111 | Addendum 2, 3 |
| Backups are on the same VPS, no off-site copy, restore not rehearsed; the CI deploy user is root-equivalent through the `docker` group | SEC-103, SEC-102 | Addendum 2 |
| Biometric lock never run on a phone with an enrolled fingerprint | SEC-55 | README |
| A plain card login (the Android NFC login) proves possession only: history and privacy need a password login and it cannot spend. The kiosk's CARD_PIN login proves the PIN (SEC-109) as far as the card is honest | SEC-13, SEC-109, SEC-110 | README; addendum 3 |
| Wallet is demo-grade: dev-only QR confirmation, nightly fee job on one node, the only refund is cash from the balance at the desk (no paid fee or fine can be reversed, nothing returns to a bank), only a per-request cap on librarian cash top-ups | SEC-42, SEC-40, SEC-43, SEC-78, SEC-132 | README; addendum 7 |
| `idempotency_key` links a member to a self-checkout loan for 48 hours. (~~A closed reservation keeps the member and the title after history is turned off~~: closed by SEC-135.) | SEC-27, SEC-135 | Addendum 7, 8 |
| One librarian alone decides a lost or damaged charge, 0 included; a copy found after the loan lost its member link is refunded by hand; the data export lists an open report only | SEC-133, SEC-134 | Addendum 8 |
| The 60 s idle end and the bill-payment confirmation are desktop (client) behaviour; the server still checks every payment | SEC-76, SEC-41 | README |
| Due-date reminders are re-set only when the app opens; after a reboot or a desk return one can be missing or fire once for a returned book | SEC-68 | README |
| KEK = SHA-256(salt ‖ 6-digit PIN): someone who dumps the chip can brute-force 10^6 PINs offline; protection rests on chip tamper resistance and the 3-try limit | SEC-48 | `SPEC.md` §7; `card-spec.md:30` |
| Plain card signing needs no PIN and works while the PIN is blocked (the PIN-bound command refuses until the PIN was verified); a relay of a live nonce is not prevented by the protocol | SEC-14, SEC-49, SEC-109 | Audit note; addendum 3 |
| Audit and ledger triggers fire on row UPDATE/DELETE only: TRUNCATE, a dropped trigger or a superuser bypass them | SEC-26, SEC-38 | Audit; `V1__schema.sql:148` says "SQL row operations" |
| A member's new password and, since addendum 3, the one-time password staff set at registration need 8 characters (15 until 2026-12-16, then lowered by project decision, see SEC-90) and pass a short hand-made blocklist (not a breach corpus) | SEC-09, SEC-90, SEC-114 | Audit; addendum |
| One shared HS256 key for access tokens, no key rotation | SEC-06 | Audit |
| Device-integrity checks run on the client and can be bypassed on a rooted phone; no server-verified attestation | SEC-67 | Audit |
| The `measure` build type trusts user CAs and is signed with the debug key; it must never be shipped | SEC-66 | Audit; comment in `src/measure/.../network_security_config.xml` |
| The PIN passes through a Java `String` on the desktop and cannot be wiped | SEC-77 | Audit |
| Real card not available: contactless refusal (`6986`), EEPROM contents and RSA timing are untested on hardware | SEC-52, SEC-48, SEC-80 | `card-spec.md:152,157` |
| Desktop UI tests are skipped on a headless JRE; Android instrumented tests were not run | SEC-76, SEC-54, SEC-55, SEC-62 | Audit environment |
| A session lives up to 90 days from login (owner's choice; NIST SP 800-63B-4 advises at most 30 days at AAL1) | SEC-86 | Addendum |
| A member who ever had a wallet transaction cannot erase the account online; the desk settles it by hand, with no flow for that yet | SEC-93 | Addendum |
| The cold-start inactivity wiring and Certificate Transparency have not run on a phone (CI has run on GitHub since 2026-12-15) | SEC-96, SEC-98, SEC-99 | Addendum |

## Not done (PLANNED)

| Id | Item | Source |
|---|---|---|
| SEC-78 | Real payment gateway callback | `SPEC.md` §8 lists "real payment gateway integration" as out of scope; README row on the simulated confirmation names the required design. |
| SEC-79 | Column encryption for CCCD, date of birth and phone | README known limit: "Column encryption is a candidate next step" |
| SEC-80 | Real card: CAP file, JCOP install, contactless rule on hardware | `CLAUDE.md` (Card code rules): "A CAP file for the real card is not built yet"; `SPEC.md` §2.1 hardware; card-spec.md:157 "Check on the real card when it arrives". |
| SEC-81 | Admin functions: manage librarian accounts, loan policy, card keys | `SPEC.md` §1 actors table ("Admin | Desktop app | Manages librarian accounts, loan policy and card keys"). |

Other items in `SPEC.md` and `smart-card/requirements.md` (catalog management screens, librarian reports, notifications for ready reservations) are product features, not security mechanisms, and are not tracked here. Checkpoint 3 of `smart-card/requirements.md` (desktop software with a database) is met by the `desktop/` and `server/` modules.

## Old README check

Each row of the pre-audit `security/README.md` was checked against the code and the tests. The new README replaces it.

| Old README row | Result | Evidence |
|---|---|---|
| Password login | Accurate | SEC-01..05, SEC-34, SEC-61, SEC-66 |
| Session and tokens | Accurate; Keystore/StrongBox part is IMPLEMENTED (instrumented tests not run), biometric part PARTIAL | SEC-06..08, SEC-53..57 |
| Card login over NFC | Accurate; `6986` is IMPLEMENTED only (jCardSim cannot simulate contactless) | SEC-14..17, SEC-52, SEC-59 |
| First login and password change | Accurate; minimum length stated as 10, with the ASVS gap | SEC-09 |
| Catalog search and title details | Accurate | SEC-29, SEC-30 |
| Self-checkout by tapping a book tag | Corrected: integrity flags reach the audit log only from the auth calls (login, refresh, card-auth), not from loan calls | SEC-22, SEC-26, SEC-60, SEC-67 |
| My loans, renewals and fines | Accurate | SEC-11, SEC-12, SEC-23 |
| Reservations | Accurate | SEC-12, SEC-23 |
| Reading history and privacy setting | Citation replaced: Decree 13/2023 expired 2026-01-01; reading history is assessed against NĐ 356/2025 Điều 4 khoản 1 (see F-1, SEC-83); `FLAG_SECURE` is set on the whole window, not only on personal-data screens | SEC-13, SEC-27, SEC-63 |
| Due-date reminders | Accurate; scheduling logic VERIFIED, notification privacy IMPLEMENTED | SEC-68, SEC-69 |
| Gate check | Accurate | SEC-25 |
| Staff: register member, issue card, mark card lost/revoked | Accurate | SEC-15..18, SEC-26 |
| Staff: search members and view detail | Accurate | SEC-28 |
| Staff: unlock a card and reset its PIN (C4) | Accurate | SEC-19, SEC-20, SEC-50 |
| Kiosk circulation | Accurate; TLS trust and RAM-only tokens VERIFIED | SEC-09, SEC-13, SEC-72..74 |
| Staff: desk circulation and fine payment | Accurate | SEC-24 |
| Wallet, annual fee and QR top-up | Corrected: "sum of amount_vnd always equals the balance" is by construction, not enforced or tested; DB constraints and the append-only trigger have no test; row lock has no race test (PARTIAL) | SEC-35..41, SEC-43 |
| Simulated QR top-up confirmation | Accurate; IMPLEMENTED (no test hits the route) | SEC-42, SEC-78 |
| Kiosk reports a blocked card | Accurate; unit tests only, no HTTP-level test | SEC-21, SEC-75 |
| ATM-style kiosk session | Corrected: only the QR top-up dialog pauses the idle timer; IMPLEMENTED because the UI tests were skipped here | SEC-76 |
| App protection (whole Android app) | Corrected: pinning is a KNOWN LIMIT (no pins configured); integrity flags are warn-only and bypassable | SEC-61..67 |
| Server platform | Accurate | SEC-29..34 |

## Audit findings that change what you can say

- **F-1 (legal basis).** The README, `CLAUDE.md` and `SPEC.md` call reading history personal data "under Decree 13/2023". Decree 13/2023 expired on 2026-01-01 (NĐ 356/2025/NĐ-CP Điều 42 khoản 2). Current basis: Law 91/2025/QH15 (Điều 38 khoản 1, in force 2026-01-01) and NĐ 356/2025/NĐ-CP (Điều 42 khoản 1). Reading history is assessed against NĐ 356/2025 Điều 4 khoản 1 (sensitive personal data list); see `security/phan-tich-du-lieu-ma-hoa.md` §2 for the clause analysis. The stale citations were replaced in code, UI and spec (SEC-83); `V1__schema.sql:59` keeps its old comment because it is an applied Flyway migration.
- **F-2 (audit log).** Integrity flags are stored on the auth audit rows, not on app-originated loan rows (SEC-26).
- **F-3 (kiosk idle).** Only the QR top-up dialog pauses the 60 s timer (SEC-76).
- **F-4 (FLAG_SECURE).** Whole window, not only personal-data screens (SEC-63).
- **F-5 (wallet).** Ledger-sum claim, DB constraints, trigger and row lock have no test (SEC-36..38).
- **F-6 (pinning).** No pins configured, so no release build is pinned (SEC-65). Closed 2026-12-15 by addendum 2: CI release builds are pinned (SEC-65, SEC-82).
- **F-7 (tests).** 7 desktop UI tests skipped (headless JRE); Android instrumented tests not run (see Test runs).
- **F-8 (undocumented feature).** The recommendation service (on-device, reads history only when allowed) was not in the old README (SEC-70).

## Sources

All fetched on 2026-12-08. Standards are cited by control id; the text of each cited control was read at the URL.

| Source | Used for | URL |
|---|---|---|
| Luật Bảo vệ dữ liệu cá nhân 91/2025/QH15, Điều 2 (definitions), Điều 3 (principles: khoản 2 scope and purpose, khoản 3 storage period, khoản 4 protection measures), Điều 12 (encryption), Điều 14 (deletion, de-identification), Điều 38 (effect) | SEC-24, SEC-27, SEC-28, SEC-47, SEC-79, F-1, SEC-83 | https://vbpl.vn/van-ban/chi-tiet/luat-bao-ve-du-lieu-ca-nhan-so-91-2025-qh15--179252 (official national legal database; text saved by the orchestrator, fetched 2026-12-08) |
| Nghị định 356/2025/NĐ-CP, Điều 3 (basic data), Điều 4 (sensitive data; khoản 2 access limits), Điều 42 (effect; khoản 2: Decree 13/2023 expires) | SEC-27, SEC-28, SEC-79, F-1, SEC-83 | https://vbpl.vn/van-ban/chi-tiet/nghi-dinh-so-356-2025-nd-cp-quy-dinh-chi-tiet-mot-so-dieu-va-bien-phap-thi-hanh-luat-bao-ve-du-lieu-ca-nhan--187276 |
| Nghị định 13/2023/NĐ-CP (expired 2026-01-01; named only as the superseded text, and because `V1__schema.sql:59` still cites it; SEC-83) | SEC-83 | superseded, no source used for any claim |
| OWASP ASVS 4.0.3 (V2.1.1, V2.1.7, V2.2.1, V2.4.1, V2.5.1, V3.3.1, V3.5.2, V3.7.1, V4.1.1, V4.1.3, V4.2.1, V5.1.3, V5.3.4, V7.1.1, V7.4.1, V9.1.1, V9.1.2, V11.1.4, V11.1.6, V14.4.3-5) | SEC rows | https://github.com/OWASP/ASVS/tree/v4.0.3/4.0/en |
| OWASP MASVS v2 controls (STORAGE-1/2, CRYPTO-1/2, AUTH-1/2/3, NETWORK-1/2, PLATFORM-1/3, CODE-4, RESILIENCE-1/2/3, PRIVACY-1/2) | SEC rows | https://github.com/OWASP/owasp-masvs/tree/master/controls |
| OWASP Password Storage Cheat Sheet (Argon2id: m=19456 (19 MiB), t=2, p=1) | SEC-01 | https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html |
| RFC 8725 JWT Best Current Practices §3.1, §3.2 | SEC-06 | https://www.rfc-editor.org/rfc/rfc8725 |
| RFC 9700 OAuth 2.0 Security BCP §4.14 Refresh Token Protection | SEC-07 | https://www.rfc-editor.org/rfc/rfc9700 |
| RFC 8017 PKCS #1 v2.2 §8.2 RSASSA-PKCS1-v1_5 | SEC-14 | https://www.rfc-editor.org/rfc/rfc8017 |
| NIST SP 800-38D (GCM), SP 800-38A (CBC) | SEC-53, SEC-48 | https://csrc.nist.gov/pubs/sp/800/38/d/final ; https://csrc.nist.gov/pubs/sp/800/38/a/final |
| OWASP Secrets Management Cheat Sheet | SEC-33 | https://cheatsheetseries.owasp.org/cheatsheets/Secrets_Management_Cheat_Sheet.html |
| Project documents: `SPEC.md`, `smart-card/card-spec.md`, `smart-card/requirements.md`, `server/API.md`, `CLAUDE.md` | reasons and plan | repository |

Access notes: the NIST, OWASP, RFC and GitHub URLs above returned HTTP 200. The Law and Decree 356 texts were read from the copies saved by the orchestrator at `~/work/.herdr/adhoc-1208-sec-report/sources/` (fetched from vbpl.vn on 2026-12-08); `thuvienphapluat.vn` returns 403 to automated clients and is not used. The text of NIST SP 800-38D/38A and the Secrets Management Cheat Sheet was not re-read; they are cited for the topic, not for a quoted figure.
