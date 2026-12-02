# ShelfTap server API (v1, frozen 2026-11-16)

This is the wire contract between `server/` and its clients (`android/` now, `desktop/` later). Change it here first, then on both sides.

## Conventions

- HTTPS only. Dev: `https://localhost:8443`, from the Android emulator `https://10.0.2.2:8443`. No plain HTTP listener.
- JSON in and out, UTF-8. Field names are camelCase, exactly as written here.
- IDs are UUID strings (`titleId`, `loanId`, ...). Exceptions: `cardId` is 16 uppercase hex chars (8 bytes, `smart-card/card-spec.md`), and `tagId` is 16 uppercase hex chars, the bytes of Android `Tag.getId()` for an `NfcV` tag in the order Android returns them, without reversing them.
- Binary fields (`nonce`, `signature`, `modulus`, `exponent`, `adminKey`) are standard Base64 with padding.
- Time: an instant is ISO-8601 UTC (`2026-11-16T10:00:00Z`), a date is `yyyy-MM-dd`. Money is `amountVnd`, an integer.
- Auth: `Authorization: Bearer <accessToken>`. Access tokens are JWTs (header `typ: at+jwt`, claim `aud: "shelftap-api"`, RFC 9068) that live 15 minutes. A token with another `typ` or `aud` is refused as `TOKEN_INVALID`. An authenticated caller may send 120 requests a minute (`shelftap.rate-limit.user-max-requests`); beyond that the answer is 429 `RATE_LIMITED` with `Retry-After`. Refresh tokens are opaque, single use and rotated on every refresh. A refresh token lives 30 days from its issue, and a session (the chain of rotated tokens from one login) ends at most 90 days after that login (`shelftap.jwt.refresh-absolute-ttl`): after that `POST /api/auth/refresh` answers 401 `TOKEN_INVALID` and the user signs in again.
- Optional header `X-Device-Integrity: root,emulator,debugger,tampered` (comma list, any subset, or `ok`). The client sends it on login and refresh. The server records it in the audit log and never blocks on it.
- Errors are `application/problem+json`: `{ "type", "title", "status", "detail", "code" }`. Clients branch on `code`, never on `detail`. The server never returns stack traces or SQL.

### Error codes

| code | status | when |
|---|---|---|
| `VALIDATION_FAILED` | 400 | a body or param fails validation |
| `PASSWORD_TOO_WEAK` | 400 | the new password is on the list of common passwords, is a trivial pattern, or contains the member's name, email name or "shelftap" |
| `INVALID_CREDENTIALS` | 401 | wrong email or password (same answer for an unknown email) |
| `ACCOUNT_LOCKED` | 423 | too many failed logins, temporary |
| `TOKEN_INVALID` | 401 | access or refresh token missing, expired, malformed |
| `TOKEN_REUSED` | 401 | a rotated refresh token was used again; the whole token family is revoked |
| `PASSWORD_CHANGE_REQUIRED` | 403 | the account must change its password first |
| `STEP_UP_REQUIRED` | 403 | the session came from a card login (`amr=card`) and this endpoint needs a password login |
| `KEY_ALREADY_REGISTERED` | 409 | the card already has a different public key (keys are write-once) |
| `FORBIDDEN` | 403 | wrong role, or not the owner of the resource |
| `NOT_FOUND` | 404 | unknown id (also for resources owned by someone else) |
| `CARD_NOT_ACTIVE` | 403 | card is blocked, lost or revoked |
| `CARD_AUTH_FAILED` | 401 | signature does not verify |
| `CHALLENGE_EXPIRED` | 401 | nonce unknown, used or older than 60 s |
| `COPY_NOT_AVAILABLE` | 409 | copy on loan to someone else, or not lendable |
| `ALREADY_BORROWED_BY_YOU` | 409 | the copy is already on loan to this member (a second tap, a second device, a retried request); the app shows it among the member's loans |
| `LOAN_LIMIT_REACHED` | 409 | member has the maximum number of loans |
| `UNPAID_FINE` | 409 | member owes a fine |
| `RENEWAL_NOT_ALLOWED` | 409 | renewal used, overdue, or title reserved by someone else |
| `RESERVED_BY_OTHER` | 409 | copy is held for another member's reservation |
| `ALREADY_RESERVED` | 409 | member already has an open reservation or loan for this title |
| `ACCOUNT_HAS_OPEN_ITEMS` | 409 | the account cannot be erased while a book is out or a fine is unpaid |
| `RATE_LIMITED` | 429 | too many requests; `Retry-After` header set |

