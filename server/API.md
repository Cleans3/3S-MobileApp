# ShelfTap server API (v1, frozen 2026-11-16)

This is the wire contract between `server/` and its clients (`android/` now, `desktop/` later). Change it here first, then on both sides.

## Conventions

- HTTPS only. Dev: `https://localhost:8443`, from the Android emulator `https://10.0.2.2:8443`. No plain HTTP listener.
- JSON in and out, UTF-8. Field names are camelCase, exactly as written here.
- IDs are UUID strings (`titleId`, `loanId`, ...). Exceptions: `cardId` is 16 uppercase hex chars (8 bytes, `smart-card/card-spec.md`), and `tagId` is the bytes of Android `Tag.getId()` for a book tag in the order Android returns them, without reversing them, as uppercase hex: 16 chars for an ISO 15693 (`NfcV`) tag (8-byte UID) or 14 chars for an ISO 14443-A tag such as NTAG213 (7-byte UID). A PC/SC reader's `GET DATA` (`FF CA 00 00 00`) returns the same bytes in the same order.
- Binary fields (`nonce`, `signature`, `modulus`, `exponent`, `adminKey`) are standard Base64 with padding.
- Time: an instant is ISO-8601 UTC (`2026-11-16T10:00:00Z`), a date is `yyyy-MM-dd`. Money is `amountVnd`, an integer.
- Auth: `Authorization: Bearer <accessToken>`. Access tokens are JWTs (header `typ: at+jwt`, claim `aud: "shelftap-api"`, RFC 9068) that live 15 minutes. A token with another `typ` or `aud` is refused as `TOKEN_INVALID`. An authenticated caller may send 120 requests a minute (`shelftap.rate-limit.user-max-requests`); beyond that the answer is 429 `RATE_LIMITED` with `Retry-After`. Refresh tokens are opaque, single use and rotated on every refresh. A refresh token lives 30 days from its issue, and a session (the chain of rotated tokens from one login) ends at most 90 days after that login (`shelftap.jwt.refresh-absolute-ttl`): after that `POST /api/auth/refresh` answers 401 `TOKEN_INVALID` and the user signs in again.
- Staff sessions are shorter: a staff refresh token is good for 12 hours of idleness (`shelftap.auth.staff-refresh-idle`) and a staff session ends at most 24 hours after its login (`shelftap.auth.staff-refresh-absolute`). Staff have no sliding 30/90 days.
- Browser clients (the staff web UI) send `X-ShelfTap-Client: web`: see "Web client (cookie mode)" below. Without that header nothing changes (desktop and Android keep the refresh token in the body).
- Rate limits are per client address and per route group, each with its own bucket, so one busy group cannot starve another: member login, staff login, refresh, card challenge/auth, self-registration (`/api/register/*`) and password recovery (`/api/recovery/*`) (20 a minute each, `shelftap.rate-limit.max-requests`), the gate (300 a minute, `gate-max-requests`) and the public catalog, barcode lookup and title search (120 a minute, `public-max-requests`). Over the limit: 429 `RATE_LIMITED` with `Retry-After`. Failed logins are also counted per account and address: 5 in 15 minutes lock that account for that address (423 `ACCOUNT_LOCKED`), and `shelftap.auth.max-failed-logins-per-account` (default 50) failures from all addresses together lock the account for everyone until the window passes.
- Optional header `X-Device-Id` (the app's `deviceId`, a UUID): the Android app sends it on every request. It is only a client claim, written to the request log for requests without a session (see "Request log"); it decides nothing. A value that is not a UUID is ignored.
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
| `PASSWORD_CHANGE_REQUIRED` | 403 | the account must change its password first (members and staff) |
| `STEP_UP_REQUIRED` | 403 | the session is not strong enough for this endpoint: a card tap without PIN on a money route, a card session on a personal-data route, or a staff action whose password login is older than 5 minutes (`POST /api/staff/reauth`) |
| `KEY_ALREADY_REGISTERED` | 409 | the card already has a different public key (keys are write-once) |
| `FORBIDDEN` | 403 | wrong role, or not the owner of the resource; on a cookie-mode route a missing `X-ShelfTap-Client` header or an `Origin` that is not `shelftap.web-origin` |
| `NOT_FOUND` | 404 | unknown id (also for resources owned by someone else) |
| `CARD_NOT_ACTIVE` | 403 | card is blocked, lost or revoked |
| `CARD_AUTH_FAILED` | 401 | signature does not verify |
| `CCCD_AUTH_FAILED` | 401 | a CCCD login whose chip data does not verify: SOD signature, CSCA chain, data group hashes or the chip's active-authentication signature |
| `CCCD_NOT_REGISTERED` | 403 | a CCCD that verified, but no member with that number whose identity the desk verified |
| `DEVICE_NOT_TRUSTED` | 403 | a plain card tap (`mode: CARD`) from a phone where the card's member has not signed in with the password within `shelftap.auth.trusted-device-age` (default 90 days) |
| `CHALLENGE_EXPIRED` | 401 | nonce unknown, used or older than 60 s |
| `COPY_NOT_AVAILABLE` | 409 | copy on loan to someone else, or not lendable |
| `ALREADY_BORROWED_BY_YOU` | 409 | the copy is already on loan to this member (a second tap, a second device, a retried request); the app shows it among the member's loans |
| `LOAN_LIMIT_REACHED` | 409 | member has the maximum number of loans |
| `UNPAID_FINE` | 409 | member owes a fine |
| `OVERDUE_LOAN` | 409 | member still has a book past its due date: no new loan until it is returned (its fine is charged at the return; `Loan.fineDueVnd` shows it so far) |
| `RENEWAL_NOT_ALLOWED` | 409 | renewal used, overdue, or someone else is waiting for the title (a queued reservation, or a copy held for one; a shelf hold does not count) |
| `RESERVED_BY_OTHER` | 409 | copy is held for another member's reservation (for a shelf hold: only when the title has no other free copy to move the hold to, see the hold swap under `POST /api/loans`) |
| `ALREADY_RESERVED` | 409 | member already has a loan or an open reservation (queued or shelf hold) for this title: one per member per title |
| `COPY_TAKEN` | 409 | a reservation sent with `expect: "SHELF"` found no free copy left: someone else has just taken it. Nothing is created |
| `HOLD_LIMIT_REACHED` | 409 | a shelf hold over the limit: the member already has `shelftap.loan.max-shelf-holds` open shelf holds (default 5) |
| `ACCOUNT_HAS_OPEN_ITEMS` | 409 | the account cannot be erased while a book is out, a fine is unpaid, or the wallet has a balance or any transaction |
| `MEMBERSHIP_FEE_DUE` | 409 | annual membership fee is past due and balance is insufficient (blocks new loans; returns still allowed) |
| `INSUFFICIENT_BALANCE` | 409 | wallet balance is not enough for this payment |
| `CONFLICT` | 409 | action conflicts with current state (e.g. fine already paid) |
| `CODE_INVALID` | 400 | the 6-digit email code is wrong; the body also carries `attemptsLeft` (int, top-level field next to `detail`); the fifth wrong try burns the code |
| `CODE_EXPIRED` | 400 | the email code is older than 10 minutes, was burned by 5 wrong tries, was replaced by a newer one, or none was issued |
| `REGISTRATION_EXPIRED` | 400 | the `registrationToken` is unknown, already used or older than 15 minutes |
| `RECOVERY_INVALID` | 400 | the recovery link token is unknown, already used, replaced or older than 7 days |
| `PASSWORD_CHANGE_TOO_SOON` | 409 | a member changed the password less than 10 days ago (`shelftap.auth.password-change-interval`); the body carries `nextAllowedAt` (instant, top-level field). The recovery link ignores the rule |
| `IDENTITY_NOT_VERIFIED` | 403 | the member registered in the app and the desk has not verified the identity yet (`identityVerified` false): no loans and no shelf holds |
| `MAIL_UNAVAILABLE` | 503 | the mail provider refused or timed out; nothing was stored, try again |
| `RATE_LIMITED` | 429 | too many requests; `Retry-After` header set |

## Shapes

```
TokenPair       { accessToken, accessExpiresIn (seconds), refreshToken (string, null in cookie mode), mustChangePassword (bool), cccdCan (string|null: see POST /api/auth/login; null or absent everywhere else) }
AccessToken     { accessToken, expiresIn (seconds) }
Me              { memberId, fullName, email, memberType, discounts [STUDENT|STAFF] (empty = none), status, historyEnabled (bool), mustChangePassword (bool), balanceVnd (long), feePaidUntil (date), annualFeeVnd (long), identityVerified (bool), passwordChangedAt (instant|null), nextPasswordChangeAt (instant|null: null = may change now) }
CodeSent        { resendAfter (seconds, 60), expiresIn (seconds, 600) }
TitleSummary    { titleId, isbn, title, authors [string], subjects [string], coverUrl (string|null), copiesAvailable (int) }
TitleDetail     TitleSummary + { copiesTotal (int), replacementPriceVnd (long|null: the title's own price, null = the default) }
CatalogEntry    TitleSummary without copiesAvailable
CatalogChunk    { version (string), items [CatalogEntry], next (titleId|null) }
Page<T>         { items [T], page (int, 0-based), size (int), total (long) }
Loan            { loanId, copyId, titleId, title, barcode, outAt, dueAt, returnedAt (null while out), renewals (int), renewable (bool: false while a report is OPEN), report (LossReport|null: the OPEN report), replacementVnd (long: what losing this book costs), ticketCode (string|null), overdueDays (int: days past `dueAt`, a started day counts as one; 0 when not overdue or returned), fineDueVnd (int: the fine a return now would charge, `overdueDays` × `shelftap.loan.fine-per-day-vnd`; an estimate, not a `Fine`: the fine is recorded at the return; 0 when not overdue or returned) }
ReturnResult    { loan: Loan, fine: Fine | null, held (bool: the returned copy is now held for a reservation, set it aside), heldFor: HeldFor | null (desk route only; always null on `POST /api/me/returns`) }
HeldFor         { reservationId, memberId, fullName, holdUntil }   (holdUntil = readyAt + the hold window: `reservation-hold` for a queued reservation, `shelf-hold` for a shelf hold)
HoldRow         { reservationId, titleId, title, copyId, barcode, tagId (string|null), coverUrl (string|null), shelf (string|null), memberId, fullName, readyAt, holdUntil, fromShelf (bool: a shelf hold, the copy is still on the open shelf at `shelf` until staff move it), ticketCode (string|null), onHoldsShelf (bool: the copy is physically on the holds shelf) }
ToClearRow      { copyId, titleId, title, coverUrl (string|null), barcode, tagId (string|null), shelf (string|null) }
DeskHold        { reservationId, ticketCode (string|null), holdUntil, fromShelf (bool) }
DeskCopy        { copyId, barcode, tagId (string|null), shelf (string|null), status: LENDABLE | WITHDRAWN | LOST, onLoan (bool), dueAt (instant|null), onHoldsShelf (bool), hold: DeskHold | null, belongs: READER | HOLDS_SHELF | OPEN_SHELF | OFF_SHELF }
DeskLookup      { copy: DeskCopy | null, titleId, title, authors [string], isbn, coverUrl (string|null) }
ExitCheck       { copyId, title, coverUrl (string|null), barcode, onLoan (bool) }
HistoryItem     { titleId, title, outAt, returnedAt }
Reservation     { reservationId, titleId, title, placedAt, readyAt (null), status: WAITING | READY | FULFILLED | CANCELLED | EXPIRED, fromShelf (bool: a shelf hold), holdUntil (null unless READY: pick up before this), ticketCode (string|null: null once the reservation is served, its ticket then belongs to the loan), onHoldsShelf (bool: true while READY and the copy is physically on the holds shelf), barcode (string|null: only while READY), shelf (string|null: only while READY and not onHoldsShelf) }
Fine            { fineId, loanId, amountVnd, paidAt (null while unpaid), kind: OVERDUE | LOST | DAMAGED }
LossReport      { kind: LOST | DAMAGED, source: MEMBER | SYSTEM, reportedAt }
SessionItem     { sessionId, deviceName (string|null), method: PWD | CARD (a card session with or without PIN) | CCCD, createdAt (the login), lastUsedAt (the last token refresh), current (bool: the session of this access token) }
WalletTx        { txId, amountVnd (positive = credit, negative = debit), kind: TOPUP_QR | TOPUP_CASH | ANNUAL_FEE | FINE_PAYMENT | REFUND_CASH | CHARGE_REFUND, refId (UUID|null), balanceAfter, at }
Wallet          { balanceVnd, feePaidUntil (date), annualFeeVnd, transactions [WalletTx] }   (transactions: 20 most recent)
                  (ledger times are whole seconds. Newest first, rows of the same second read refund, fine, annual fee, top-up, here and
                  in the payment history; the export's ledger, oldest first, is the reverse)
Topup           { topupId, amountVnd, qrPayload, status: PENDING | PAID | EXPIRED, expiresAt, paidAt (null), settle (bool: pays the bills, see POST /api/me/topups) }
MemberSummary   { memberId, fullName, email, memberType, discounts [STUDENT|STAFF], status, cccdMasked (string|null: null when the member has no cccd yet), identityVerified (bool), matchedBy (PROFILE | CARD | LOAN | RESERVATION | null: why the row matched `q`, null for an empty `q`), matchedTicketId (UUID|null: the open ticket behind a LOAN or RESERVATION match) }
MemberDetail    { memberId, fullName, email, dateOfBirth (date|null), cccd (string|null), phone (string|null), memberType, discounts [STUDENT|STAFF], status, mustChangePassword (bool), createdAt, card (MemberCard|null: the one card that counts, the ACTIVE or BLOCKED one, else the newest), cards [MemberCard], identityVerified (bool) }   (dateOfBirth, cccd and phone are null for a member who registered in the app and has not been verified at the desk)
CopyItem        { copyId, titleId, barcode, tagId (string|null), shelf (string|null), status: LENDABLE | WITHDRAWN | LOST, onLoan (bool), held (bool: kept for a READY reservation) }
TitleInput      { isbn, title, authors [string] (>=1), subjects [string], coverUrl (string|null), replacementPriceVnd (long|null, 1000..10000000; absent in a PUT keeps the stored value, null = the default) }
FineRow         { kind: OVERDUE | LOST | DAMAGED, fineId, loanId (null once the loan is anonymised), memberId (null for an erased member), fullName (string|null), title (string|null, null once the loan is anonymised), amountVnd, paidAt (null while unpaid) }
OverdueRow      { loanId, memberId, fullName, title, barcode, dueAt, daysOverdue (int, rounded up: the days the fine at return would charge) }
PopularRow      { titleId, title, loans (long) }
ActiveRow       { memberId, fullName, loans (long) }
StaffItem       { staffId, username, email (string|null: null for accounts made before email was required), role: LIBRARIAN | ADMIN, active (bool), createdAt }
StaffMe         { staffId, username, email (string|null), role, mustChangePassword (bool) }
Policy          { loanDays, maxLoans, maxRenewals, finePerDayVnd, annualFeeBaseVnd, discountPercent { STUDENT, STAFF }, annualFeeVnd { STUDENT, STAFF, PUBLIC } (derived from the two before it), replacementDefaultVnd, minorDamagePercent }
MemberCard      { cardId, status, issuedAt, keyRegistered (bool) }
DeskTitle       TitleSummary + { copiesTotal (int), replacementPriceVnd (long|null), matchedBy (TITLE | COPY | TICKET | MEMBER | null), matchedCopyId (UUID|null), matchedTicketId (UUID|null) }
Ticket          { report (LossReport|null: the OPEN report), charges ({ lostVnd, majorVnd, minorVnd }|null: suggested amounts, only while BORROWED), ticketId, code ("PM-000123"), status: WAITING | READY | BORROWED | RETURNED | LOST | CANCELLED | EXPIRED, source: RESERVATION | DESK | SELF, createdAt, memberId (null when closed), memberName (null when closed), titleId, title, coverUrl (string|null), copyId (null), barcode (null), shelf (null), reservationId (null), loanId (null), fromShelf (bool), holdUntil (null unless READY), outAt (null), dueAt (null), returnedAt (null), renewals (int), overdueDays (int), fineDueVnd (int) }
Problem         { code (an error code), amountVnd (int|null), count (int|null), limit (int|null), until (date|null) }
TicketCheck     { ok (bool: all three lists are empty), member [Problem], copy [Problem], date [Problem] }
ResolveResult   { ticket: Ticket, charge: Fine|null (the LOST or DAMAGED charge), overdueFine: Fine|null, held (bool), heldFor: HeldFor|null }
Bill            { kind: ANNUAL_FEE | FINE, fineKind (OVERDUE|LOST|DAMAGED|null: null on the annual fee), refId (UUID|null: the fine id), title (string|null: the book of a fine), amountVnd, listPriceVnd (int|null), discountPercent (int|null), since (date) }
                  (listPriceVnd and discountPercent are null unless a discount applies, and always null on a fine)
Bills           { items [Bill] (the annual fee first, then fines oldest first), totalVnd, balanceVnd, shortfallVnd }
Payment         { at, kind: TOPUP | ANNUAL_FEE | FINE | REFUND, fineKind (OVERDUE|LOST|DAMAGED|null: of a fine or of its refund), method: QR | CASH | BALANCE, amountVnd (always positive), effect: CREDIT | DEBIT | NONE (on the balance), refId (UUID|null), title (string|null: the book of a fine, null once the loan is anonymised) }
```

Staff views of a member carry no password hash and no reading history (reading history is never exposed to staff). `MemberDetail` still carries no loans: current loans are fetched through a separate audited endpoint (`GET /api/members/{memberId}/loans`, audit `MEMBER_LOANS_VIEW`). `MemberSummary` is what a search list shows, so its national ID is masked: `cccdMasked` is the last 4 digits behind 8 `*` (`********1234`). `MemberDetail` returns the full `cccd`, date of birth and phone because the desk writes exactly these into the card profile (`smart-card/card-spec.md` §6) and compares the card with the record. Every detail read is written to the audit log (`MEMBER_VIEW`), so access to the full record is traceable (Law 91/2025/QH15, Decree 356/2025/NĐ-CP). `cards` lists every card ever issued to the member, newest first.

**One member kind, two discounts.** Everybody is a member. `STUDENT` ("Sinh viên") and `STAFF` ("Cán bộ") are add-ons that staff grant and that change one thing only, the annual fee. Both may be set; the bigger discount counts, they never add up. `memberType` (`STUDENT | STAFF | PUBLIC`) is **deprecated**: a value derived from the biggest discount (`STAFF` before `STUDENT`, none = `PUBLIC`), kept because installed apps require it. The card profile byte (tag 06) does not change. Member `status`: `ACTIVE | SUSPENDED`. Card status: `ACTIVE | BLOCKED | LOST | REVOKED`.

## Endpoints

### Auth (public)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/auth/login` | `{ email, password, deviceId, deviceName? }` | 200 `TokenPair`. A correct password also collects the annual fee when it is due and the balance covers it (see Loan & annual fee policy); a balance that is too short does not fail the login, the fee stays due and `POST /api/loans` answers 409 `MEMBERSHIP_FEE_DUE` until a top-up. The app's password step-up (the same route) collects it too. **`cccdCan`:** the CAN of the member's chip CCCD (the last 6 digits of `cccd`) when the member has a `cccd` and `identityVerified` is true, else null, so the trusted phone can open the chip later without asking for it (`smart-card/cccd-login.md`). Only this route sets it: refresh, staff login, card login, CCCD login and registration never do |
| `POST /api/auth/refresh` | `{ refreshToken, deviceId }` | 200 `TokenPair`; 401 `TOKEN_INVALID` and the whole family is revoked when the member is `SUSPENDED` (or the card of a card session is no longer `ACTIVE`, or the staff account is inactive) |
| `POST /api/auth/logout` | `{ refreshToken }` | 204; revokes only the presented token's family, other sessions of the member stay valid |

### Web client (cookie mode, staff only)

A browser sends `X-ShelfTap-Client: web` on `POST /api/staff/login`, `POST /api/auth/refresh` and `POST /api/auth/logout`. Then the refresh token never reaches JavaScript:

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/staff/login` | `{ username, password, deviceId }` | 200 `TokenPair` with `refreshToken` null, and `Set-Cookie: st_rt=<token>; HttpOnly; Secure; SameSite=Strict; Path=/api/auth; Max-Age=<staff absolute ttl in seconds>` |
| `POST /api/auth/refresh` | `{ deviceId }` | 200 `TokenPair` as above with the rotated token in a new `Set-Cookie`. The token is read from the cookie `st_rt` only (a `refreshToken` in the body is ignored). No cookie, or a cookie that holds a member's token: 401 `TOKEN_INVALID`. Rotation, reuse detection and the device check are the same as without the header |
| `POST /api/auth/logout` | `{}` | 204; revokes the session of the cookie's token and answers `Set-Cookie: st_rt=; Max-Age=0` (always 204, also without a cookie) |

CSRF: on these three routes in cookie mode the request must carry the header and an `Origin` equal to `shelftap.web-origin` (env `SHELFTAP_WEB_ORIGIN`, for example `https://library.example`), otherwise 403 `FORBIDDEN` and nothing happens. The cookie is `SameSite=Strict` as a second layer. Cookie mode is for staff: a member login ignores the header and answers as usual. The access token stays in the page's memory only. If `shelftap.web-origin` is not set, cookie mode answers 403 `FORBIDDEN`.

`deviceId` is a UUID the app generates once per install. A refresh token is bound to the `deviceId` it was issued to. `deviceName` is optional (at most 60 characters, for example the phone model); the server strips control characters and shows it in the session list. It is a label, never used to decide anything.

### Card login (public, C7, `smart-card/card-spec.md` §8)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/cards/{cardId}/challenge` | – | 200 `{ nonce }` (32 random bytes, single use, 60 s) |
| `POST /api/cards/{cardId}/auth` | `{ nonce, signature, deviceId, deviceName?, mode? }` | 200 `TokenPair` for the card's member |
| `POST /api/cards/{cardId}/blocked` | `{ nonce, signature }` | 204; the kiosk's report that the card's PIN is blocked, see below |

`mode` is `CARD` (default) or `CARD_PIN`. The server verifies `signature` with `SHA256withRSA` against the public key registered for `cardId` and requires card status `ACTIVE`. Mode `CARD` checks the message `cardId (8 raw bytes) ‖ nonce (32 bytes)`, which the applet signs without a PIN (also over NFC): it proves possession of the card only, so the access token carries `amr: ["card"]`. Mode `CARD_PIN` checks `"PIN1" (4 ASCII bytes) ‖ cardId ‖ nonce`, which the applet signs only after VERIFY PIN in the same card session over the contact reader (`smart-card/card-spec.md` §5, AUTHENTICATE PIN): the signature proves that the PIN was entered, so the token carries `amr: ["card","pin"]`. A signature of one mode never verifies as the other. Password logins carry `amr: ["pwd"]`. The annual fee is collected at card login only in mode `CARD_PIN` (and at a password login, `POST /api/auth/login`); a plain `CARD` login never collects it. An unknown `mode` is 400 `VALIDATION_FAILED`.

**Trusted phone for a plain tap (SEC-119).** The card refuses PIN entry over NFC, so a plain tap proves only that someone holds the card. Mode `CARD` therefore logs in only from a `deviceId` where the card's member signed in with the password (`POST /api/auth/login`) within `shelftap.auth.trusted-device-age` (default `P90D`; each password login renews it); otherwise 403 `DEVICE_NOT_TRUSTED`, checked after the signature (only the card's holder sees it) and audited as `CARD_AUTH` `DENIED_UNTRUSTED_DEVICE`. Mode `CARD_PIN` (the kiosk, PIN proved) does not need it. A phone loses the trust when its session is ended (`DELETE /api/me/sessions/{id}`), when the member signs out everywhere else (`DELETE /api/me/sessions`) or changes the password (every phone but the current one), when staff end all of the member's sessions, and with the account (erasure).

