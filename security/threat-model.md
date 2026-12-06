# ShelfTap threat model

Draft 1, 2026-11-28. Covers the server, the Android member app, the library card applet and the book tags as they are on `main`. The desktop app is not built yet; its threats are listed so its design starts from them.

Sources: `SPEC.md` (§1 actors, §2 parts, §7 privacy and security constraints), `smart-card/card-spec.md`, `server/API.md`, and the mechanism table in [`README.md`](README.md). Where a mitigation is already in code, this file names it and points to the README for the files; it does not repeat them.

## 1. System and trust boundaries

```
 Library card (Java Card) ─[B1 contact APDU]─ Desktop app (desk, kiosk) ─[B4 HTTPS]─┐
        └───────────────[B2 NFC, C7 only]──── Android member app ─────[B3 HTTPS]────┤
 Book tag (ISO 15693) ──[B5 NFC, UID read]──── Android member app                     ├── Server ─[B7]─ PostgreSQL
 Simulated gate ──────────────────────────────────────────────────────[B6 gate key]──┘
```

| Boundary | What crosses it | Trust rule |
|---|---|---|
| B1 card ↔ desk PC | PIN, profile, photo, admin commands | The card trusts nothing it cannot check (PIN, admin challenge). The PIN travels in clear over the contact reader (card-spec §8). |
| B2 card ↔ phone (NFC) | Card ID, nonce, RSA signature | Only AUTHENTICATE (C7) and SELECT work over contactless; the applet refuses PIN and profile commands there (`6986`). |
| B3 phone ↔ server | Credentials, tokens, loan requests, personal data | The server trusts no client decision. The phone is untrusted even when its integrity checks pass. |
| B4 desk PC ↔ server | Staff credentials, member registration, card issue | Staff roles are checked on the server; staff are trusted with care, not blindly (§4 T11–T12). |
| B5 book tag ↔ phone | Tag UID only | The UID is public and copyable. It identifies a copy; it does not prove the copy is present. |
| B6 gate ↔ server | Tag UID, yes/no | Device key in a header; the answer carries no member data. |
| B7 server ↔ database | Everything | Same host or private network; a database dump is treated as a separate attacker (A7). |

**The core rule** (`SPEC.md` §2): the server is the only thing that decides. Loans are never stored on the card or decided on the phone, and the member app never holds a tag password.

## 2. Assets

| Asset | Why it matters |
|---|---|
| Member account and session | Lets someone borrow, reserve and see personal data as the member |
| Reading history | Sensitive personal data under Decree 13/2023 |
| Member identity data: CCCD number, date of birth, phone, photo | Personal data; on the server and, encrypted, on the card |
| Card private key and data key (DK) | Card login and the card's encrypted profile |
| Server secrets: JWT signing key, `K_master`, gate key, DB password | `K_master` derives every card's admin key; the JWT key mints any session |
| Loan records | Who has which book; fines follow from them |
| Audit log | Evidence for disputes and incident review |
| Service availability | Self-checkout and the catalog for every member |

## 3. Attackers

| ID | Attacker | Can |
|---|---|---|
| A1 | Anyone on the internet | Call public endpoints, try credentials, flood requests |
| A2 | A dishonest member | Own account, card and phone (rooted, patched APK, custom HTTP client) |
| A3 | Someone holding a stolen phone or card | Physical possession, maybe an unlocked phone |
| A4 | Someone close by with an NFC reader | Read or relay a card or tag within a few centimetres |
| A5 | Network attacker | Same Wi-Fi, rogue access point, TLS interception |
| A6 | A dishonest librarian, or malware on the desk PC | Staff API access, sees PINs typed on the desk |
| A7 | Someone with a database dump or backup | Read every table offline |
| A8 | Someone with a lab-dumped chip | Raw card memory |

Out of scope: an attacker in full control of the server host, side-channel and fault attacks on the chip beyond what the vendor's certification covers, and real gate hardware (`SPEC.md` §8).

## 4. Threats

STRIDE letters: **S**poofing, **T**ampering, **R**epudiation, **I**nformation disclosure, **D**enial of service, **E**levation of privilege.

Status: **Mitigated** (in code, tested or reviewed), **Partial** (in code, with a gap named), **Open** (not handled yet), **Accepted** (known and left as is, with the reason).

