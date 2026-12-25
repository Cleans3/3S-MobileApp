# ShelfTap threat model

Draft 3, 2026-12-15 (draft 2: 2026-12-08). Covers the server, the Android member app, the desktop app (librarian desk and ATM-style kiosk with the wallet), the library card applet and the book tags, as they are after the security-hardening branch was merged with `main`, and the demo deployment on one VPS (draft 3). Draft 1 (2026-11-28) was written before the desktop app and the wallet existed.

Sources: `SPEC.md` (§1 actors, §2 parts, §7 privacy and security constraints), `smart-card/card-spec.md`, `server/API.md`, the function table in [`README.md`](README.md) and the evidence in [`EVIDENCE.md`](EVIDENCE.md). Each mitigation names its `SEC-nn` id; open `EVIDENCE.md` for the code, the test and the status of that id. This file does not repeat them.

## 1. System and trust boundaries

```
 Library card (Java Card) ─[B1 contact APDU]─ Desktop app (desk, kiosk) ─[B4 HTTPS]─┐
        └───────────────[B2 NFC, C7 only]──── Android member app ─────[B3 HTTPS]────┤
 Book tag (ISO 15693) ──[B5 NFC, UID read]──── Android member app                     ├── Server ─[B7]─ PostgreSQL
 Simulated gate ──────────────────────────────────────────────────────[B6 gate key]──┤
 Bank (simulated by a dev-only route) ────────────────────────────────[B8 top-up]────┘
 Dependencies and CI (Maven Central, Google, GitHub Actions) ──[B9 build]── every module
```

| Boundary | What crosses it | Trust rule |
|---|---|---|
| B1 card ↔ desk PC or kiosk | PIN, profile, photo, admin commands | The card trusts nothing it cannot check (PIN, admin challenge). The PIN travels in clear over the contact reader (card-spec §8). |
| B2 card ↔ phone (NFC) | Card ID, nonce, RSA signature | Only AUTHENTICATE (C7) and SELECT work over contactless; the applet refuses PIN and profile commands there (`6986`). |
| B3 phone ↔ server | Credentials, tokens, loan requests, personal data, data export | The server trusts no client decision. The phone is untrusted even when its integrity checks pass. |
| B4 desktop ↔ server | Staff credentials, member registration, card issue, desk circulation, kiosk member sessions, cash top-ups | Staff roles are checked on the server; staff are trusted with care, not blindly (§4 T30–T31, T44, T46). The kiosk is a shared machine: what it shows belongs to whoever holds the card now. |
| B5 book tag ↔ phone | Tag UID only | The UID is public and copyable. It identifies a copy; it does not prove the copy is present. |
| B6 gate ↔ server | Tag UID, yes/no | Device key in a header; the answer carries no member data. |
| B7 server ↔ database | Everything | Same host or private network; a database dump is treated as a separate attacker (A7). |
| B8 bank ↔ server | Top-up confirmation | Today a dev-only route stands in for the bank. A real deployment must accept only a signed callback (SEC-78, planned). |
| B9 build | Libraries, Gradle plugins, workflow actions | Pinned versions; updates arrive as reviewed pull requests. |

**The core rule** (`SPEC.md` §2): the server is the only thing that decides. Loans and money are never stored on the card or decided on the phone or the kiosk, and the member app never holds a tag password.

## 2. Assets

| Asset | Why it matters |
|---|---|
| Member account and session | Lets someone borrow, reserve, pay and see personal data as the member |
| Reading history | Personal data that can reveal sensitive categories by inference; protected at the sensitive level (Law 91/2025/QH15, Decree 356/2025/NĐ-CP) |
| Member identity data: CCCD number, date of birth, phone, photo | Personal data; on the server and, encrypted, on the card |
| Wallet balance and ledger | Real money paid in by top-up or cash; pays the annual fee and fines |
| Card private key and data key (DK) | Card login and the card's encrypted profile |
| Server secrets: JWT signing key, `K_master`, gate key, DB password | `K_master` derives every card's admin key; the JWT key mints any session |
| Loan records | Who has which book; fines follow from them |
| Audit log | Evidence for disputes and incident review |
| Service availability | Self-checkout, the kiosk and the catalog for every member |

## 3. Attackers