**Reporting a blocked card without a session.** After the third wrong PIN the kiosk has no session to report with: a plain card login is refused on a device without a password login (SEC-119) and the PIN failed. `POST /api/cards/{cardId}/blocked` takes a fresh `nonce` from `/challenge` and the card's plain signature over `cardId ‖ nonce` (the same message as mode `CARD`, which a blocked card still signs). It issues no token: it sets an `ACTIVE` card to `BLOCKED` and ends the card's sessions, nothing else, so possession of the card is enough. Errors: 401 `CHALLENGE_EXPIRED`, 401 `CARD_AUTH_FAILED`, 403 `CARD_NOT_ACTIVE` (already blocked, lost or revoked), 404 `NOT_FOUND`. Audited as `CARD_STATUS` `BLOCKED_BY_CARD`, or `BLOCK_REPORT_*` for a refusal. Rate limited with the other card routes. `POST /api/me/card/blocked` (below) is the same report from an existing card session.

**Money routes** need `amr` to contain `pwd` or `pin`, otherwise 403 `STEP_UP_REQUIRED`: `POST /api/me/topups`, `POST /api/me/fines/{fineId}/pay-from-balance`, `POST /api/me/bills/pay` and the annual fee collection above. Loans, returns, renewals and reservations stay open to a tap without PIN (the Android NFC login).

