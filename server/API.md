# ShelfTap server API (v1, frozen 2026-11-16; additions 2026-12-22: admin-only PIN reset and audit, card-signed payments)

This is the wire contract between `server/` and its clients (`android/` now, `desktop/` later). Change it here first, then on both sides.

## Conventions

- HTTPS only. Dev: `https://localhost:8443`, from the Android emulator `https://10.0.2.2:8443`. No plain HTTP listener.
- JSON in and out, UTF-8. Field names are camelCase, exactly as written here.
- IDs are UUID strings (`titleId`, `loanId`, ...). Exceptions: `cardId` is 16 uppercase hex chars (8 bytes, `smart-card/card-spec.md`), and `tagId` is 16 uppercase hex chars, the bytes of Android `Tag.getId()` for an `NfcV` tag in the order Android returns them, without reversing them.
- Binary fields (`nonce`, `signature`, `modulus`, `exponent`, `adminKey`) are standard Base64 with padding.
- Time: an instant is ISO-8601 UTC (`2026-11-16T10:00:00Z`), a date is `yyyy-MM-dd`. Money is `amountVnd`, an integer.
- Auth: `Authorization: Bearer <accessToken>`. Access tokens are JWTs that live 15 minutes. Refresh tokens are opaque, single use and rotated on every refresh.
- Optional header `X-Device-Integrity: root,emulator,debugger,tampered` (comma list, any subset, or `ok`). The client sends it on login and refresh. The server records it in the audit log and never blocks on it.
- Errors are `application/problem+json`: `{ "type", "title", "status", "detail", "code" }`. Clients branch on `code`, never on `detail`. The server never returns stack traces or SQL.

### Error codes

| code | status | when |
|---|---|---|
| `VALIDATION_FAILED` | 400 | a body or param fails validation |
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
| `CARD_SIGNATURE_REQUIRED` | 403 | a card-login session paid or topped up without the card's signature over that transaction |
| `COPY_NOT_AVAILABLE` | 409 | copy already on loan or not lendable |
| `LOAN_LIMIT_REACHED` | 409 | member has the maximum number of loans |
| `UNPAID_FINE` | 409 | member owes a fine |
| `RENEWAL_NOT_ALLOWED` | 409 | renewal used, overdue, or title reserved by someone else |
| `RESERVED_BY_OTHER` | 409 | copy is held for another member's reservation |
| `ALREADY_RESERVED` | 409 | member already has an open reservation or loan for this title |
| `MEMBERSHIP_FEE_DUE` | 409 | annual membership fee is past due and balance is insufficient (blocks new loans; returns still allowed) |
| `INSUFFICIENT_BALANCE` | 409 | wallet balance is not enough for this payment |
| `TICKET_EXPIRED` | 409 | the pending ticket is older than 30 minutes |
| `CONFLICT` | 409 | action conflicts with current state (e.g. fine already paid) |
| `RATE_LIMITED` | 429 | too many requests; `Retry-After` header set |

## Shapes