| ID | Attacker | Can |
|---|---|---|
| A1 | Anyone on the internet | Call public endpoints, try credentials, flood requests |
| A2 | A dishonest member | Own account, card and phone (rooted, patched APK, custom HTTP client) |
| A3 | Someone holding a stolen phone or card | Physical possession, maybe an unlocked phone |
| A4 | Someone close by with an NFC reader | Read or relay a card or tag within a few centimetres |
| A5 | Network attacker | Same Wi-Fi, rogue access point, TLS interception |
| A6 | A dishonest librarian, or malware on the desk PC or kiosk | Staff API access, sees PINs typed on the desk or kiosk |
| A7 | Someone with a database dump or backup | Read every table offline |
| A8 | Someone with a lab-dumped chip | Raw card memory |
| A9 | The next person at the kiosk | Uses whatever the previous member left on screen |
| A10 | Someone who compromises a dependency or a workflow action | Code that runs in the build or in the shipped app |

Out of scope: an attacker in full control of the server host, side-channel and fault attacks on the chip beyond what the vendor's certification covers, real gate hardware (`SPEC.md` §8), and a real bank gateway (not built).

## 4. Threats

STRIDE letters: **S**poofing, **T**ampering, **R**epudiation, **I**nformation disclosure, **D**enial of service, **E**levation of privilege.

Status: **Mitigated** (in code, tested or reviewed), **Partial** (in code, with a gap named), **Open** (not handled yet), **Accepted** (known and left as is, with the reason).

IDs T1–T36 keep their numbers from draft 1. T37–T47 are new in draft 2 and sit in the section they belong to.

### Accounts and sessions

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T1 | Guess passwords, credential stuffing | A1 | S | Argon2id (SEC-01); lockout for 15 min after 5 failures (SEC-04); per-IP rate limit on every credential endpoint, `429` + `Retry-After` (SEC-05); a member's new password has 8 to 128 characters and is checked against a blocklist (SEC-90): 8 is a project decision for the demo, below the 15 that NIST SP 800-63B-4 asks for a single-factor password, so lockout, rate limit and blocklist carry the guessing risk. Staff-issued one-time passwords follow the same rule and must be changed at first login (T8) | Mitigated |
| T2 | Find which emails have accounts | A1 | I | Same error for an unknown email and a wrong password, and the same work (SEC-02, SEC-03) | Mitigated |
| T3 | Lock a victim out on purpose | A1 | D | Per-IP limit slows it; lockout keys on the login name, so a victim can still be locked out for 15 min (SEC-04) | Open (README known limit) |
| T4 | The rate limiter is bypassed across nodes or behind a shared NAT | A1 | D, S | In-memory limiters on one node: per IP on the credential endpoints (SEC-05) and 120 requests a minute per signed-in caller (SEC-89). Behind a proxy every client shares one IP unless the forwarded-header settings in `application.yml` are turned on; the deployment turns them on and trusts Caddy's address only (SEC-101) | Partial (README known limit) |
| T5 | Use a stolen access token | A3, A5 | S | 15-minute JWT kept in memory only, typed `at+jwt` and bound to the `shelftap-api` audience (SEC-06, SEC-88). Since the merge it is refused at once when its session is revoked by logout, password change, card block, suspension or erasure (SEC-84); draft 1 had it valid up to 15 min longer | Mitigated |
| T6 | Steal the refresh token from the phone | A3, A2 | S, I | Stored as SHA-256 on the server; on the phone encrypted with a non-exportable Keystore key (StrongBox when present); backups and device transfer off; bound to the device ID; rotated on every use; reuse revokes the whole family (SEC-07, SEC-53, SEC-54, SEC-56, SEC-58). The member sees every session and can end one (SEC-85) | Mitigated |
| T7 | Use an unlocked stolen phone | A3 | S, I | Inactivity logout, which since the merge also holds after the process is killed (SEC-57, SEC-96); optional biometric lock on the Keystore key (SEC-55); `FLAG_SECURE` on the app window (SEC-63). Neither the biometric lock with an enrolled fingerprint nor the cold-start wiring has run on a phone | Partial |
| T8 | Skip the first password change | A2 | E | Server answers 403 to everything but `/api/me`, the password change and logout while `mustChangePassword` is set (SEC-09) | Mitigated |
| T51 | Find which emails have accounts through self-registration or recovery | A1 | I | `POST /api/register/email` and `POST /api/recovery/forgot` answer 202 with the same body for a new email or stranger and a member and pass the same throttle; a member gets a mail, not a code, on registration (SEC-122, SEC-126); a recovery link says nothing about the account until it is used. A mail outage answers 503 only for a member | Mitigated |
| T52 | Guess or flood email codes (brute force, mail bombing one address) | A1 | S, D | 10^6 values, 5 tries then the code is burned, 10-minute life, one send a minute and five an hour per email, per-address limit on the routes, codes stored only as an HMAC (SEC-121) | Mitigated |
| T53 | Change the password of an unlocked phone's account, or lock the owner out with a password change | A3 | S, E | Needs an email code and the current password, one change in 10 days, a notice with a one-time recovery link that bypasses the 10-day rule and ends every session (SEC-123, SEC-124). The mailbox is the second factor, so a mailbox open on the same phone is not independent | Partial |
| T37 | Keep a stolen session alive for good, or pile up sessions | A3 | S | At most 5 sessions per member and a 90-day absolute life (SEC-86); the member lists and ends sessions, which needs a password login from the last 15 minutes (SEC-85, SEC-87); staff list and end a member's sessions (SEC-91). 90 days is a choice; NIST SP 800-63B-4 advises at most 30 days at AAL1 | Mitigated |