A member has at most 5 signed-in sessions (`shelftap.auth.max-sessions`). A login that would make a sixth ends the one that was used least recently, so a forgotten device cannot pile up; that device's next request answers 401 `TOKEN_INVALID`.

Every authenticated request is checked against the session of its access token: once a session is revoked (logout, session list, password change, card block, reuse of a rotated token) its access token answers 401 `TOKEN_INVALID` immediately, not after the 15 minutes the token would otherwise live.

### CCCD login (public, chip ID card, ICAO 9303; `smart-card/cccd-login.md`)

A member whose identity the desk has verified can sign in on the phone with their chip CCCD instead of a library card. The phone opens the chip (PACE with the CAN, the last 6 digits of the CCCD number, or BAC with the MRZ), reads EF.SOD, EF.DG1 and EF.DG15, and has the chip sign the server's nonce (Active Authentication, ICAO 9303 part 11). It never reads DG2 (photo) or DG13 (Vietnamese personal data).

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/auth/cccd/challenge` | – | 200 `{ nonce }` (8 random bytes, single use, 60 s) |
| `POST /api/auth/cccd` | `{ nonce, sod, dg1, dg15, signature, deviceId, deviceName? }` | 200 `TokenPair` for the member whose verified `cccd` is the chip's number |

`sod`, `dg1` and `dg15` are the whole files EF.SOD, EF.DG1 and EF.DG15 exactly as read from the chip (outer tag included); `signature` is the chip's INTERNAL AUTHENTICATE response to `nonce`. All Base64. Limits after decoding: `sod` 8192 bytes, `dg1` 256, `dg15` 1024, `signature` 512; over a limit or not Base64 is 400 `VALIDATION_FAILED`.

The server spends the nonce first (unknown, used or older than 60 s: 401 `CHALLENGE_EXPIRED`), then checks, before it looks at any account:

1. Passive authentication: the CMS signature of EF.SOD verifies with the Document Signer certificate inside it, that certificate's signature verifies with a trusted CSCA certificate (`shelftap.cccd.csca`, the certificates under classpath `cccd/csca/`), and both certificates are valid now.
2. The SOD's hashes of DG1 and DG15 (with the SOD's digest algorithm) equal the hashes of `dg1` and `dg15`.
3. Active authentication: the DG15 public key verifies `signature` over `nonce`. RSA keys only: ISO/IEC 9796-2 signature scheme 1 with message recovery, SHA-1 and the implicit trailer `BC` (a two-byte trailer names its hash, which is used instead). An EC key is refused.

A failure of 1–3 is 401 `CCCD_AUTH_FAILED`. Then the CCCD number is the 12-digit run in the DG1 MRZ optional data (document code `I…`, issuing state `VNM`). No member with that `cccd` and `identityVerified` true: 403 `CCCD_NOT_REGISTERED`, answered only after the chip proved itself, so only the card's holder learns it. A `SUSPENDED` member gets the answer a password login of a suspended member gets.

A CCCD login proves that someone holds the chip, like a card tap without PIN, so it follows the same rules: it logs in only from a `deviceId` where the member signed in with the password within `shelftap.auth.trusted-device-age` (else 403 `DEVICE_NOT_TRUSTED`, after the checks above, SEC-119); the access token carries `amr: ["cccd"]`, so money routes and personal-data routes answer 403 `STEP_UP_REQUIRED`; it never collects the annual fee. The session's `method` in the session list is `CCCD`.

Audited as `CCCD_CHALLENGE` and `CCCD_AUTH` (`OK`, `CHALLENGE_EXPIRED`, `BAD_SOD`, `UNTRUSTED_CSCA`, `HASH_MISMATCH`, `BAD_AA`, `NOT_REGISTERED`, `DENIED_UNTRUSTED_DEVICE`, `SUSPENDED`) with the masked number (`********1234`) as target. The server stores nothing read from the chip. Both routes are rate limited in the card bucket.

### Self-registration (public; per-address bucket `register`, 20 a minute)

A reader creates an account in the app in three steps. **The account exists only after `complete` succeeds**: a failure at any earlier step creates no member row. Every email code is 6 digits (`SecureRandom`), stored only as an HMAC-SHA-256 of `purpose|email|code` under a server-derived key, valid 10 minutes, burned by 5 wrong tries, replaced by the next one sent to the same email and purpose, compared in constant time. Per email and purpose: one send per 60 s and 5 per hour, beyond that 429 `RATE_LIMITED` with `Retry-After` (the same answer whether the email has an account or not). Mail is sent through Resend (see "Mail" below); a provider failure is 503 `MAIL_UNAVAILABLE` and nothing is stored.

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/register/email` | `{ email }` | 202 `CodeSent`, always for a well-formed email (no enumeration): a new email gets a code mail; an email that is already a member gets a mail saying so (log in or use password recovery) and no code. 400 `VALIDATION_FAILED` (bad email, max 254), 429 `RATE_LIMITED`, 503 `MAIL_UNAVAILABLE` |
| `POST /api/register/verify` | `{ email, code }` | 200 `{ registrationToken, expiresIn: 900 }`; the token is 32 random bytes (base64url), stored hashed, single use, bound to the email, 15 minutes, and replaces an earlier one for that email. 400 `CODE_INVALID` (with `attemptsLeft`), 400 `CODE_EXPIRED` |
| `POST /api/register/complete` | `{ registrationToken, fullName (1..100), password (8..128), deviceId, deviceName? }` | 201 `TokenPair` (logged in, `amr` `["pwd"]`, the device is trusted like after a password login). The password follows the same policy as `POST /api/me/password`, with the email and name as context words. The token is consumed only on success: 400 `VALIDATION_FAILED` and 400 `PASSWORD_TOO_WEAK` leave it usable. 400 `REGISTRATION_EXPIRED` for an unknown, used or expired token, 409 `CONFLICT` when the email became a member meanwhile. Creates a member with no discount (`memberType` `PUBLIC`), status `ACTIVE`, `identityVerified` false, no date of birth, cccd or phone, `mustChangePassword` false, history on, balance 0, `feePaidUntil` today (the annual fee is due). Audit `MEMBER_SELF_REGISTER` |

A member who registered this way can search, reserve (queue only: a shelf hold answers 403 `IDENTITY_NOT_VERIFIED`), use the wallet and read the catalog, but `POST /api/loans` and `POST /api/desk/loans` answer 403 `IDENTITY_NOT_VERIFIED` until staff save the member's identity with `PUT /api/members/{memberId}` (which sets `identityVerified` true). Members created by staff at the desk, and every member that existed before this feature, are verified.

### Password recovery (public; per-address bucket `recovery`, 20 a minute)