```
TokenPair       { accessToken, accessExpiresIn (seconds), refreshToken, mustChangePassword (bool) }
Me              { memberId, fullName, email, memberType, status, historyEnabled (bool), mustChangePassword (bool), balanceVnd (long), feePaidUntil (date), annualFeeVnd (long) }
TitleSummary    { titleId, isbn, title, authors [string], subjects [string], coverUrl (string|null), copiesAvailable (int) }
TitleDetail     TitleSummary + { copiesTotal (int) }
Page<T>         { items [T], page (int, 0-based), size (int), total (long) }
Loan            { loanId, copyId, titleId, title, barcode, outAt, dueAt, returnedAt (null while out), renewals (int), renewable (bool), status: PENDING | BORROWED | RETURNED | CANCELLED | LOST, depositVnd (long), expiresAt (null unless PENDING) }
BookOffer       { tagId, title, barcode, depositVnd, available (bool), reason (null | error code) }
Ticket          { loanId, memberId, memberName (both null on closed tickets and once anonymised: staff never see who read what), title, barcode, tagId, status, depositVnd, requestedAt, outAt, dueAt, returnedAt, expiresAt, overdueDays (int) }
ReturnPreview   { ticket: Ticket, fineVnd (overdue fine so far) }
ReturnResult    { loan: Loan, fine: Fine | null }
HistoryItem     { titleId, title, outAt, returnedAt }
Reservation     { reservationId, titleId, title, placedAt, readyAt (null), status: WAITING | READY | FULFILLED | CANCELLED | EXPIRED }
Fine            { fineId, loanId, amountVnd, paidAt (null while unpaid) }
WalletTx        { txId, amountVnd (positive = credit, negative = debit), kind: TOPUP_QR | TOPUP_CASH | ANNUAL_FEE | FINE_PAYMENT | DEPOSIT_HOLD | DEPOSIT_REFUND, refId (UUID|null), balanceAfter, at }
Wallet          { balanceVnd, feePaidUntil (date), annualFeeVnd, transactions [WalletTx] }   (transactions: 20 most recent)
Topup           { topupId, amountVnd, qrPayload, status: PENDING | PAID | EXPIRED, expiresAt, paidAt (null) }
MemberSummary   { memberId, fullName, email, memberType, status, cccdMasked }
MemberDetail    { memberId, fullName, email, dateOfBirth (date), cccd, phone, memberType, status, mustChangePassword (bool), createdAt, cards [MemberCard] }
MemberCard      { cardId, status, issuedAt, keyRegistered (bool) }
```

Staff views of a member carry no password hash and no reading history (reading history is never exposed to staff). `MemberDetail` still carries no loans: current loans are fetched through a separate audited endpoint (`GET /api/members/{memberId}/loans`, audit `MEMBER_LOANS_VIEW`). `MemberSummary` is what a search list shows, so its national ID is masked: `cccdMasked` is the last 4 digits behind 8 `*` (`********1234`). `MemberDetail` returns the full `cccd`, date of birth and phone because the desk writes exactly these into the card profile (`smart-card/card-spec.md` §6) and compares the card with the record. Every detail read is written to the audit log (`MEMBER_VIEW`), so access to the full record is traceable (Decree 13/2023). `cards` lists every card ever issued to the member, newest first.

`memberType`: `STUDENT | STAFF | PUBLIC`. Member `status`: `ACTIVE | SUSPENDED`. Card status: `ACTIVE | BLOCKED | LOST | REVOKED`.

## Endpoints

### Auth (public)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/auth/login` | `{ email, password, deviceId }` | 200 `TokenPair` |
| `POST /api/auth/refresh` | `{ refreshToken, deviceId }` | 200 `TokenPair` |
| `POST /api/auth/logout` | `{ refreshToken }` | 204; revokes only the presented token's family, other sessions of the member stay valid |

`deviceId` is a UUID the app generates once per install. A refresh token is bound to the `deviceId` it was issued to.

### Card login (public, C7, `smart-card/card-spec.md` §8)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/cards/{cardId}/challenge` | – | 200 `{ nonce }` (32 random bytes, single use, 60 s) |
| `POST /api/cards/{cardId}/auth` | `{ nonce, signature, deviceId }` | 200 `TokenPair` for the card's member |

The server verifies `signature` with `SHA256withRSA` over `cardId (8 raw bytes) ‖ nonce (32 bytes)` against the public key registered for `cardId`, and requires card status `ACTIVE`. A card login proves possession of the card only (no PIN over NFC), so its access token carries `amr: ["card"]`; password logins carry `amr: ["pwd"]`.

### Catalog (public)

| Method, path | 2xx |
|---|---|
| `GET /api/titles?q=&page=0&size=20` | 200 `Page<TitleSummary>`; `q` matches title, author, ISBN, subject; `size` max 50 |
| `GET /api/titles/{titleId}` | 200 `TitleDetail` |