### Transport and app

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T9 | Intercept or change traffic | A5 | T, I | HTTPS only (TLS 1.2/1.3) on the server and in the app, cleartext off (SEC-34, SEC-66); the desktop verifies the host name (SEC-72). A release build now fails without two pins unless explicitly opted out, and a test runs a real TLS handshake against a pinned key (SEC-97); Certificate Transparency from Android 16 (SEC-98). Since draft 3, CI builds pinned releases for the demo server, with TLS from Let's Encrypt at Caddy (SEC-65, SEC-82, SEC-101). The pins are the Let's Encrypt roots, so any Let's Encrypt certificate for the host passes | Mitigated |
| T10 | Patch the APK or run it rooted to skip client checks | A2 | T, E | Every decision is on the server. Root, emulator, debugger and signature checks are only reported (`X-Device-Integrity`) and logged (SEC-67); R8 and log stripping raise the cost of reading the app (SEC-64) | Mitigated (client checks are advisory by design) |
| T11 | Capture screens or trick taps with an overlay | A2, A3 | I, T | `FLAG_SECURE`, touches filtered when obscured (SEC-63) | Mitigated |
| T12 | Read data from another app on the phone | A2 | I | Only the launcher activity is exported; NFC is read only in the foreground; nothing personal is logged (SEC-61, SEC-62, SEC-71) | Mitigated |

### Library card and kiosk

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T13 | Clone a card or replay a login | A4, A2 | S | RSA-2048 key generated on the chip and never exported; 32-byte nonce, single use, 60 s, bound to the card ID; blocked, lost and revoked cards rejected (SEC-14, SEC-15, SEC-49). Tested on jCardSim only; no CAP file for a real card yet (SEC-80) | Partial (simulator only) |
| T14 | Relay a card in someone's pocket to the attacker's phone within the 60 s window | A4 | S | Needs the victim's card within a few cm. The session is `amr=card` (possession only): it cannot read reading history or change privacy (`STEP_UP_REQUIRED`, SEC-13), but it can borrow and reserve. The member can end the session in Signed-in devices (SEC-85) and ask the desk to mark the card lost | Accepted. NFC has no distance bounding |
| T15 | Skim personal data from the card over NFC | A4 | I | Applet refuses PIN, profile and photo commands over contactless (`6986`, SEC-52); the profile is AES-encrypted under DK (SEC-48) | Partial (simulator only) |
| T16 | Guess the PIN on the card | A3 | S | `OwnerPIN` with 3 tries, persistent and decremented before the compare; blocked cards need an admin reset (SEC-44, SEC-19). The kiosk reports a card blocked by wrong PINs to the server, which ends its sessions (SEC-75, SEC-21) | Mitigated |
| T17 | Brute-force the 6-digit PIN key from a dumped chip | A8 | I | Rests on the chip's tamper resistance (`SPEC.md` §7, SEC-48) | Accepted |
| T18 | Malware on the desk PC or kiosk records PINs typed for the contact reader | A6 | I | The kiosk runs C7 before it asks for the PIN, so a forged or revoked card never reaches the PIN prompt (SEC-74). The PIN is still typed on the PC keyboard, travels in clear to the reader (card-spec §8) and passes through a Java `String` that cannot be wiped (SEC-77). The kiosk does not run locked down | Open: run the kiosk under the operating system's kiosk mode; consider a PIN-pad reader |
| T45 | Use the session a member left open at the kiosk | A9 | S, I | The session ends when the card is removed or after 60 s idle; the screen is wiped and the token revoked; paying asks for a confirmation (SEC-76). Tokens live in memory only (SEC-73), and the server checks every payment (SEC-41). The ending is client behaviour, and its UI tests are skipped on a headless JRE | Partial |