## Shapes

```
TokenPair       { accessToken, accessExpiresIn (seconds), refreshToken, mustChangePassword (bool) }
Me              { memberId, fullName, email, memberType, status, historyEnabled (bool), mustChangePassword (bool) }
TitleSummary    { titleId, isbn, title, authors [string], subjects [string], coverUrl (string|null), copiesAvailable (int) }
TitleDetail     TitleSummary + { copiesTotal (int) }
Page<T>         { items [T], page (int, 0-based), size (int), total (long) }
Loan            { loanId, copyId, titleId, title, barcode, outAt, dueAt, returnedAt (null while out), renewals (int), renewable (bool) }
HistoryItem     { titleId, title, outAt, returnedAt }
Reservation     { reservationId, titleId, title, placedAt, readyAt (null), status: WAITING | READY | FULFILLED | CANCELLED | EXPIRED }
Fine            { fineId, loanId, amountVnd, paidAt (null while unpaid) }
SessionItem     { sessionId, deviceName (string|null), method: PWD | CARD, createdAt (the login), lastUsedAt (the last token refresh), current (bool: the session of this access token) }
MemberSummary   { memberId, fullName, email, memberType, status, cccdMasked }
MemberDetail    { memberId, fullName, email, dateOfBirth (date), cccd, phone, memberType, status, mustChangePassword (bool), createdAt, cards [MemberCard] }
MemberCard      { cardId, status, issuedAt, keyRegistered (bool) }
```

Staff views of a member carry no password hash, no reading history and no loans. `MemberSummary` is what a search list shows, so its national ID is masked: `cccdMasked` is the last 4 digits behind 8 `*` (`********1234`). `MemberDetail` returns the full `cccd`, date of birth and phone because the desk writes exactly these into the card profile (`smart-card/card-spec.md` §6) and compares the card with the record. Every detail read is written to the audit log (`MEMBER_VIEW`), so access to the full record is traceable (Decree 13/2023). `cards` lists every card ever issued to the member, newest first.

`memberType`: `STUDENT | STAFF | PUBLIC`. Member `status`: `ACTIVE | SUSPENDED`. Card status: `ACTIVE | BLOCKED | LOST | REVOKED`.

## Endpoints

### Auth (public)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/auth/login` | `{ email, password, deviceId, deviceName? }` | 200 `TokenPair` |
| `POST /api/auth/refresh` | `{ refreshToken, deviceId }` | 200 `TokenPair`; 401 `TOKEN_INVALID` and the whole family is revoked when the member is `SUSPENDED` (or the card of a card session is no longer `ACTIVE`, or the staff account is inactive) |
| `POST /api/auth/logout` | `{ refreshToken }` | 204; revokes only the presented token's family, other sessions of the member stay valid |

`deviceId` is a UUID the app generates once per install. A refresh token is bound to the `deviceId` it was issued to. `deviceName` is optional (at most 60 characters, for example the phone model); the server strips control characters and shows it in the session list. It is a label, never used to decide anything.

### Card login (public, C7, `smart-card/card-spec.md` §8)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/cards/{cardId}/challenge` | – | 200 `{ nonce }` (32 random bytes, single use, 60 s) |
| `POST /api/cards/{cardId}/auth` | `{ nonce, signature, deviceId, deviceName? }` | 200 `TokenPair` for the card's member |

The server verifies `signature` with `SHA256withRSA` over `cardId (8 raw bytes) ‖ nonce (32 bytes)` against the public key registered for `cardId`, and requires card status `ACTIVE`. A card login proves possession of the card only (no PIN over NFC), so its access token carries `amr: ["card"]`; password logins carry `amr: ["pwd"]`.

A member has at most 5 signed-in sessions (`shelftap.auth.max-sessions`). A login that would make a sixth ends the one that was used least recently, so a forgotten device cannot pile up; that device's next request answers 401 `TOKEN_INVALID`.

Every authenticated request is checked against the session of its access token: once a session is revoked (logout, session list, password change, card block, reuse of a rotated token) its access token answers 401 `TOKEN_INVALID` immediately, not after the 15 minutes the token would otherwise live.

### Catalog (public)

| Method, path | 2xx |
|---|---|
| `GET /api/titles?q=&page=0&size=20` | 200 `Page<TitleSummary>`; `q` matches title, author, ISBN, subject; `size` max 50 |
| `GET /api/titles/{titleId}` | 200 `TitleDetail` |