### Member (role `MEMBER`)

| Method, path | Body | 2xx |
|---|---|---|
| `GET /api/me` | – | 200 `Me` |
| `POST /api/me/password` | `{ currentPassword, newPassword }` | 204; revokes every other refresh token of the member |
| `PUT /api/me/privacy` | `{ historyEnabled }` | 200 `Me` |
| `GET /api/me/loans` | – | 200 `[Loan]` (current loans) |
| `GET /api/me/history` | – | 200 `[HistoryItem]` (empty when history is off) |
| `GET /api/me/reservations` | – | 200 `[Reservation]` |
| `GET /api/me/fines` | – | 200 `[Fine]` |
| `GET /api/me/books/{tagId}` | – | 200 `BookOffer`: what the kiosk shows when a book is scanned into the list; unknown tag 404 |
| `POST /api/me/loan-requests` | `{ tagIds [1..5], cardNonce?, cardSignature? }` (card fields required for `amr=card`) | 201 `[Loan]`, all `PENDING`; all or nothing. Holds every deposit; 409 `INSUFFICIENT_BALANCE`, `LOAN_LIMIT_REACHED`, ... as for checkout |
| `POST /api/loans` | `{ tagId }` | 201 `Loan` in `PENDING` (one-book form of the request above, no card signature; same checks and deposit) |
| `POST /api/loans/{loanId}/renew` | – | 200 `Loan` |
| `POST /api/me/card/blocked` | – | 204; resolves `cardId` from the session's refresh-token family (`refresh_token.card_id`), never accepts `cardId` in body; sets card `BLOCKED` if currently `ACTIVE`, revokes tokens of that card, audits `CARD_STATUS` with actor `MEMBER`. Password token (`amr=pwd`) -> 403 `FORBIDDEN` |
| `GET /api/me/wallet` | – | 200 `Wallet` (balance, `feePaidUntil`, `annualFeeVnd`, 20 newest `WalletTx`) |
| `POST /api/me/topups` | `{ amountVnd, cardNonce?, cardSignature? }` (card fields required for `amr=card`, see below) | 201 `Topup`; `amountVnd` in `10000..2000000`, else 400 `VALIDATION_FAILED`; valid for 10 min; `qrPayload = "SHELFTAP-TOPUP\|<topupId>\|<amountVnd>"` (simulated string, NOT real VietQR) |
| `GET /api/me/topups/{topupId}` | – | 200 `Topup`; caller's own topup only, else 404 `NOT_FOUND`; reports `EXPIRED` when past `expiresAt` |
| `POST /api/me/fines/{fineId}/pay-from-balance` | `{ cardNonce?, cardSignature? }` (required for `amr=card`) | 200 `Fine`; caller's own fine only, else 404 `NOT_FOUND`; already paid -> 409 `CONFLICT`; insufficient balance -> 409 `INSUFFICIENT_BALANCE`; audit `FINE_PAY` (`OK_BALANCE`) |
| `POST /api/reservations` | `{ titleId }` | 201 `Reservation` |
| `DELETE /api/reservations/{reservationId}` | – | 204 |

While `mustChangePassword` is true, every member endpoint except `GET /api/me`, `POST /api/me/password` and logout answers 403 `PASSWORD_CHANGE_REQUIRED` for password-login tokens (`amr=pwd`). For a card-login token (`amr=card`), `PASSWORD_CHANGE_REQUIRED` does **not** apply to `GET /api/me`, `GET /api/me/loans`, `GET /api/me/fines`, `POST /api/loans`, `POST /api/loans/{loanId}/renew`, `GET /api/me/books/*`, `POST /api/me/loan-requests`, `GET /api/me/wallet`, `/api/me/topups/**`, `POST /api/me/fines/{fineId}/pay-from-balance`, and `POST /api/me/card/blocked`: the app password is separate from the card PIN. Note that at the server, a card-login token proves possession of the card only (C7); verifying the card PIN is enforced locally by the kiosk and cannot be verified by the server. `GET /api/me/history` and `PUT /api/me/privacy` still answer 403 `STEP_UP_REQUIRED` for `amr=card`.