### Self-checkout, tags and gate

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T19 | Borrow the same copy twice, or race the loan limit | A2 | T | Policy check and write in one transaction with row locks, the reservation row included; unique index on the open loan (SEC-22). A retried tap with the same `Idempotency-Key` borrows once, and parallel tests cover borrow, renew, return and reserve (SEC-95) | Mitigated |
| T20 | Borrow by sending a tag UID the attacker is not holding (the UID is not proof of presence) | A2 | T, D | The loan lands on the attacker's own account, up to the loan limit (5), and blocks the copy for others. Unpaid fines stop new loans; every loan is audited with the device ID (SEC-22, SEC-26). `POST /api/loans` falls only under the general limit of 120 requests a minute per caller (SEC-89) | Partial: add a per-member limit on loans, and have the desk flag loans that were never seen physically |
| T21 | Copy a borrowed copy's tag UID onto another book to pass the gate | A2 | S | The gate only asks the server whether the UID is on loan (SEC-25). Physical tag swaps are out of reach of software; the desk compares barcode and tag at check-in | Accepted (gate is simulated) |
| T22 | Rewrite a tag's memory, AFI or EAS bit | A2, A4 | T | The app never writes tags and holds no tag password (SEC-60); the gate does not trust anything stored on the tag, only the server's answer | Mitigated by design |
| T23 | Steal the gate key | A1 | S, I | Read from the environment, compared in constant time; a leaked key only answers yes/no for a UID, with no member data (SEC-25) | Mitigated |

### Wallet

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T40 | Create money with a cloned or rolled-back card | A2, A8 | T | The card holds no money. The balance and the ledger live on the server only (SEC-35) | Mitigated by design |
| T41 | Get a top-up credited that was never paid | A1, A2 | S, T | The simulated bank confirmation exists only under the Spring profile `dev` (SEC-42). Orders are 10.000 to 2.000.000 VND, expire after 10 minutes, credit once however often they are confirmed, and someone else's order answers 404 (SEC-39). No test shows the route is absent outside `dev`. The public demo server runs the `dev` profile, so the route is live there (SEC-104) | Partial: a real deployment needs a gateway callback signed with HMAC, with amount, order and idempotency checks (SEC-78) |
| T42 | Spend the same balance twice with parallel requests | A2 | T | The member row is locked for every debit; the balance cannot go negative (application check and database `CHECK`); every change writes one ledger row (SEC-36, SEC-37, SEC-38) | Partial: no parallel-payment race test (SEC-37) |
| T43 | Change the ledger or the balance in the database | A6 | T, R | `CHECK` constraints and an append-only trigger on `wallet_tx` (SEC-38); every wallet action audited (SEC-26). TRUNCATE, a dropped trigger or a superuser bypass the trigger, and "the ledger sums to the balance" holds by construction only, not by a constraint | Partial |
| T44 | A librarian records a cash top-up that was never paid | A6 | T, E, R | Staff only, a cap per request, audited with the staff ID (SEC-43) | Partial: add a daily cap, a till reconciliation, or review by a second person |
| T54 | One lost book charged twice or refunded twice (two desks, a repeated "found") | A6 | T | Staff only; row locks in the order of a return; one fine per loan and kind, one `CHARGE_REFUND` per fine, both unique indexes (SEC-133, SEC-134) | Mitigated |
| T55 | A librarian closes a loan as lost or damaged without cause, or waives the charge | A6 | T, R | Staff only, audited `TICKET_RESOLVE` with the outcome, the member is mailed the decision and the amounts (SEC-133) | Partial: one librarian decides, no second approver |