### Accounts and sessions

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T1 | Guess passwords, credential stuffing | A1 | S | Argon2id; lockout for 15 min after 5 failures; per-IP rate limit on every credential endpoint (`429` + `Retry-After`) | Mitigated |
| T2 | Find which emails have accounts | A1 | I | Same error for an unknown email and a wrong password | Mitigated |
| T3 | Lock a victim out on purpose | A1 | D | Per-IP limit slows it; lockout keys on the login name, so a victim can still be locked out for 15 min | Open (README known limit) |
| T4 | The rate limiter is bypassed across nodes or behind a shared NAT | A1 | D, S | In-memory limiter keyed on the socket address, one node | Partial (README known limit) |
| T5 | Use a stolen access token | A3, A5 | S | 15-minute JWT, memory only, never written to disk or logs. It stays valid up to 15 min after a block or password change | Partial (README known limit) |
| T6 | Steal the refresh token from the phone | A3, A2 | S, I | Stored as SHA-256 on the server; on the phone encrypted with a non-exportable Keystore key (StrongBox when present); backups and device transfer off; bound to the device ID; rotated on every use; reuse revokes the whole family | Mitigated |
| T7 | Use an unlocked stolen phone | A3 | S, I | Inactivity logout; optional biometric lock on the Keystore key; `FLAG_SECURE` on the app window. The biometric lock has not been run on a phone with an enrolled fingerprint | Partial |
| T8 | Skip the first password change | A2 | E | Server answers 403 to everything but `/api/me`, the password change and logout while `mustChangePassword` is set | Mitigated |

### Transport and app

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T9 | Intercept or change traffic | A5 | T, I | HTTPS only (TLS 1.2/1.3), cleartext off in the app; release builds pin the server key. No production server exists, so no pins are configured yet; a release build without pins is unpinned (Gradle warns) | Partial |
| T10 | Patch the APK or run it rooted to skip client checks | A2 | T, E | Every decision is on the server. Root, emulator, debugger and signature checks are only reported (`X-Device-Integrity`) and logged; R8 and log stripping raise the cost of reading the app | Mitigated (client checks are advisory by design) |
| T11 | Capture screens or trick taps with an overlay | A2, A3 | I, T | `FLAG_SECURE`, touches filtered when obscured | Mitigated |
| T12 | Read data from another app on the phone | A2 | I | Only the launcher activity is exported; NFC is read only in the foreground; nothing personal is logged | Mitigated |

### Library card

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T13 | Clone a card or replay a login | A4, A2 | S | RSA-2048 key generated on the chip and never exported; 32-byte nonce, single use, 60 s, bound to the card ID; blocked, lost and revoked cards rejected. Tested on jCardSim only; no CAP file for a real card yet | Partial (simulator only) |
| T14 | Relay a card in someone's pocket to the attacker's phone within the 60 s window | A4 | S | Needs the victim's card within a few cm. The session is `amr=card` (possession only): it cannot read reading history or change privacy (`STEP_UP_REQUIRED`), but it can borrow and reserve | Accepted. NFC has no distance bounding; the member can revoke a lost card |
| T15 | Skim personal data from the card over NFC | A4 | I | Applet refuses PIN, profile and photo commands over contactless (`6986`); the profile is AES-encrypted under DK | Partial (simulator only) |
| T16 | Guess the PIN on the card | A3 | S | `OwnerPIN` with 3 tries, persistent and decremented before the compare; blocked cards need an admin reset | Mitigated |
| T17 | Brute-force the 6-digit PIN key from a dumped chip | A8 | I | Rests on the chip's tamper resistance (`SPEC.md` §7) | Accepted |
| T18 | Malware on the desk PC records PINs typed for the contact reader | A6 | I | No secure channel to the card (card-spec §8). Desktop not built | Open: run the desk as a locked-down kiosk; consider a PIN-pad reader |

### Self-checkout, tags and gate

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T19 | Borrow the same copy twice, or race the loan limit | A2 | T | Policy check and write in one transaction with a row lock; unique index on the open loan | Mitigated |
| T20 | Borrow by sending a tag UID the attacker is not holding (the UID is not proof of presence) | A2 | T, D | The loan lands on the attacker's own account, up to the loan limit (5), and blocks the copy for others. Unpaid fines stop new loans; every loan is audited with device ID and integrity flags. `POST /api/loans` is not rate limited | Partial: add a per-member rate limit on loans, and have the desk flag loans that were never seen physically |
| T21 | Copy a borrowed copy's tag UID onto another book to pass the gate | A2 | S | The gate only asks the server whether the UID is on loan. Physical tag swaps are out of reach of software; the desk compares barcode and tag at check-in | Accepted (gate is simulated) |
| T22 | Rewrite a tag's memory, AFI or EAS bit | A2, A4 | T | The app never writes tags and holds no tag password; the gate does not trust anything stored on the tag, only the server's answer | Mitigated by design |
| T23 | Steal the gate key | A1 | S, I | Read from the environment, compared in constant time; a leaked key only answers yes/no for a UID, with no member data | Mitigated |