A card-login session proves possession of the card only (at the server), so `GET /api/me/history` and `PUT /api/me/privacy` answer 403 `STEP_UP_REQUIRED` when the token has `amr=card`. Reading history is sensitive personal data (Decree 13/2023). The app then asks for a password login.

**Card signature at the point of payment (card-spec v3 §8).** For a card-login session (`amr=card`, the kiosk), `POST /api/me/topups` and `POST /api/me/fines/{fineId}/pay-from-balance` also need the card itself to sign that one transaction: the kiosk gets a nonce from `POST /api/cards/{cardId}/challenge`, the card signs `cardId ‖ SHA-256(nonce ‖ bind)` with C7, and the request carries `cardNonce` and `cardSignature` (Base64). `bind` is the UTF-8 text `LOAN|<tagIds sorted, joined by ,>|<total deposit VND>`, `TOPUP|<amountVnd>` or `FINE_PAY|<fineId>` (`fineId` as a lowercase UUID). The server takes the card from the session's refresh family (never from the body), spends the nonce, requires the card `ACTIVE`, and verifies with the registered public key. Missing fields: 403 `CARD_SIGNATURE_REQUIRED`; a bad or mismatched signature (other amount, other fine): 401 `CARD_AUTH_FAILED`; a spent or old nonce: 401 `CHALLENGE_EXPIRED`. Audited as `WALLET_TOPUP_CARD_AUTH` / `FINE_PAY_CARD_AUTH`. Password sessions (`amr=pwd`) have no card and do not send these fields.

### Gate (device key)

| Method, path | Header | 2xx |
|---|---|---|
| `GET /api/gate/{tagId}` | `X-Gate-Key` | 200 `{ tagId, onLoan (bool) }`; `onLoan` is true only for a `BORROWED` (handed over) copy |