### Data and privacy

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T24 | Read or change another member's loans or reservations (IDOR) | A2 | I, T | Ownership check on every object; someone else's object answers 404; random UUIDs (SEC-12) | Mitigated |
| T25 | SQL injection, oversized bodies | A1 | T, D | JPA bind parameters, Bean Validation, page-size cap, request-size filter; uniform `problem+json` errors (SEC-29, SEC-30) | Mitigated |
| T26 | Expose reading history | A2, A3 | I | Reading history needs a password login from the last 15 minutes (SEC-13, SEC-87); the member can turn history off; returned loans lose the member link after the retention period, and the audit rows of those loans lose who and where (SEC-27, SEC-94); nothing personal in logs | Mitigated |
| T27 | Read identity data from a database dump | A7 | I | CCCD number, date of birth and phone are stored in clear | Open (README known limit): column encryption with a key outside the database (SEC-79) |
| T28 | Read reading history from a dump within the retention period | A7 | I | Retention unlinking limits how far back loans and audit rows go (SEC-27, SEC-94); nothing else | Partial |
| T29 | Change or delete audit entries | A6 | T, R | A database trigger rejects every delete and every update, except clearing actor, IP and device on loan rows, which history-off, erasure and retention need (SEC-26, SEC-94). The same exception lets anyone with the application's database role strip who did a loan, and a database superuser can drop the trigger | Partial: ship the log off the host if it must survive a database admin |
| T38 | Abuse erasure: erase someone else's account, or one's own to walk away from a book, a fine or a balance | A2, A3 | T, R | Erasure needs the password and a password login from the last 15 minutes (SEC-87). It is refused while a book is out, a fine is unpaid, or the wallet has a balance or any transaction (SEC-93), and it is audited | Mitigated |
| T39 | Take a full copy of the member's data from an unlocked phone | A3 | I | The export needs a password login from the last 15 minutes (SEC-87) and is audited (SEC-92). Once saved through the system file picker, the file is wherever the member put it, outside the app's protection | Accepted: the right of access means handing the data over |
| T56 | Reservation lists, loan reports or a found copy show what a member read after history was turned off | A3, A6 | I | Closed reservations deleted with history off and by retention, a card tap sees only open ones; report audit rows lose actor, IP and device; a found copy leads to no member once the loan is unlinked (SEC-134, SEC-135) | Mitigated |

### Staff and keys

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T30 | A librarian swaps in their own card key to log in as a member | A6 | S, E | A card's public key is write-once (`KEY_ALREADY_REGISTERED`, SEC-16); every card action is audited (SEC-26) | Mitigated |
| T31 | A librarian issues a new card for an existing member and uses it | A6 | S | Issuing revokes the member's other cards, so the member notices at their next card login; audited with the staff ID (SEC-17, SEC-26) | Partial: add admin review of card issues, or a notice to the member |
| T32 | `K_master` leaks and every card's admin key can be derived | A6, A7 | S, E | Only in the server environment, never in the repo; the server refuses to start without it (SEC-18, SEC-33) | Partial: no rotation procedure and no hardware key store yet; write the key management note |
| T33 | The JWT signing key leaks and any session can be minted | A6, A7 | S, E | Environment only, never in the repo (SEC-33). One shared HS256 key, no rotation (SEC-06) | Partial: same key management note, with rotation |
| T34 | Secrets or personal details committed to the public repo | all | I | `.env`, `*.p12`, `*.jks`, `*.keystore`, `server/dev-tls/` and `local.properties` are ignored. A dev LAN IP and a test phone serial were committed to `main` history and replaced with placeholders in `7af5bfa`; they stay in history | Mitigated for secrets; minor disclosure Accepted |
| T46 | A librarian suspends a member or ends their sessions without reason | A6 | D | Staff only, audited as `MEMBER_STATUS` (SEC-91) | Partial: no admin review; admin functions are planned (SEC-81) |
| T47 | A compromised library, Gradle plugin or workflow action | A10 | T, E | Versions pinned in the Gradle version catalogs and wrappers; Dependabot opens weekly update pull requests, and CI runs the tests with dependency review (SEC-99). Workflow actions are pinned by tag, not by commit SHA; there is no Gradle dependency verification file. CI and Dependabot run since 2026-12-15, but dependency review needs the repository's dependency graph setting, which is off | Partial |
| T48 | Take over the demo VPS through SSH or an exposed service | A1 | S, E | Key-only SSH, root password replaced after it was shared during setup, firewall open on 22/80/443 only, server and database not published (SEC-100) | Partial: root may still log in with a key; automatic security updates not checked |
| T49 | The CI deploy key leaks and is used to replace the running server | A10 | T, E | The key lives only in GitHub Actions secrets and logs in as `deploy`, not root (SEC-102) | Partial: `deploy` is in the `docker` group, which is root-equivalent; restrict it with a forced command |