### Data and privacy

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T24 | Read or change another member's loans or reservations (IDOR) | A2 | I, T | Ownership check on every object; someone else's object answers 404; random UUIDs | Mitigated |
| T25 | SQL injection, oversized bodies | A1 | T, D | JPA bind parameters, Bean Validation, page-size cap, request-size filter; uniform `problem+json` errors | Mitigated |
| T26 | Expose reading history | A2, A3 | I | Card sessions need a password step-up; the member can turn history off; returned loans lose the member link after the retention period; nothing personal in logs | Mitigated |
| T27 | Read identity data from a database dump | A7 | I | CCCD number, date of birth and phone are stored in clear | Open (README known limit): column encryption with a key outside the database |
| T28 | Read reading history from a dump within the retention period | A7 | I | Retention unlinking limits how far back it goes; nothing else | Partial |
| T29 | Change or delete audit entries | A6 | T, R | Append-only: a database trigger rejects every update and delete on `audit_log`. A database superuser can still drop the trigger | Partial: ship the log off the host if it must survive a database admin |

### Staff and keys

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T30 | A librarian swaps in their own card key to log in as a member | A6 | S, E | A card's public key is write-once (`KEY_ALREADY_REGISTERED`); every card action is audited | Mitigated |
| T31 | A librarian issues a new card for an existing member and uses it | A6 | S | Issuing revokes the member's other cards, so the member notices at their next card login; audited with the staff ID | Partial: add admin review of card issues, or a notice to the member |
| T32 | `K_master` leaks and every card's admin key can be derived | A6, A7 | S, E | Only in the server environment, never in the repo; the server refuses to start without it | Partial: no rotation procedure and no hardware key store yet; write the key management note |
| T33 | The JWT signing key leaks and any session can be minted | A6, A7 | S, E | Environment only, never in the repo | Partial: same key management note, with rotation |
| T34 | Secrets or personal details committed to the public repo | all | I | `.env`, `*.p12`, `*.jks`, `*.keystore`, `server/dev-tls/` and `local.properties` are ignored. A dev LAN IP and a test phone serial were committed to `main` history and replaced with placeholders in `7af5bfa`; they stay in history | Mitigated for secrets; minor disclosure Accepted |

### Availability

| ID | Threat | By | STRIDE | Mitigation | Status |
|---|---|---|---|---|---|
| T35 | Flood the public catalog | A1 | D | Page-size cap only; the public endpoints are not rate limited | Partial: rate-limit them, or put the server behind a proxy that does |
| T36 | Lost card keeps working | A3 | S | Revoking a card on the server ends every session started from it. The staff UI that does it is part of the desktop app, which is not built | Partial (API ready, UI missing) |

## 5. Summary

| Status | Count | Threats |
|---|---|---|
| Mitigated | 16 | T1, T2, T6, T8, T10, T11, T12, T16, T19, T22, T23, T24, T25, T26, T30, T34 |
| Partial | 14 | T4, T5, T7, T9, T13, T15, T20, T28, T29, T31, T32, T33, T35, T36 |
| Open | 3 | T3, T18, T27 |
| Accepted | 3 | T14, T17, T21 |

36 threats. The counts describe where things stand; they are not a score, and one Open row can matter more than several Partial ones.

## 6. What to do next, in order

1. **Loan abuse (T20):** a per-member rate limit on `POST /api/loans`. Small change on the server, closes the cheapest abuse path.
2. **Identity data at rest (T27, T28):** encrypt the CCCD number, date of birth and phone columns with a key kept outside the database.
3. **Key management note (T32, T33):** where `K_master`, the JWT key and the gate key live, who can read them, and how each is rotated (a JWT key rotation with a short overlap; `K_master` rotation needs every card's admin key reissued at the desk).
4. **Desktop app design (T18, T31, T36):** kiosk lockdown, card revoke in the staff UI, admin review of card issues.
5. **Real card (T13, T15):** build the CAP file and rerun the card tests on the J3R180/J3H145 once it arrives.
6. **Known limits (T3, T4, T5):** a lockout that does not let a stranger lock out a victim (for example a per-IP counter plus a CAPTCHA-free delay), a shared rate limiter if the server ever runs on more than one node, and an access-token deny list or a shorter lifetime if 15 minutes is too long.
7. **Release (T9):** configure `shelftap.apiPins` with a primary and a backup pin when a production server exists.

## 7. Keeping this file current

- When a function is added to the README table, add its threats here in the same change.
- When a mitigation lands, change the row's status and name the commit in the change log of that branch.
- Review the whole file before each release and after any security finding.