### Staff (role `LIBRARIAN` or `ADMIN`; the desktop app uses these)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/staff/login` | `{ username, password, deviceId }` | 200 `TokenPair` (refresh token bound to `deviceId` like a member's; staff then use the same `POST /api/auth/refresh` and `POST /api/auth/logout` as members) |
| `POST /api/members` | `{ fullName, email, dateOfBirth, cccd, phone, memberType, initialPassword }` | 201 `{ memberId }`; starts with `mustChangePassword = true`, `balanceVnd = 0`, `feePaidUntil = createdAt + 1 year` (first year paid at desk registration) |
| `PUT /api/members/{memberId}` | `{ fullName, email, dateOfBirth, cccd, phone, memberType, status }` | 200 `MemberDetail`; same field rules as registration, `status` is `ACTIVE` or `SUSPENDED`; an email or CCCD already used by another member is 400 `VALIDATION_FAILED`; 404 `NOT_FOUND` for an unknown member. Does not touch the password, wallet or fee date. The card profile is not rewritten: the desk rewrites it from "Sửa hồ sơ trên thẻ". Audit `MEMBER_UPDATE` |
| `POST /api/cards` | `{ memberId }` | 201 `{ cardId, adminKey }` (`adminKey` = first 16 bytes of `HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)`) |
| `PUT /api/cards/{cardId}/public-key` | `{ modulus, exponent }` | 204; write-once: the same key again is 204, a different key is 409 `KEY_ALREADY_REGISTERED` |
| `GET /api/cards/{cardId}` | – | 200 `{ cardId, memberId, fullName, status, issuedAt }`: who owns the card on the reader and its server status, for the desk lock/unlock screen; unknown card 404 `NOT_FOUND`; malformed `cardId` 400 `VALIDATION_FAILED`. Audit `CARD_VIEW` |
| `PUT /api/cards/{cardId}/status` | `{ status }` | 204; leaving `ACTIVE` revokes every refresh token issued from that card's logins |
| `GET /api/members?q=&page=0&size=20` | – | 200 `Page<MemberSummary>`; `q` matches part of the name or email (case-insensitive), or a whole phone number or 12-digit CCCD exactly; empty `q` lists everyone; ordered by name; `size` max 50 (larger is capped), `q` max 100 chars; a negative `page`, `size` below 1 or a longer `q` is 400 `VALIDATION_FAILED` |
| `GET /api/members/{memberId}` | – | 200 `MemberDetail`; 404 `NOT_FOUND` for an unknown id; a `memberId` that is not a UUID is 400 `VALIDATION_FAILED` |
| `GET /api/members/{memberId}/loans` | – | 200 `[Loan]`, current open loans only (`returnedAt` is null); 404 `NOT_FOUND` for an unknown member. Audit `MEMBER_LOANS_VIEW` |
| `GET /api/members/{memberId}/fines` | – | 200 `[Fine]`, newest first; 404 `NOT_FOUND` for an unknown member. Audit `MEMBER_FINES_VIEW` |
| `GET /api/members/{memberId}/wallet` | – | 200 `Wallet`, 20 newest transactions; 404 `NOT_FOUND` for an unknown member. Audit `MEMBER_WALLET_VIEW` |
| `POST /api/members/{memberId}/wallet/cash-topup` | `{ amountVnd }` | 200 `Wallet`; `amountVnd` in `10000..2000000`, else 400 `VALIDATION_FAILED`; credits wallet, triggers annual fee check if due. Audit `WALLET_CASH_TOPUP` |
| `POST /api/desk/loans` | `{ memberId, tagId }` | 201 `Loan` in `BORROWED`; same checks and deposit as a kiosk request. Audit `LOAN_OUT` |
| `GET /api/desk/tickets?state=PENDING` | – | 200 `[Ticket]`, newest first, at most 200; `state` = `PENDING`, `BORROWED`, `OVERDUE` or `CLOSED`. Audit `TICKETS_VIEW` |
| `POST /api/desk/tickets/confirm` | `{ tagId }` | 200 `Loan`: hands over the pending ticket of this copy; `dueAt` starts now. No pending ticket 404; 409 `TICKET_EXPIRED`. Audit `LOAN_OUT` |
| `POST /api/desk/tickets/{loanId}/cancel` | – | 204; cancels a `PENDING` ticket and refunds the deposit, otherwise 409 `CONFLICT`. Audit `LOAN_CANCEL` |
| `GET /api/desk/returns/{tagId}` | – | 200 `ReturnPreview` for the borrowed copy, else 404 |
| `POST /api/desk/returns` | `{ tagId, damageVnd? (0..2000000) }` | refunds the deposit, then takes the overdue fine plus `damageVnd` from the wallet; the uncovered part is an unpaid `Fine`. 200 `ReturnResult` (`{ loan, fine \| null }`); accrues overdue fine and promotes the next reservation to `READY`; no open loan for that tag is 404 `NOT_FOUND`; malformed `tagId` is 400 `VALIDATION_FAILED`. Audit `LOAN_RETURN` |
| `POST /api/fines/{fineId}/pay` | – | 200 `Fine` with `paidAt` set; unknown `fineId` is 404 `NOT_FOUND`; already paid is 409 `CONFLICT`. Audit `FINE_PAY` |
| `POST /api/cards/{cardId}/admin-response` | `{ challenge }` (the 16 bytes C4 GET CHALLENGE returned) | 200 `{ response }` = `AES-128-ECB(K_admin, challenge)`, the data for C4 ADMIN AUTH; for unlocking a blocked card or other admin work on the card. Byte 0 of the challenge is its purpose, written by the card (card-spec v3 §5.1): `01` = forgotten-PIN reset, answered **only for role `ADMIN`** (a librarian gets 403 `FORBIDDEN`, audited `CARD_ADMIN_AUTH_PIN_RESET` / `DENIED_ROLE_LIBRARIAN`); any other value = staff maintenance (lock, unlock, profile, photo), any staff role. Card must be `ACTIVE` or `BLOCKED`, otherwise 403 `CARD_NOT_ACTIVE`; unknown card 404 `NOT_FOUND`; malformed `cardId` or a challenge that is not 16 bytes 400 `VALIDATION_FAILED` |
| `GET /api/catalog/titles?q=` | – | Staff. 200 `[{ titleId, isbn, title, authors, subjects, depositVnd, priceVnd, copiesTotal, copiesAvailable }]`, at most 200 |
| `POST /api/catalog/titles`, `PUT /api/catalog/titles/{titleId}` | `{ isbn, title, authors[1..10], subjects[0..10], depositVnd, priceVnd }` | Staff. 201 / 200 the row; ISBN in use 409 `CONFLICT`. Audit `CATALOG_TITLE_ADD` / `_EDIT` |
| `GET /api/catalog/titles/{titleId}/copies` | – | Staff. 200 `[{ copyId, barcode, tagId, shelf, status, onLoan }]` |
| `POST /api/catalog/titles/{titleId}/copies` | `{ barcode, tagId?, shelf? }` | Staff. 201 the copy; a missing tag ID is generated; barcode or tag in use 409 `CONFLICT`. Audit `CATALOG_COPY_ADD` |
| `PUT /api/catalog/copies/{copyId}` | `{ shelf?, status: LENDABLE \| WITHDRAWN \| LOST }` | Staff. 200 the copy; taking out of circulation a copy on loan 409 `CONFLICT`. Audit `CATALOG_COPY_EDIT` |
| `GET /api/reports/overdue` | – | Staff. 200 `[{ loanId, memberId, fullName, title, barcode, dueAt, daysLate, fineVnd }]` |
| `GET /api/reports/fines?unpaid=true` | – | Staff. 200 `[{ fineId, memberId, fullName, amountVnd, assessedAt, paidAt }]` |
| `GET /api/reports/popular-titles?days=30` | – | Staff. 200 `[{ titleId, title, loans }]`, top 20; `days` 1..365 |
| `GET /api/reports/active-members?days=30` | – | Staff. 200 `[{ memberId, fullName, loans }]`, top 20, counts only; members with history off are left out |
| `GET /api/admin/policy`, `PUT /api/admin/policy` | `{ days, maxLoans, maxRenewals, finePerDayVnd }` | **Role `ADMIN` only.** 200 the terms in force. Applies to loans opened or charged afterwards. Audit `POLICY_UPDATE` |
| `GET /api/admin/cards` | – | **Role `ADMIN` only.** 200 `[{ cardId, memberId, fullName, status, keyRegistered, issuedAt }]`, newest first |
| `GET /api/dev/books` | – | **Dev profile only**, no login: `[{ tagId, barcode, title, status }]` for the simulated scanner |
| `GET /api/admin/staff` | – | **Role `ADMIN` only.** 200 `[{ staffId, username, role (LIBRARIAN \| ADMIN), active, createdAt }]`, by username |
| `POST /api/admin/staff` | `{ username (3..50 of A-Z a-z 0-9 . _ -), password (10..128) }` | **Role `ADMIN` only.** 201 the new `LIBRARIAN` row; taken username (any case) 409 `CONFLICT`. Audit `STAFF_CREATE` |
| `PUT /api/admin/staff/{staffId}` | `{ active?, password? }` (at least one) | **Role `ADMIN` only.** 200 the row. `LIBRARIAN` accounts only (an admin target 403 `FORBIDDEN`). Locking or a new password revokes the account's refresh tokens. Audit `STAFF_UPDATE` |
| `GET /api/admin/audit?limit=50` | – | **Role `ADMIN` only** (a librarian gets 403). 200 `[{ id, at, actorType, actorId, action, target, outcome }]`, newest first; `limit` 1..200, else 400 `VALIDATION_FAILED` |