### Member (role `MEMBER`)

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/me` | – | 200 `Me` |
| `POST /api/me/password` | `{ currentPassword, newPassword }` | 204; revokes every other refresh token of the member. `newPassword` has 15 to 128 characters (NIST SP 800-63B-4: a password that is the only factor), no composition rules and no periodic change; 400 `VALIDATION_FAILED` when too short, 400 `PASSWORD_TOO_WEAK` when rejected by the blocklist |
| `GET /api/me/sessions` | – | 200 `[SessionItem]`: the member's signed-in sessions (one per login), newest use first; any member session may list |
| `DELETE /api/me/sessions/{sessionId}` | – | 204; ends that session (its refresh token family is revoked and its access token is refused at once). 404 `NOT_FOUND` for an unknown id and for another member's id. Needs a password login: 403 `STEP_UP_REQUIRED` on a card session |
| `DELETE /api/me/sessions` | – | 204; ends every session of the member except the current one. Needs a password login |
| `GET /api/me/export` | – | 200 `{ exportedAt, member { memberId, fullName, email, dateOfBirth, phone, cccd, memberType, status, historyEnabled, createdAt }, currentLoans [Loan], history [HistoryItem] (empty when history is off), reservations [Reservation], fines [Fine], sessions [SessionItem], cards [{ cardId, status, issuedAt }] }`: everything the server keeps about the member (Law 91/2025/QH15, right of access). Needs a fresh password login |
| `POST /api/me/erasure` | `{ password }` | 204; erases the account (right to erasure). 401 `INVALID_CREDENTIALS` for a wrong password (counted by the lockout), 409 `ACCOUNT_HAS_OPEN_ITEMS` while a book is out or a fine is unpaid. Needs a fresh password login. Returned loans lose their member link, reservations (a held copy passes on) and fines are deleted, cards are removed, every session ends, and the audit rows of the member's reading lose their actor; the other audit rows keep an actor id (no longer linked to anyone) until the audit retention period clears it |
| `PUT /api/me/privacy` | `{ historyEnabled }` | 200 `Me`; when turned off, returned loans lose their member link, the audit rows `LOAN_OUT`, `LOAN_RENEW`, `LOAN_RETURN` of those loans lose their actor, IP and device, and so do the member's `LOAN_OUT` (including refused attempts), `LOAN_RENEW`, `RESERVE` and `RESERVE_CANCEL` rows (the event itself stays). Every audit row also loses actor, IP, device and a member id target after `shelftap.privacy.audit-retention` (default 365 days, at least 30) |
| `GET /api/me/loans` | – | 200 `[Loan]` (current loans) |
| `GET /api/me/history` | – | 200 `[HistoryItem]` (empty when history is off) |
| `GET /api/me/reservations` | – | 200 `[Reservation]` |
| `GET /api/me/fines` | – | 200 `[Fine]` |
| `POST /api/loans` | `{ tagId }`, optional header `Idempotency-Key` (1 to 64 of `A-Z a-z 0-9 _ -`, one per tap) | 201 `Loan` (self-checkout; the server decides). A retry with the same key and tag by the same member within 48 hours returns the original loan again and does nothing else, so a request whose answer was lost can be repeated safely; the same key with another tag is 400 `VALIDATION_FAILED` |
| `POST /api/loans/{loanId}/renew` | – | 200 `Loan` |
| `POST /api/reservations` | `{ titleId }` | 201 `Reservation` |
| `DELETE /api/reservations/{reservationId}` | – | 204 |

While `mustChangePassword` is true, every member endpoint except `GET /api/me`, `POST /api/me/password` and logout answers 403 `PASSWORD_CHANGE_REQUIRED`.

A card-login session proves possession of the card only, so `GET /api/me/history` and `PUT /api/me/privacy` answer 403 `STEP_UP_REQUIRED` when the token has `amr=card`. They also answer it when the password login behind the token is older than 15 minutes (`shelftap.auth.step-up-age`; the token's `auth_time` claim, RFC 9068, is the time of the login and a token refresh keeps it), and so do `DELETE /api/me/sessions/{id}`, `DELETE /api/me/sessions` and the account endpoints that erase or export personal data. Reading history is treated as sensitive personal data (Law 91/2025/QH15, conservative reading). The app then asks for a password login.

### Gate (device key)

| Method, path | Header | 2xx |
|---|---|---|
| `GET /api/gate/{tagId}` | `X-Gate-Key` | 200 `{ tagId, onLoan (bool) }` |

### Staff (role `LIBRARIAN` or `ADMIN`; the desktop app uses these)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/staff/login` | `{ username, password, deviceId }` | 200 `TokenPair` (refresh token bound to `deviceId` like a member's; staff then use the same `POST /api/auth/refresh` and `POST /api/auth/logout` as members) |
| `POST /api/members` | `{ fullName, email, dateOfBirth, cccd, phone, memberType, initialPassword }` | 201 `{ memberId }`; the account starts with `mustChangePassword = true` |
| `PUT /api/members/{memberId}/status` | `{ status: ACTIVE | SUSPENDED }` | 204; suspending ends every session of the member at once (refresh tokens revoked, access tokens refused). A suspended member can still log in (to see fines, and the library desk can talk to them) but cannot borrow, renew or reserve (`FORBIDDEN`). 404 `NOT_FOUND` for an unknown member |
| `GET /api/members/{memberId}/sessions` | – | 200 `[SessionItem]` (`current` is always false); 404 `NOT_FOUND` for an unknown member |
| `DELETE /api/members/{memberId}/sessions` | – | 204; ends every session of the member (a lost phone, a shared device left signed in); the audit log records the staff account. 404 `NOT_FOUND` for an unknown member |
| `POST /api/cards` | `{ memberId }` | 201 `{ cardId, adminKey }` (`adminKey` = first 16 bytes of `HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)`) |
| `PUT /api/cards/{cardId}/public-key` | `{ modulus, exponent }` | 204; write-once: the same key again is 204, a different key is 409 `KEY_ALREADY_REGISTERED` |
| `PUT /api/cards/{cardId}/status` | `{ status }` | 204; leaving `ACTIVE` revokes every refresh token issued from that card's logins |
| `GET /api/members?q=&page=0&size=20` | – | 200 `Page<MemberSummary>`; `q` matches part of the name or email (case-insensitive), or a whole phone number or 12-digit CCCD exactly; empty `q` lists everyone; ordered by name; `size` max 50 (larger is capped), `q` max 100 chars; a negative `page`, `size` below 1 or a longer `q` is 400 `VALIDATION_FAILED` |
| `GET /api/members/{memberId}` | – | 200 `MemberDetail`; 404 `NOT_FOUND` for an unknown id; a `memberId` that is not a UUID is 400 `VALIDATION_FAILED` |
| `POST /api/cards/{cardId}/admin-response` | `{ challenge }` (the 16 bytes C4 GET CHALLENGE returned) | 200 `{ response }` = `AES-128-ECB(K_admin, challenge)`, the data for C4 ADMIN AUTH; for unlocking a blocked card or other admin work on the card. Card must be `ACTIVE` or `BLOCKED`, otherwise 403 `CARD_NOT_ACTIVE`; unknown card 404 `NOT_FOUND`; malformed `cardId` or a challenge that is not 16 bytes 400 `VALIDATION_FAILED` |

Issuing a new card (`POST /api/cards`) revokes the member's other `ACTIVE` and `BLOCKED` cards.

`K_admin` leaves the server once, in the `POST /api/cards` answer, so the desk can write it into the blank card (`smart-card/card-spec.md` §8). After that the server derives it again from `K_master` for each admin response, never stores it and never returns it. Every admin-response request with a well-formed `cardId` and challenge writes an audit row (`CARD_ADMIN_AUTH`, outcome `OK`, `NOT_FOUND` or `CARD_<status>`), denials included. The audit log also records every card issue (`CARD_ISSUE`), every status change (`CARD_STATUS`, including the revocations a new issue causes), every public-key write (`CARD_KEY`) and every member registration and detail read (`MEMBER_REGISTER`, `MEMBER_VIEW`), each with the staff member's id as actor. No endpoint takes or stores a PIN: the PIN lives only on the card (`smart-card/card-spec.md` §3). Check-in (return) exists in the server's loan service, where it accrues fines and moves the next reservation to `READY`. Its HTTP route comes with `desktop/`.

Desk circulation, catalog editing and fines come with `desktop/`.

## Loan policy

Set in server config, defaults from `SPEC.md` §6.2: 14-day loans, at most 5 at once, 1 renewal when nobody has reserved the title, a fine per overdue day per book, no new loan while a fine is unpaid.