The link in the "password changed" mail is `SHELFTAP_PUBLIC_URL/account/recover?token=<t>`. The server serves a small page there (`GET /account/recover`, plus `/account/recover.js` and `/account/recover.css`; Vietnamese; CSP `script-src 'self'`) that drives the two calls below. The token is 32 random bytes (base64url), stored hashed, valid 7 days, single use, one live token per member (a newer one replaces it).

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/recovery/code` | `{ token }` | 202 `CodeSent` + `{ emailMasked }` (for example `a***@gmail.com`); mails a 6-digit code to the member's email. 400 `RECOVERY_INVALID`, 429, 503 |
| `POST /api/recovery/complete` | `{ token, code, newPassword }` | 204: sets the password (8..128, same policy), **ignores the 10-day rule**, consumes the token and the code, ends **every** session and trusted device of the member, clears the login lockout, sets `passwordChangedAt` to now and `mustChangePassword` false, and mails a confirmation (no link). 400 `RECOVERY_INVALID`, 400 `CODE_INVALID` / `CODE_EXPIRED`; `VALIDATION_FAILED`, `PASSWORD_TOO_WEAK` and `CODE_INVALID` leave the token usable. Audit `PASSWORD_RECOVERY` |

### Forgot password (public; same `recovery` bucket)

For a member who cannot log in and has no link: the Android login screen asks for the email, mails a code, then sets the password.

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/recovery/forgot` | `{ email }` | 202 `CodeSent`, always for a well-formed email (no enumeration): a member gets a 6-digit recovery code by mail, an unknown address gets no mail but the same throttle (one a minute, five an hour) and the same body. 400 `VALIDATION_FAILED`, 429, 503 `MAIL_UNAVAILABLE` |
| `POST /api/recovery/forgot/complete` | `{ email, code, newPassword }` | 204: same effects as `/api/recovery/complete` (ignores the 10-day rule, ends every session and trusted device, clears the lockout, `passwordChangedAt` now, `mustChangePassword` false, confirmation mail without link, audit `PASSWORD_RECOVERY`). The code is checked for the normalised email: no live code or an unknown email gives 400 `CODE_EXPIRED`, a wrong one 400 `CODE_INVALID` + `attemptsLeft` (5 burn it). `VALIDATION_FAILED`, `PASSWORD_TOO_WEAK` and `CODE_INVALID` leave the code usable |

### Mail

When both `SHELFTAP_SMTP_USER` and `SHELFTAP_SMTP_PASSWORD` (Google app password; requires 2-Step Verification, revoked when the Google password changes) are set, the server sends mail through Gmail SMTP (`smtp.gmail.com:587`, STARTTLS required, server identity verified, 5 s timeouts, no retry, 500 mails/day limit) from `ShelfTap <SHELFTAP_SMTP_USER>`. Otherwise, when `RESEND_API_KEY` is set, it sends through Resend (`POST https://api.resend.com/emails`, 5 s timeout, no retry) from `SHELFTAP_MAIL_FROM` (default `ShelfTap <onboarding@resend.dev>`, Resend-only). Links use `SHELFTAP_PUBLIC_URL` (default `SHELFTAP_WEB_ORIGIN`). Mails are Vietnamese with a short English line, plain text and HTML (UTF-8). Without SMTP values and `RESEND_API_KEY`, a log mailer only logs recipient and subject, plus the body when profile `dev` is active (a demo-only convenience: codes are readable in the server log). A password or code is never logged otherwise.

### Catalog (public)

| Method, path | 2xx |
|---|---|
| `GET /api/titles?q=&page=0&size=20` | 200 `Page<TitleSummary>`; `q` matches title, author, ISBN, subject (case- and diacritic-folded, including `đ`/`Đ`); `size` max 50 |
| `GET /api/titles/{titleId}` | 200 `TitleDetail` |
| `GET /api/catalog/lookup?code=<scanned text>` | 200 `{ titleId }` when `code` is the barcode of a copy, or the ISBN of a title (10 or 13 digits, the last one may be `X`; compared without hyphens). 404 `NOT_FOUND` otherwise; 400 `VALIDATION_FAILED` for a blank `code` or one over 40 characters. A lookup only finds a title: borrowing still needs the NFC tag |
| `GET /api/catalog?after=&size=2000` | 200 `CatalogChunk`, the titles after `after` (omit it for the first chunk) in id order; `size` max 5000. `ETag` is `"<version>"`; 304 with no body when `If-None-Match` equals it. Gzip when the request accepts it |

**Catalog snapshot.** The app keeps a copy of the catalog for searching offline. It sends the version it holds (`If-None-Match: "<version>"`) on the first chunk; on 200 it fetches chunks, passing `next` as `after`, until `next` is null. Every chunk carries the version: if one differs from the first, the catalog changed during the download and the app starts again. The version changes whenever a title is added, edited or removed. Availability is not in the copy (it changes too often): the app asks `GET /api/titles/{titleId}` when it is online.