Issuing a new card (`POST /api/cards`) revokes the member's other `ACTIVE` and `BLOCKED` cards.

`K_admin` leaves the server once, in the `POST /api/cards` answer, so the desk can write it into the blank card (`smart-card/card-spec.md` §8). After that the server derives it again from `K_master` for each admin response, never stores it and never returns it. Every admin-response request with a well-formed `cardId` and challenge writes an audit row (`CARD_ADMIN_AUTH`, outcome `OK`, `NOT_FOUND` or `CARD_<status>`), denials included. The audit log also records every card issue (`CARD_ISSUE`), every status change (`CARD_STATUS`, including the revocations a new issue causes), every public-key write (`CARD_KEY`), every member registration, detail read, loans read, fines read and wallet read (`MEMBER_REGISTER`, `MEMBER_VIEW`, `MEMBER_LOANS_VIEW`, `MEMBER_FINES_VIEW`, `MEMBER_WALLET_VIEW`), every desk checkout and return (`LOAN_OUT`, `LOAN_RETURN`), every fine payment (`FINE_PAY`), and every wallet top-up and annual fee deduction (`WALLET_QR_TOPUP`, `WALLET_CASH_TOPUP`, `ANNUAL_FEE`). No endpoint takes or stores a PIN: the PIN lives only on the card (`smart-card/card-spec.md` §3).