### Availability

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T35 | Flood the public catalog | A1 | D | Page-size cap only. Signed-in callers are limited (SEC-89); the public endpoints are not | Partial: rate-limit them per IP, or put the server behind a proxy that does |
| T50 | Losing the VPS loses the data or the keys that decrypt it | all | D | Nightly database dumps, 14 days kept (SEC-103); the owner keeps an encrypted copy of the server secrets off the VPS | Partial: the dumps sit on the same VPS, with no off-site copy and no rehearsed restore |
| T36 | Lost card keeps working | A3 | S | Marking a card lost or revoked ends every session started from it (SEC-15), and the member can end sessions themself (SEC-85). The desktop app shows each card's status but has no action to mark a card lost or revoked, nor one to suspend a member (SEC-91 is API only) | Partial (API ready, desktop action missing) |

## 5. Summary

| Status | Count | Threats |
|---|---|---|
| Mitigated | 25 | T1, T2, T5, T6, T8, T9, T10, T11, T12, T16, T19, T22, T23, T24, T25, T26, T30, T34, T37, T38, T40, T51, T52, T54, T56 |
| Partial | 24 | T4, T7, T13, T15, T20, T28, T29, T31, T32, T33, T35, T36, T41, T42, T43, T44, T45, T46, T47, T48, T49, T50, T53, T55 |
| Open | 3 | T3, T18, T27 |
| Accepted | 4 | T14, T17, T21, T39 |

56 threats. The counts describe where things stand; they are not a score, and one Open row can matter more than several Partial ones.

Changes since draft 1: T5 Partial → Mitigated (SEC-84, SEC-88), T19 and T26 stay Mitigated with stronger evidence (SEC-95, SEC-87, SEC-94), T1, T4, T7 and T9 gained mechanisms but kept their status, T29 now names the scrub exception, and T37–T47 are new (sessions, data rights, wallet, kiosk, staff suspend, supply chain).

Changes in draft 3 (demo deployment): T9 Partial → Mitigated (pinned releases, SEC-65, SEC-82); T4, T41 and T47 updated; T48–T50 are new (host takeover, deploy key, losing the VPS).

## 6. What to do next, in order

1. **Desktop staff actions (T36, T46):** a button to mark a card lost or revoked, and one to suspend or reactivate a member, in the librarian app. The server API exists, so this is desktop work only.
2. **Wallet before real money (T41, T42, T44):** a parallel-payment race test, a daily cap or second-person review for cash top-ups, and a signed gateway callback to replace the dev-only route (SEC-78).
3. **Loan abuse (T20):** a per-member limit on `POST /api/loans`, below the general 120 a minute.
4. **Identity data at rest (T27, T28):** encrypt the CCCD number, date of birth and phone columns with a key kept outside the database (SEC-79).
5. **Key management note (T32, T33):** where `K_master`, the JWT key and the gate key live, who can read them, and how each is rotated (a JWT key rotation with a short overlap; `K_master` rotation needs every card's admin key reissued at the desk).
6. **Kiosk lockdown (T18, T45):** run the kiosk under the operating system's kiosk mode, consider a PIN-pad reader, and run the desktop UI tests on a machine with a display.
7. **Real card (T13, T15):** build the CAP file and rerun the card tests on the J3R180/J3H145 once it arrives (SEC-80).
8. **Supply chain (T47):** turn on the repository's dependency graph so dependency review works, pin workflow actions by commit SHA, and add Gradle dependency verification. CI and Dependabot have run since 2026-12-15.
9. **Known limits (T3, T4):** a lockout that does not let a stranger lock out a victim (for example a per-IP counter plus a CAPTCHA-free delay), and a shared rate limiter if the server ever runs on more than one node.
10. ~~**Release (T9):** configure `shelftap.apiPins` with a primary and a backup pin when a production server exists (SEC-82).~~ Done 2026-12-15.
11. **Deployment (T48–T50, T41):** an off-site copy of the nightly dump and one rehearsed restore; a forced command for the CI deploy key instead of the `docker` group; switch the public server off the `dev` profile before any real member uses it (SEC-104).

## 7. Keeping this file current

- When a function is added to the README table, add its threats here in the same change.
- When a mitigation lands, change the row's status, name its `SEC-nn` id, and name the commit in the change log of that branch.
- Review the whole file before each release and after any security finding.