### Member (role `MEMBER`)

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/me` | – | 200 `Me` |
| `POST /api/me/password/code` | – | needs a password login (403 `STEP_UP_REQUIRED` on a card session); 202 `CodeSent`: mails a 6-digit `PASSWORD_CHANGE` code to the member's email. 409 `PASSWORD_CHANGE_TOO_SOON` up front when the 10-day rule blocks the change (never while `mustChangePassword`), 429, 503. Also allowed while `mustChangePassword` |
| `POST /api/me/password` | `{ currentPassword, newPassword, code }` | 204; checks in this order: the email `code` (400 `CODE_INVALID` / `CODE_EXPIRED`), the current password (401 `INVALID_CREDENTIALS`, counted by the lockout), the 10-day rule (409 `PASSWORD_CHANGE_TOO_SOON`, `nextAllowedAt`; skipped while `mustChangePassword`, so the forced first change needs a code too), then the policy. The code is consumed only on success, so a wrong current password or a weak new password does not cost a new code. On success `passwordChangedAt` is now, and the member gets a notification mail (time, device name, and a recovery link "Không phải bạn? Đổi mật khẩu ngay / Not you? Change password now", see Password recovery). Revokes every other refresh token of the member. `newPassword` has 8 to 128 characters (a project decision for the demo: NIST SP 800-63B-4 asks 15 for a password that is the only factor and accepts 8 only with multi-factor authentication, see `security/README.md`), no composition rules and no periodic change; 400 `VALIDATION_FAILED` when too short, 400 `PASSWORD_TOO_WEAK` when rejected by the blocklist or the pattern rules, including when it has fewer than 8 letters and digits once case, spaces and punctuation are ignored (the reason is in `detail`) |
| `GET /api/me/sessions` | – | 200 `[SessionItem]`: the member's signed-in sessions (one per login), newest use first; any member session may list |
| `DELETE /api/me/sessions/{sessionId}` | – | 204; ends that session (its refresh token family is revoked and its access token is refused at once). 404 `NOT_FOUND` for an unknown id and for another member's id. Needs a password login: 403 `STEP_UP_REQUIRED` on a card session |
| `DELETE /api/me/sessions` | – | 204; ends every session of the member except the current one. Needs a password login |
| `GET /api/me/export` | – | 200 `{ exportedAt, member { memberId, fullName, email, dateOfBirth, phone, cccd, memberType, discounts, status, historyEnabled, createdAt }, currentLoans [Loan], history [HistoryItem] (empty when history is off), reservations [Reservation], fines [Fine], wallet { balanceVnd, feePaidUntil, transactions [WalletTx] (the whole ledger, oldest first), topups [{ topupId, amountVnd, status, createdAt, expiresAt, paidAt }] }, sessions [SessionItem], cards [{ cardId, status, issuedAt }] }`: everything the server keeps about the member (Law 91/2025/QH15, right of access). Needs a fresh password login |
| `POST /api/me/erasure` | `{ password }` | 204; erases the account (right to erasure). 401 `INVALID_CREDENTIALS` for a wrong password (counted by the lockout), 409 `ACCOUNT_HAS_OPEN_ITEMS` while a book is out, a fine is unpaid, or the wallet has a balance or any transaction (the ledger is append-only and kept; the desk settles it). Needs a fresh password login. Returned loans lose their member link, reservations (a held copy passes on) and fines are deleted, unpaid top-up orders are deleted, cards are removed, every session ends, and the audit rows of the member's reading lose their actor; the other audit rows keep an actor id (no longer linked to anyone) until the audit retention period clears it |
| `PUT /api/me/privacy` | `{ historyEnabled }` | 200 `Me`; when turned off, the closed reservations are deleted ("Closed reservations"), returned loans lose their member link, the audit rows `LOAN_OUT`, `LOAN_RENEW`, `LOAN_RETURN`, `LOAN_REPORT`, `LOAN_REPORT_WITHDRAW` of those loans lose their actor, IP and device, and so do the member's `LOAN_OUT` (including refused attempts), `LOAN_RENEW`, `LOAN_REPORT`, `LOAN_REPORT_WITHDRAW`, `RESERVE` and `RESERVE_CANCEL` rows (the event itself stays). Every audit row also loses actor, IP, device and a member id target after `shelftap.privacy.audit-retention` (default 365 days, at least 30) |
| `GET /api/me/loans` | – | 200 `[Loan]` (current loans) |
| `GET /api/me/history` | – | 200 `[HistoryItem]` (empty when history is off) |
| `GET /api/me/reservations` | – | 200 `[Reservation]`, newest first. A session that may not read the history (the rule of `GET /api/me/history`: a card tap, or a password login older than 15 minutes) gets only `WAITING` and `READY`, without an error |
| `GET /api/me/fines` | – | 200 `[Fine]` |
| `POST /api/loans` | `{ tagId }`, optional header `Idempotency-Key` (1 to 64 of `A-Z a-z 0-9 _ -`, one per tap) | 201 `Loan` (self-checkout; the server decides; **hold swap**: a copy held from the shelf for another member (`fromShelf`) that is not yet on the holds shelf is lent if the title has another free copy, and the hold moves to that copy with the same `readyAt` and `holdUntil`, audit `RESERVE_SWAP`; otherwise 409 `RESERVED_BY_OTHER`. A copy physically on the holds shelf is never swapped. Lending clears `holds_shelf_at`; 403 `IDENTITY_NOT_VERIFIED` while `identityVerified` is false, checked before the fee; 409 `MEMBERSHIP_FEE_DUE` if the annual fee is overdue; 409 `UNPAID_FINE` while a fine is unpaid; 409 `OVERDUE_LOAN` while one of the member's loans is past its due date). A retry with the same key and tag by the same member within 48 hours returns the original loan again and does nothing else, so a request whose answer was lost can be repeated safely; the same key with another tag is 400 `VALIDATION_FAILED` |
| `POST /api/loans/{loanId}/renew` | – | 200 `Loan`; 409 `RENEWAL_NOT_ALLOWED` also while a report is `OPEN` |
| `POST /api/me/loans/{loanId}/report` | `{ kind: LOST \| DAMAGED }` | 201 `Loan`; the member's own open loan only (else 404 `NOT_FOUND`), 409 `CONFLICT` when a report is `OPEN`. Allowed for the same sessions as renew. See "Lost and damaged books". Audit `LOAN_REPORT` |
| `DELETE /api/me/loans/{loanId}/report` | – | 204: the member found the book, the report closes. 404 `NOT_FOUND` when there is none, 409 `CONFLICT` for a `SYSTEM` report (the desk decides that one). Audit `LOAN_REPORT_WITHDRAW` |
| `POST /api/me/returns` | `{ tagId }` | 200 `ReturnResult` (`{ loan, fine \| null, held, heldFor: null }`); **kiosk only**: requires a session with `amr` containing `pin` (`CARD_PIN`), otherwise 403 `STEP_UP_REQUIRED` (a member session from a password, plain card tap or CCCD cannot close a loan remotely). Returns only an open loan owned by the caller, otherwise 404 `NOT_FOUND`; malformed `tagId` is 400 `VALIDATION_FAILED` (still allowed when annual fee is overdue) |
| `POST /api/me/card/blocked` | – | 204; resolves `cardId` from the session's refresh-token family (`refresh_token.card_id`), never accepts `cardId` in body; sets card `BLOCKED` if currently `ACTIVE`, revokes tokens of that card, audits `CARD_STATUS` with actor `MEMBER`. Password token (`amr=pwd`) -> 403 `FORBIDDEN` |
| `GET /api/me/wallet` | – | 200 `Wallet` (balance, `feePaidUntil`, `annualFeeVnd`, 20 newest `WalletTx`) |
| `GET /api/me/bills` | – | 200 `Bills`: what the member owes now. Money exists for two charges only, the annual fee (listed while `feePaidUntil` is past and the fee is above 0) and unpaid fines (overdue, lost or damaged: `kind` is `FINE` for all, `fineKind` tells them apart). The balance is change, not a goal |
| `POST /api/me/bills/pay` | – | 403 `STEP_UP_REQUIRED` for a tap without PIN; 200 `Bills` after paying everything owed from the balance, all or nothing: 409 `INSUFFICIENT_BALANCE` when `shortfallVnd` > 0 (nothing is paid). Nothing owed is 200 with no items. Audit `ANNUAL_FEE`, `FINE_PAY` (`OK_BALANCE`); a refusal is `BILLS_PAY` `DENIED_INSUFFICIENT_BALANCE` |
| `POST /api/me/topups` | `{ amountVnd }` or `{ settle: true }` | 403 `STEP_UP_REQUIRED` for a tap without PIN (`amr=["card"]`); else 201 `Topup`. Exactly one of the two: `amountVnd` in `10000..2000000`, else 400 `VALIDATION_FAILED`; with `settle` the amount is `shortfallVnd` of the bills (the limits do not apply), 409 `CONFLICT` when nothing is short, and when it is paid the server collects the fee, then the fines oldest first (a debt that grew meanwhile stays owed); valid for 10 min; `qrPayload = "SHELFTAP-TOPUP\|<topupId>\|<amountVnd>"` (simulated string, NOT real VietQR) |
| `GET /api/me/topups/{topupId}` | – | 200 `Topup`; caller's own topup only, else 404 `NOT_FOUND`; reports `EXPIRED` when past `expiresAt` |
| `POST /api/me/fines/{fineId}/pay-from-balance` | – | 403 `STEP_UP_REQUIRED` for a tap without PIN; else 200 `Fine`; caller's own fine only, else 404 `NOT_FOUND`; already paid -> 409 `CONFLICT`; insufficient balance -> 409 `INSUFFICIENT_BALANCE`; audit `FINE_PAY` (`OK_BALANCE`) |
| `POST /api/reservations` | `{ titleId, expect?: "SHELF" }` | 201 `Reservation`. By the copies free on the shelf (`copiesAvailable`, `SPEC.md` §6.3): **0** queues (`WAITING`); **1 or more** is a shelf hold: `READY` at once with `fromShelf` true, one copy held, `holdUntil` = now + `shelftap.loan.shelf-hold` (default 48 hours). A shelf hold needs `identityVerified` (403 `IDENTITY_NOT_VERIFIED`) and stays within the limit (409 `HOLD_LIMIT_REACHED`). **`expect: "SHELF"`** says the member confirmed taking a copy from the shelf: if none is free when the server decides (under the row lock, so two members never get the same copy), the answer is 409 `COPY_TAKEN` and nothing is created; without `expect` the reservation queues. Another value of `expect` is 400 `VALIDATION_FAILED`. Also 409 `ALREADY_RESERVED`, 403 `FORBIDDEN` for a suspended member, 404 `NOT_FOUND` for an unknown title. Audit `RESERVE` (`OK` queued, `OK_SHELF` shelf hold) |
| `DELETE /api/reservations/{reservationId}` | – | 204 |

While `mustChangePassword` is true, every member endpoint except `GET /api/me`, `POST /api/me/password/code`, `POST /api/me/password` and logout answers 403 `PASSWORD_CHANGE_REQUIRED` for password-login tokens (`amr=pwd`). For a card-login token (`amr=card`), `PASSWORD_CHANGE_REQUIRED` does **not** apply to `GET /api/me`, `GET /api/me/loans`, `GET /api/me/fines`, `POST /api/loans`, `POST /api/loans/{loanId}/renew`, `GET /api/me/wallet`, `GET /api/me/bills`, `POST /api/me/bills/pay`, `/api/me/topups/**`, `POST /api/me/fines/{fineId}/pay-from-balance`, and `POST /api/me/card/blocked`, and for `POST /api/me/returns` only when `amr` contains `pin`: the app password is separate from the card PIN. Note that at the server, a plain card-login token proves possession of the card only (C7); verifying the card PIN is enforced by the `CARD_PIN` signature (`amr` `["card","pin"]`). `GET /api/me/history` and `PUT /api/me/privacy` still answer 403 `STEP_UP_REQUIRED` for `amr=card`, with or without PIN (a PIN is not a password).

A card-login session proves possession of the card only (at the server), so `GET /api/me/history` and `PUT /api/me/privacy` answer 403 `STEP_UP_REQUIRED` when the token has `amr=card`. They also answer it when the password login behind the token is older than 15 minutes (`shelftap.auth.step-up-age`; the token's `auth_time` claim, RFC 9068, is the time of the login and a token refresh keeps it), and so do `DELETE /api/me/sessions/{id}`, `DELETE /api/me/sessions` and the account endpoints that erase or export personal data. Reading history is personal data that this project protects at the sensitive level by choice (assessed against NĐ 356/2025/NĐ-CP Điều 4 khoản 1, access limits per khoản 2). The app then asks for a password login.

### Gate (device key)

| Method, path | Header | 2xx |
|---|---|---|
| `GET /api/gate/{tagId}` | `X-Gate-Key` | 200 `{ tagId, onLoan (bool) }` |

The gate has its own rate-limit bucket (see Conventions). A wrong or missing key is 403 `FORBIDDEN`; its audit row (`GATE_CHECK`, `BAD_KEY`) is written at most once a minute per client address, so a flood cannot grow the log.

### Staff (role `LIBRARIAN` or `ADMIN`; the desktop app uses these)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/staff/login` | `{ username, password, deviceId }` | 200 `TokenPair` (refresh token bound to `deviceId` like a member's; staff then use the same `POST /api/auth/refresh` and `POST /api/auth/logout` as members; `mustChangePassword` is true for an account that has to change its password first; a browser adds the cookie-mode header, see above) |
| `POST /api/staff/reauth` | `{ password }` | 200 `AccessToken`: the same session (`sid`), with a fresh `auth_time`, for the actions below that need a login no older than 5 minutes (`shelftap.auth.staff-step-up-age`). A wrong password is 401 `INVALID_CREDENTIALS` and counts toward the lockout like a login. Audit `STAFF_REAUTH` |
| `POST /api/staff/me/password` | `{ currentPassword, newPassword }` | 204; `newPassword` 8 to 128 characters and the same policy as a member's (400 `PASSWORD_TOO_WEAK`), different from the current one; a wrong current password is 401 `INVALID_CREDENTIALS` (counted by the lockout). Clears `mustChangePassword` and ends every other session of the account. Audit `STAFF_PASSWORD_CHANGE` |

**Fresh login required (5 minutes).** These routes answer 403 `STEP_UP_REQUIRED` unless the access token's `auth_time` is at most 5 minutes old: `POST /api/staff`, `PUT /api/staff/{staffId}`, `POST /api/staff/{staffId}/password`, `POST /api/members/{memberId}/password`, `POST /api/cards`, `PUT /api/cards/{cardId}/public-key`, `POST /api/members/{memberId}/wallet/cash-topup`, `POST /api/members/{memberId}/wallet/refund`, `DELETE /api/members/{memberId}`. The client then asks for the password, calls `POST /api/staff/reauth` and repeats the request. A token refresh keeps the original `auth_time`; only a login or `reauth` renews it.

**Forced password change.** A staff account created by `POST /api/staff` has `mustChangePassword = true` (a password an admin sets with `POST /api/staff/{staffId}/password` clears it instead). While it is set, the account can only call `GET /api/staff/me`, `POST /api/staff/me/password` and `/api/auth/*`; every other route answers 403 `PASSWORD_CHANGE_REQUIRED`.
| `PUT /api/members/{memberId}/status` | `{ status: ACTIVE | SUSPENDED }` | 204; suspending ends every session of the member at once (refresh tokens revoked, access tokens refused). A suspended member can still log in (to see fines, and the library desk can talk to them) but cannot borrow, renew or reserve (`FORBIDDEN`). 404 `NOT_FOUND` for an unknown member |
| `GET /api/members/{memberId}/sessions` | – | 200 `[SessionItem]` (`current` is always false); 404 `NOT_FOUND` for an unknown member |
| `DELETE /api/members/{memberId}/sessions` | – | 204; ends every session of the member (a lost phone, a shared device left signed in); the audit log records the staff account. 404 `NOT_FOUND` for an unknown member |
| `POST /api/members` | `{ fullName, email, dateOfBirth, cccd, phone, discounts?, memberType?, initialPassword }` (`email` required and valid; `discounts` wins; without it `memberType` is read, `STUDENT`, `STAFF` or `PUBLIC` = none; one of the two is required, else 400 `VALIDATION_FAILED`) | 201 `{ memberId, emailSent (bool) }`: the server mails the email address the initial password and that it must be changed at first login; `emailSent` false means the mail failed (not an error: give the password to the member yourself); the member is created with `identityVerified` true; `initialPassword` is 8 to 128 characters and passes the same policy as `POST /api/me/password` (400 `VALIDATION_FAILED` too short, 400 `PASSWORD_TOO_WEAK`); starts with `mustChangePassword = true`, `balanceVnd = 0`, `feePaidUntil = createdAt + 1 year` (first year paid at desk registration) |
| `POST /api/cards` | `{ memberId }` | needs a fresh login; 201 `{ cardId, adminKey }` (`adminKey` = first 16 bytes of `HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)`) |
| `PUT /api/cards/{cardId}/public-key` | `{ modulus, exponent }` | needs a fresh login; 204; write-once: the same key again is 204, a different key is 409 `KEY_ALREADY_REGISTERED` |
| `PUT /api/cards/{cardId}/status` | `{ status }` | 204; leaving `ACTIVE` revokes every refresh token issued from that card's logins |
| `GET /api/members?q=&page=0&size=20` | – | 200 `Page<MemberSummary>`; `q` matches part of the name or email (case-insensitive), a whole phone number, 12-digit CCCD, member id or card id (`matchedBy` `PROFILE` or `CARD`), and a book of the member's **open** loans (`LOAN`) and reservations (`RESERVATION`): ticket code, barcode, tag id, ISBN, or title from 3 characters. Direct matches come before book matches, each group ordered by name. Closed loans never match. A page with book matches is audited `TICKETS_VIEW` (target `members`); `q` is never logged. Empty `q` lists everyone; `size` max 50 (larger is capped), `q` max 100 chars; a negative `page`, `size` below 1 or a longer `q` is 400 `VALIDATION_FAILED` |
| `GET /api/members/{memberId}` | – | 200 `MemberDetail`; 404 `NOT_FOUND` for an unknown id; a `memberId` that is not a UUID is 400 `VALIDATION_FAILED` |
| `GET /api/members/{memberId}/bills` | – | 200 `Bills`; 404 `NOT_FOUND`. Audit `MEMBER_BILLS_VIEW` |
| `GET /api/members/{memberId}/payments?page=0&size=20` | – | 200 `Page<Payment>`, newest first: the wallet ledger together with the fines paid in cash at the desk, which have no ledger row (`method` `CASH`, `effect` `NONE`); `size` max 50; 404 `NOT_FOUND`. Audit `MEMBER_PAYMENTS_VIEW` |
| `POST /api/members/{memberId}/wallet/refund` | `{ amountVnd }` | needs a fresh login; 200 `Wallet`: the balance paid back in cash, `amountVnd` in `1..balance` (below 1 is 400 `VALIDATION_FAILED`, above the balance 409 `INSUFFICIENT_BALANCE`), ledger kind `REFUND_CASH`. Audit `WALLET_REFUND` |
| `GET /api/members/{memberId}/loans` | – | 200 `[Loan]`, current open loans only (`returnedAt` is null); 404 `NOT_FOUND` for an unknown member. Audit `MEMBER_LOANS_VIEW` |
| `GET /api/members/{memberId}/fines` | – | 200 `[Fine]`, newest first; 404 `NOT_FOUND` for an unknown member. Audit `MEMBER_FINES_VIEW` |
| `GET /api/members/{memberId}/wallet` | – | 200 `Wallet`, 20 newest transactions; 404 `NOT_FOUND` for an unknown member. Audit `MEMBER_WALLET_VIEW` |
| `POST /api/members/{memberId}/wallet/cash-topup` | `{ amountVnd }` | needs a fresh login; 200 `Wallet`; `amountVnd` in `10000..2000000`, else 400 `VALIDATION_FAILED`; credits wallet, triggers annual fee check if due. Audit `WALLET_CASH_TOPUP` |
| `POST /api/desk/loans` | `{ memberId, tagId }` | 201 `Loan`; applies the exact same server checkout policy as `POST /api/loans` (so also 403 `IDENTITY_NOT_VERIFIED`, and the hold swap). Audit `LOAN_OUT` |
| `POST /api/desk/returns` | `{ tagId?, barcode? }` (exactly one) | 200 `ReturnResult` (`{ loan, fine \| null, held, heldFor }`); accrues overdue fine and promotes the next reservation to `READY`: then `held` is true and `heldFor` names the member the copy is now held for, so the desk puts it on the holds shelf, not back on the open shelf; no open loan for that copy is 404 `NOT_FOUND`; malformed `tagId`, blank/long `barcode`, or sending both/neither is 400 `VALIDATION_FAILED`. Audit `LOAN_RETURN` |
| `GET /api/desk/holds` | – | 200 `[HoldRow]`: copies held for a `READY` reservation and not yet picked up, `holdUntil` ascending (`holdUntil` = `readyAt` + `shelftap.loan.reservation-hold`, default 3 days, or + `shelftap.loan.shelf-hold`, default 48 hours, for a shelf hold: `fromShelf` true, fetch the copy from `shelf`). `onHoldsShelf` tells whether the copy is already on the holds shelf. Only `READY` holds: who is still waiting is not shown. Audit `HOLDS_VIEW` |
| `GET /api/desk/holds/to-clear` | – | 200 `[ToClearRow]`: `LENDABLE` copies still marked on the holds shelf (`holds_shelf_at` set) with no `READY` reservation holding them and not on loan, oldest first. No member data. Audit `HOLDS_VIEW` |
| `GET /api/desk/lookup?code=<scanned text>` | – | 200 `DeskLookup` (no member data). `code` is trimmed (1..40 chars, else 400 `VALIDATION_FAILED`), matched as a tag id (upper-cased, 14 or 16 hex), else a copy barcode (trimmed), else an ISBN (10 or 13 digits, hyphens stripped, `copy` null); 404 `NOT_FOUND` otherwise. `belongs`: `READER` (on loan), `OFF_SHELF` (not `LENDABLE`), `HOLDS_SHELF` (held by a `READY` reservation), else `OPEN_SHELF` |
| `POST /api/desk/exit-check` | `{ code }` | 200 `ExitCheck` (no member data). `code` matches a tag id (upper-cased) else a copy barcode (trimmed); 404 `NOT_FOUND` for an unknown code. The staff token authorises it: the gate key never goes into the phone. Audit `EXIT_CHECK` (target `copyId`, outcome `ON_LOAN` or `NOT_ON_LOAN`) |
| `POST /api/desk/holds-shelf` | `{ code }` | 200 `HoldRow`. Marks the copy as physically on the holds shelf (`holds_shelf_at`). If the copy has a `READY` hold, sets `holds_shelf_at` (repeat is 200 with no change). If the copy is free and its title has a `READY` `fromShelf` hold whose copy is not staged, moves the earliest-deadline such hold to this copy and sets `holds_shelf_at` (the copy left behind stays on the open shelf). `readyAt` is never touched. 409 `CONFLICT` otherwise, including when the copy is on loan or not `LENDABLE`. Audit `HOLD_SHELVE` (target `copyId`) |
| `POST /api/desk/open-shelf` | `{ code }` | 200 `DeskCopy`. Clears `holds_shelf_at` (repeat is 200). 409 `CONFLICT` while a `READY` reservation holds this copy. Audit `HOLD_UNSHELVE` (target `copyId`) |
| `POST /api/fines/{fineId}/pay` | – | 200 `Fine` with `paidAt` set; unknown `fineId` is 404 `NOT_FOUND`; already paid is 409 `CONFLICT`. Audit `FINE_PAY` |
| `POST /api/cards/{cardId}/admin-response` | `{ challenge }` (the 16 bytes C4 GET CHALLENGE returned) | 200 `{ response }` = `AES-128-ECB(K_admin, challenge)`, the data for C4 ADMIN AUTH; for unlocking a blocked card or other admin work on the card. Card must be `ACTIVE` or `BLOCKED`, otherwise 403 `CARD_NOT_ACTIVE`; unknown card 404 `NOT_FOUND`; malformed `cardId` or a challenge that is not 16 bytes 400 `VALIDATION_FAILED` |
| `GET /api/staff/me` | – | 200 `StaffMe` (the caller, role read from the database, with `mustChangePassword`) |
| `PUT /api/members/{memberId}` | `{ fullName, email, dateOfBirth, cccd, phone, discounts?, memberType? }` (as for `POST /api/members`: `discounts` replaces the whole set) | 200 `MemberDetail`; same validation as `POST /api/members` (400 `VALIDATION_FAILED`); another member's email or CCCD is 409 `CONFLICT`; 404 `NOT_FOUND`. Status, wallet and fee date are not editable here. Saving sets `identityVerified` true (this is how a member who registered in the app is verified at the desk: the desk checks the ID and fills date of birth, cccd and phone). Audit `MEMBER_EDIT` (no values in the row) |
| `GET /api/fines?status=UNPAID\|PAID\|ALL&page=0&size=20` | – | 200 `Page<FineRow>`, default `UNPAID`; unpaid first, then newest assessed; `size` max 50 (larger is capped); an unknown `status`, a negative `page` or `size` below 1 is 400 `VALIDATION_FAILED`. Audit `FINES_VIEW` |
| `GET /api/reports/overdue` | – | 200 `[OverdueRow]`: open loans past `dueAt`, `dueAt` ascending. Audit `REPORT_VIEW` |
| `GET /api/reports/popular?days=30&limit=10` | – | 200 `[PopularRow]`: loans whose `outAt` is in the last `days`, per title, most loans first (ties by title). `days` 1..365 and `limit` 1..100, else 400 `VALIDATION_FAILED`. Audit `REPORT_VIEW` |
| `GET /api/reports/active-members?days=30&limit=20` | – | 200 `[ActiveRow]`, same window and ranges as `popular`. Counts only loans still linked to a member: returned loans of a member with reading history off are anonymised, so such a member is undercounted. Audit `REPORT_VIEW` |
| `GET /api/policy` | – | 200 `Policy`, read-only: `shelftap.loan.*` and `shelftap.fees.annual.*` as the server runs with them. Editing policy is not an API (SPEC §6.2: set in config) |

### Tickets, the borrowing record (role `LIBRARIAN` or `ADMIN`; `SPEC.md` §6.4)

A ticket (phiếu mượn) is the record a reservation or a loan carries. Its `status` is **derived** from that reservation or loan, never stored: `WAITING` / `READY` / `CANCELLED` / `EXPIRED` from the reservation, `BORROWED` / `RETURNED` / `LOST` (the desk resolved it as lost) from the loan. Reserving creates the ticket at once (`source` `RESERVATION`). A checkout from the phone, the kiosk or the desk serves the member's reservation ticket for that title if there is one (the ticket then carries the loan), else creates one (`SELF` or `DESK`). `WAITING`, `READY` and `BORROWED` are **open**; the others are **closed**. A closed ticket is found only by its exact code (or id) and has `memberId` and `memberName` null: staff never see reading history.

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/desk/tickets?q=&status=OPEN&memberId=&titleId=&page=0&size=20` | – | 200 `Page<Ticket>`. `status`: `OPEN` (default), `WAITING`, `READY`, `BORROWED`, `OVERDUE` (borrowed and past `dueAt`), `REPORTED` (borrowed with an `OPEN` report, oldest report first). Empty `q`: open tickets only; `READY` ordered by `holdUntil`, `OVERDUE` by `dueAt`, else newest first. `q` matches: ticket code (`PM-000123`, `pm123`), member id, name, phone, CCCD, card id, title, ISBN, barcode, tag id. A closed ticket is returned only for its exact code with `status` `OPEN` and no `memberId`. `size` max 50, `q` max 100; an unknown `status` or a value out of range is 400 `VALIDATION_FAILED`. Audit `TICKETS_VIEW` |
| `GET /api/desk/tickets/{ticketId}` | – | 200 `Ticket` (same privacy rule); 404 `NOT_FOUND`. Audit `TICKETS_VIEW` |
| `POST /api/desk/tickets/check` | `{ memberId?, copyId?, ticketId?, dueDate? }` | 200 `TicketCheck`: **every** reason a loan would be refused, not only the first; nothing is written. With `ticketId` the member (and, for `READY`, the copy) come from the ticket. It is the same check the checkout runs, so the two cannot disagree. 404 `NOT_FOUND` for an unknown id; 409 `CONFLICT` for a ticket that is not `WAITING` or `READY`; 400 `VALIDATION_FAILED` when `memberId` or `copyId` contradict the ticket. Audit `TICKETS_VIEW` |
| `POST /api/desk/tickets` | `{ memberId, copyId, dueDate? }` | 201 `Ticket`, `BORROWED`: the book is handed over now. Works for a copy without an NFC tag. Same policy and errors as `POST /api/loans`. Audit `TICKET_CREATE`, `LOAN_OUT` |
| `POST /api/desk/tickets/{ticketId}/hand-over` | `{ copyId?, dueDate? }` | 200 `Ticket`, now `BORROWED`. `READY` uses the held copy unless `copyId` names another copy of the title; `WAITING` needs a `copyId` that is free (else 400 `VALIDATION_FAILED`, as for a copy of another title). Same policy and errors as `POST /api/loans`; 409 `CONFLICT` for a ticket that is not `WAITING` or `READY` (also the loser of two desks handing over at once). Audit `TICKET_HANDOVER`, `LOAN_OUT` |
| `POST /api/desk/tickets/{ticketId}/return` | – | 200 `ReturnResult` as `POST /api/desk/returns`; 409 `CONFLICT` for a ticket that is not `BORROWED`. Audit `LOAN_RETURN` |
| `POST /api/desk/tickets/{ticketId}/cancel` | – | 204: cancels the reservation (a held copy goes to the next waiter); 409 `CONFLICT` for a borrowed or closed ticket. Audit `TICKET_CANCEL`, `RESERVE_CANCEL` |
| `POST /api/desk/tickets/{ticketId}/resolve` | `{ outcome: LOST \| DAMAGED_MAJOR \| DAMAGED_MINOR \| DISMISS, chargeVnd? }` | 200 `ResolveResult`. Every `BORROWED` ticket, with or without a report; any other 409 `CONFLICT` (also the loser of two desks). See "Lost and damaged books". Audit `TICKET_RESOLVE` (the outcome), and `LOAN_RETURN` when the loan closes |

`dueDate` is a date from tomorrow to today + `loanDays` (library zone); absent means today + `loanDays`; outside is 400 `VALIDATION_FAILED` (`check` reports it under `date`, with `until` = the latest date allowed).

**`Problem` fields.** `amountVnd`: the fee due (`MEMBERSHIP_FEE_DUE`) or the sum of unpaid fines (`UNPAID_FINE`). `count`: books overdue (`OVERDUE_LOAN`) or on loan (`LOAN_LIMIT_REACHED`, with `limit`). `until`: `feePaidUntil` (`MEMBERSHIP_FEE_DUE`), the oldest due date (`OVERDUE_LOAN`), the end of the other member's hold (`RESERVED_BY_OTHER`), all as dates in the library zone. Unused fields are null.

### Lost and damaged books (`SPEC.md` §6.5)

A **report** says that a book on loan is lost or damaged. It opens with one tap of the member, or by itself: the hourly maintenance run gives a `LOST` report with source `SYSTEM` to a loan more than `shelftap.loan.suspect-lost-after` (default `P30D`) overdue, once per loan, ever. A loan has at most one `OPEN` report. A report has no member and no free text. Any return closes it. A report never charges anything: a librarian always decides.

**The decision** (`POST /api/desk/tickets/{ticketId}/resolve`, one transaction):

| `outcome` | loan | copy | suggested charge |
|---|---|---|---|
| `LOST` | closed, ticket status `LOST` | `LOST` | the price |
| `DAMAGED_MAJOR` | closed | `WITHDRAWN` | the price |
| `DAMAGED_MINOR` | closed | stays `LENDABLE`, goes to the next reservation like a return (`held`, `heldFor`) | `minor-damage-percent` of the price, rounded to 1000 |
| `DISMISS` | goes on | unchanged | none; only the report closes (without a report nothing changes) |

The price is the title's `replacementPriceVnd`, else `shelftap.loan.replacement-default-vnd` (150000); `minor-damage-percent` is 30. `chargeVnd` is 0..10000000, absent = the suggested amount, 0 = no charge; it is ignored for `DISMISS`. The overdue fine is recorded as at a return; for `LOST` with a `MEMBER` report the overdue days stop at `reportedAt`. The charge is a `Fine` of kind `LOST` or `DAMAGED`, so it blocks lending, is listed in the bills and is paid like any fine; a loan can have an overdue fine and a charge. The member gets a mail with the decision and the amounts, without the book's title; a mail failure does not undo the decision.

**Found again** (`POST /api/desk/copies/{copyId}/found`, role `LIBRARIAN` or `ADMIN`; 200 `{ copy: CopyItem, voidedVnd, refundedVnd }`; 404 `NOT_FOUND`, 409 `CONFLICT` for a copy that is not `LOST`): the copy is `LENDABLE` and offered to the next reservation. When the copy's last loan was closed as lost, an unpaid `LOST` charge is deleted (`voidedVnd`; the audit log keeps the event) and a paid one is credited to the member's balance (`refundedVnd`; ledger kind `CHARGE_REFUND`, payment `REFUND` / `BALANCE` / `CREDIT`), never twice. The overdue fine stays. `PUT /api/copies/{copyId}` from `LOST` to `LENDABLE` does the same. Once retention or "history off" has unlinked the loan nothing leads from the copy to the member: `refundedVnd` is 0 and the desk refunds by hand. Audit `COPY_FOUND`.

`LOAN_REPORT` and `LOAN_REPORT_WITHDRAW` rows, and the request log rows of the two report routes, are the member's reading: they lose actor, IP and device like the loan rows.

### Desk title search (role `LIBRARIAN` or `ADMIN`)

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/desk/titles?q=&page=0&size=20` | – | 200 `Page<DeskTitle>`. `q` matches title, author, ISBN (`TITLE`), title id (`TITLE`), barcode, tag id, shelf (`COPY`), ticket code (`TICKET`), and a member (name, phone, CCCD, card id) through **open** tickets (`MEMBER`). Empty `q` lists every title, `matchedBy` null. Ordered in that order of match, then by title. `size` max 50, `q` max 100. A page with a `MEMBER` match is audited `TICKETS_VIEW` (target `titles`) |

Issuing a new card (`POST /api/cards`) revokes the member's other `ACTIVE` and `BLOCKED` cards.

`K_admin` leaves the server once, in the `POST /api/cards` answer, so the desk can write it into the blank card (`smart-card/card-spec.md` §8). After that the server derives it again from `K_master` for each admin response, never stores it and never returns it. Every admin-response request with a well-formed `cardId` and challenge writes an audit row (`CARD_ADMIN_AUTH`, outcome `OK`, `NOT_FOUND` or `CARD_<status>`), denials included. The audit log also records every card issue (`CARD_ISSUE`), every status change (`CARD_STATUS`, including the revocations a new issue causes), every public-key write (`CARD_KEY`), every member registration, detail read, loans read, fines read and wallet read (`MEMBER_REGISTER`, `MEMBER_VIEW`, `MEMBER_LOANS_VIEW`, `MEMBER_FINES_VIEW`, `MEMBER_WALLET_VIEW`), every desk checkout and return (`LOAN_OUT`, `LOAN_RETURN`), every fine payment (`FINE_PAY`), and every wallet top-up and annual fee deduction (`WALLET_QR_TOPUP`, `WALLET_CASH_TOPUP`, `ANNUAL_FEE`). A read that a page refreshes on a timer must not flood the log: a `*_VIEW` row with the same actor, action and target as one written in the last 5 minutes is not written again. Rows for anything that changes data are never skipped. No endpoint takes or stores a PIN: the PIN lives only on the card (`smart-card/card-spec.md` §3).

### Catalog admin (role `LIBRARIAN` or `ADMIN`)

`GET /api/titles` and `GET /api/titles/{titleId}` stay public; the verbs below need a staff token (no token is 401, a member token is 403 `FORBIDDEN`). Every edit changes the catalog snapshot version (`GET /api/catalog`).

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/titles` | `TitleInput` | 201 `TitleDetail`; 409 `CONFLICT` for a duplicate ISBN; 400 `VALIDATION_FAILED`: `isbn` 10..17 of digits, `X` and `-` (stored upper case), `title` max 300, 1..20 `authors` (max 200 chars each), up to 20 `subjects` (max 100), `coverUrl` null or `https://` max 500 (plain `http` is refused: a cover is fetched by every member's phone and browser). Audit `TITLE_CREATE` |
| `PUT /api/titles/{titleId}` | `TitleInput` | 200 `TitleDetail` (whole record replaced); 404 `NOT_FOUND`; 409 `CONFLICT` for another title's ISBN. Audit `TITLE_EDIT` |
| `DELETE /api/titles/{titleId}` | – | 204; 404 `NOT_FOUND`; 409 `CONFLICT` while the title has any copy (also a reservation: its row points at the title). Audit `TITLE_DELETE` |
| `GET /api/titles/{titleId}/copies` | – | 200 `[CopyItem]` ordered by barcode; 404 `NOT_FOUND` |
| `POST /api/titles/{titleId}/copies` | `{ barcode?, tagId?, shelf? }` | 201 `CopyItem` (status `LENDABLE`; if a member is waiting for the title, the new copy is held for the oldest reservation at once, which turns `READY`); `barcode` optional, max 40 (absent or blank generates `ST-000123` from a sequence, skipping taken ones), `tagId` 14 or 16 uppercase hex or null (a copy may be shelved before its tag is encoded), `shelf` max 30 (blank is null); 404 `NOT_FOUND`; 409 `CONFLICT` for a barcode or tag already on another copy; 400 `VALIDATION_FAILED` (bad `tagId`). Audit `COPY_CREATE` |
| `PUT /api/copies/{copyId}` | `{ barcode, tagId, shelf, status }` | 200 `CopyItem`; `LOST` to `LENDABLE` also does what "found again" does (see "Lost and damaged books"); any status other than `LENDABLE` clears `holds_shelf_at`; `tagId` and `shelf` null clear the value; `status` is `LENDABLE`, `WITHDRAWN` or `LOST`; 404 `NOT_FOUND`; 409 `CONFLICT` for a duplicate barcode or tag, or for a status other than `LENDABLE` while the copy is on loan (`onLoan`). Audit `COPY_EDIT` |
| `PUT /api/copies/{copyId}/tag` | `{ tagId, replace?: bool }` | 200 `CopyItem`. Enrols or replaces a copy's NFC sticker UID (14 or 16 uppercase hex). Same tag again is 200. 404 `NOT_FOUND`; 409 `CONFLICT` when the tag is on another copy, when this copy has a different tag and `replace` is not true, or when the copy is on loan (a loaned tag moved to another book would pass the exit check). Audit `COPY_TAG` (target `copyId`) |

Copies are never deleted (loans point at them); withdraw one with `status = WITHDRAWN`.

Reservations follow the copies: a copy that becomes free (a return, a new copy, a copy set back to `LENDABLE`, a hold that is cancelled or expires) is held for the oldest `WAITING` reservation of its title. A held copy set to `WITHDRAWN` or `LOST` releases its reservation, which goes back to `WAITING` at its old place in the queue and takes another free copy if there is one. The hourly maintenance run does the same for any free copy a waiting reservation missed. Audit `RESERVE_READY` / `RESERVE_RELEASE`. A shelf hold whose copy another member borrows at the shelf moves to a free copy of the title (hold swap, see `POST /api/loans`; `GET /api/desk/holds` then lists the new copy). A shelf hold whose copy is set to `WITHDRAWN` or `LOST` becomes a queued reservation (`fromShelf` false; it is cancelled instead if the member already queues for the title). A shelf hold that expires (`RESERVE_EXPIRE`) or is cancelled frees its copy the same way: it goes back on the open shelf, or to a waiting reservation if one has appeared.

### Staff accounts (role `ADMIN` only; a `LIBRARIAN` token gets 403 `FORBIDDEN`)

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/staff` | – | 200 `[StaffItem]` ordered by username |
| `POST /api/staff` | `{ username, email, password, role }` | needs a fresh login; 201 `StaffItem` + `{ emailSent (bool) }`; `email` is required, valid, and unique among staff (case-insensitive, 409 `CONFLICT`); the server mails the email address the username and the password (`emailSent` false = mail failed, give the password over yourself). (active, `mustChangePassword` set, so the new person changes the password at first login); `username` 3..50 of letters, digits, `.`, `_`, `-`; `password` 8..128 and the same policy as `POST /api/me/password` (400 `PASSWORD_TOO_WEAK`; the username counts as a context word); 409 `CONFLICT` for a username in use (case-insensitive). Audit `STAFF_CREATE` |
| `PUT /api/staff/{staffId}` | `{ role, active }` | needs a fresh login; 200 `StaffItem`; 404 `NOT_FOUND`; 409 `CONFLICT` when the caller demotes or deactivates its own account. A deactivation or a role change ends every session of that account (an access token carries the role, so it is refused at once). Audit `STAFF_EDIT` |
| `POST /api/members/{memberId}/password` | `{ password }` | needs a fresh login; 204; sets the member's password. Any non-blank password of at most 128 characters: an admin-set password skips the password policy (length minimum, blocklist, patterns, context words) and the 10-day rule, an owner decision for the demo (`security/README.md`); 400 `VALIDATION_FAILED` for a blank or longer one. Clears `mustChangePassword` and the login lockout, ends every session and trusted device of the member (like `DELETE /api/members/{memberId}/sessions`), leaves `passwordChangedAt` as it is (the member's own next change is not delayed), sends no mail; 404 `NOT_FOUND`. Audit `MEMBER_PASSWORD` |
| `DELETE /api/members/{memberId}` | – | needs a fresh login; 204; removes a member account the way `POST /api/me/erasure` does (same refusal, 409 `ACCOUNT_HAS_OPEN_ITEMS` while a book is out, a fine is unpaid, or the wallet has a balance or any ledger row; same removal: returned loans anonymised, reservations cancelled, cards and sessions gone), without the member's password; 404 `NOT_FOUND`. Audit `MEMBER_DELETE` (actor = the admin) |
| `POST /api/staff/{staffId}/password` | `{ password }` | needs a fresh login; 204; Any non-blank password of at most 128 characters: an admin-set password skips the password policy (length minimum, blocklist, patterns, context words) and the 10-day rule, an owner decision for the demo (`security/README.md`); 400 `VALIDATION_FAILED` for a blank or longer one; clears `mustChangePassword` on that account, so the new password works as it is; ends every session of that account (the caller's own too, when it resets itself); 404 `NOT_FOUND`. Audit `STAFF_PASSWORD` |

### Request log (role `ADMIN` only; the staff web portal's **Nhật ký** page reads it)

The server records every `/api/**` request, except `GET /api/admin/request-log` itself: time, method, route, status, error `code`, duration, who (the signed-in member or staff account; on a successful login, the account that signed in), device and client address. It never records a body, a query string, a path value or a header other than `X-Device-Id`. `route` is the route template (`/api/titles/{titleId}`, never the id), or `(unmatched)` when no route matches, so no title, loan or tag id reaches the log (reading history is sensitive personal data). For the same reason the rows of borrowing, renewing, returning and reserving (`POST /api/loans`, `POST /api/loans/{loanId}/renew`, `POST /api/me/returns`, `POST /api/reservations`, `DELETE /api/reservations/{reservationId}`, `POST` and `DELETE /api/me/loans/{loanId}/report`) carry no actor, device or address for a member whose history is off, and lose them when the member turns history off or erases the account. Rows are written in batches about a second after the request; they are deleted after `shelftap.request-log.retention` (default `P30D`) by the hourly maintenance run.

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/admin/request-log?memberId=&staffId=&deviceId=&route=&errorCode=&status=&from=&to=&before=&limit=50` | – | 200 `{ items [RequestLogRow], nextBefore (number|null) }`, newest first. Every filter is optional: `memberId`, `staffId` (UUIDs), `deviceId` and `errorCode` (exact), `route` (part of the route, case-insensitive), `status` (number), `from` and `to` (ISO-8601 instants, both inclusive), `before` (only rows with a smaller `id`: pass `nextBefore` to load more; null = no more), `limit` 1..200, default 50. A value of the wrong type or out of range is 400 `VALIDATION_FAILED`. Audit `REQUEST_LOG_VIEW` |

```
RequestLogRow   { id (number), at (instant), method, route, status (number), errorCode (string|null), durationMs (number), actorType ("MEMBER"|"STAFF"|null), actorId (UUID|null), actorName (string|null: the member's full name or the staff username), deviceId (string|null: of the session, else the X-Device-Id header), deviceName (string|null), ip (string|null) }
```

### API docs (role `ADMIN` only; the staff web portal's **API** page reads it)

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/docs/openapi.json` | – | 200 OpenAPI 3 document generated from the controllers (springdoc, JSON only, no UI), so it follows the code. Title `ShelfTap API`, one relative server `/`, a global `bearerJwt` scheme. No token → 401 `TOKEN_INVALID`, a `LIBRARIAN` or `MEMBER` token → 403 `FORBIDDEN`. Routes the security chain leaves open (`PublicRoutes`, the same list `SecurityConfig` permits) carry an empty `security` list, so the page shows them as no login; every other operation keeps the global bearer. A view only: this file stays the contract. Routes of profile `dev` appear only while it is active |

### Dev only (`@Profile("dev")`; not registered outside profile `dev`: the route does not exist and the security chain denies it with 401/403)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/dev/topups/{topupId}/confirm` | – | 200 `Topup`; simulates the bank transfer of the member's own QR. Needs a `MEMBER` token whose subject owns the top-up (another member's id is 404 `NOT_FOUND`) and `amr` with `pwd` or `pin` (403 `STEP_UP_REQUIRED` for a tap without PIN). Idempotent: calling a second time on a `PAID` topup returns 200 without crediting again; an `EXPIRED` topup answers 409 `CONFLICT`. A member may credit at most `shelftap.wallet.dev-topup-daily-cap` (default 5 000 000 VND) a day this way (library calendar day, paid top-ups); beyond it 409 `CONFLICT`. Triggers annual fee check if due. The server logs a WARN at startup while profile `dev` is active. **Production note:** a real deployment must replace this with an HMAC-signed payment-gateway webhook. |

## Closed reservations

A `FULFILLED`, `CANCELLED` or `EXPIRED` reservation is reading data. With history off the member's closed reservations are deleted when the switch is turned off, and each one as soon as it closes afterwards (so a repeated `DELETE /api/reservations/{reservationId}` then answers 404). The maintenance run deletes every closed reservation placed longer ago than `shelftap.privacy.history-retention`. The ticket of a cancelled or expired reservation goes with it; the ticket of a fulfilled one belongs to the loan and stays.

## Loan & annual fee policy

- **Reservations** (`shelftap.loan.*`, `SPEC.md` §6.3): `reservation-hold` = `P3D` (pickup window of a queued reservation), `shelf-hold` = `P2D` (pickup window of a shelf hold), `max-shelf-holds` = 5 per member; one open reservation per member per title.
- **Loans** (`shelftap.loan.*`, defaults from `SPEC.md` §6.2): 14-day loans, at most 5 at once, 1 renewal when nobody is waiting for the title, a fine per overdue day per book, no new loan while a fine of any kind is unpaid (`UNPAID_FINE`), while a book is out past its due date (`OVERDUE_LOAN`) or while the annual membership fee is past due (`MEMBERSHIP_FEE_DUE`); returns remain allowed. An overdue book's fine is recorded when it comes back; until then `Loan.overdueDays` and `fineDueVnd` show it so far.
- **Annual fees** (`shelftap.fees.*`): base `annual-base-vnd` = 100000 VND/year, less the member's biggest discount, `discount-percent.STUDENT` = 50 and `discount-percent.STAFF` = 100. When `fee_paid_until < today` and `balance_vnd >= annualFeeVnd`, the server deducts `annualFeeVnd`, advances `fee_paid_until` by 1 year (if still before today, sets to `today + 1 year`), writes a `wallet_tx` (`ANNUAL_FEE`), and logs audit `ANNUAL_FEE`. Dates are evaluated in the library time zone (`shelftap.library-zone`, default `Asia/Ho_Chi_Minh`). Checked at these moments: after a password login (`POST /api/auth/login`, which includes the app's password step-up), after `POST /api/cards/{cardId}/auth` in mode `CARD_PIN` only (a plain `CARD` tap proves possession, not that the member agrees to spend, so it never charges), after a successful top-up (QR confirm or desk cash), and in a nightly scheduled job. A login whose balance is short still succeeds and charges nothing.