### Dev only (`@Profile("dev")`; not registered outside profile `dev`: the route does not exist and the security chain denies it with 401/403)

| Method, path | Body | 2xx |
|---|---|---|
| `POST /api/dev/topups/{topupId}/confirm` | – | 200 `Topup`; simulates a bank transfer callback. No bearer token (webhook-style). Idempotent: calling a second time on a `PAID` topup returns 200 without crediting again; an `EXPIRED` topup answers 409 `CONFLICT`; unknown id answers 404 `NOT_FOUND`. Triggers annual fee check if due. **Production note:** a real deployment must replace this with an HMAC-signed payment-gateway webhook. |

Catalog editing and `POST /api/cards/{cardId}/admin-response` (C4) come in a later `desktop/` slice.

## Loan & annual fee policy

- **Tickets** (`SPEC.md` §6.3): a `PENDING` ticket expires after 30 minutes (`shelftap.loan.pickup-window`); a `BORROWED` ticket 30 days overdue (`shelftap.loan.lost-after`) becomes `LOST`: the deposit is kept and `price - deposit` is charged. Deposit and price are stored per title.

- **Loans** (`shelftap.loan.*`, defaults from `SPEC.md` §6.2): 14-day loans, at most 5 at once, 1 renewal when nobody has reserved the title, a fine per overdue day per book, no new loan while a fine is unpaid or while the annual membership fee is past due (`MEMBERSHIP_FEE_DUE`; returns remain allowed).
- **Annual fees** (`shelftap.fees.annual.*`): `STUDENT = 50000`, `STAFF = 0`, `PUBLIC = 100000` VND/year. When `fee_paid_until < today` and `balance_vnd >= annualFeeVnd`, the server deducts `annualFeeVnd`, advances `fee_paid_until` by 1 year (if still before today, sets to `today + 1 year`), writes a `wallet_tx` (`ANNUAL_FEE`), and logs audit `ANNUAL_FEE`. Dates are evaluated in the library time zone (`shelftap.library-zone`, default `Asia/Ho_Chi_Minh`). Checked at three moments: after `POST /api/cards/{cardId}/auth`, after a successful top-up (QR confirm or desk cash), and in a nightly scheduled job.
