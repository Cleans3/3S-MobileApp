# ShelfTap: product spec (draft v1, 2026-11-12)

ShelfTap runs one library both at the desk and online. A Java Card smart card is the member's library card. Course deliverables per subject live in `smart-card/requirements.md`, `optimization/` and `security/`.

## 1. Actors

| Actor | Where | Does |
|---|---|---|
| Guest | Android app | Searches the catalog |
| Member | Desk, kiosk, Android app | Borrows, returns, renews, reserves, sees their loans and fines |
| Librarian | Desktop app, staff web, Android app | Issues cards (desktop), checks books in and out, manages holds shelf, catalog, tags, exit checks, members and fines, unblocks cards |
| Admin | Desktop app | Manages librarian accounts, loan policy and card keys |

## 2. System parts

```
 Java Card ──APDU── Desktop app (librarian desk + self-service kiosk) ──HTTPS──┐
 (library card)     JavaFX, javax.smartcardio, USB card reader                 │
     └──NFC─────── Android app (card login C7, librarian mode)                  │
                                                                               ├── Server ── PostgreSQL
 Book tag ──NFC──── Android app ──────────────────────────────────────HTTPS──┘   REST API, source of truth
 (ISO 15693)
```

| Part | Language | Why |
|---|---|---|
| `card/` applet | Java (Java Card Classic subset) | Only language Java Card supports |
| `desktop/` | Java + JavaFX | `javax.smartcardio` ships with the JDK; same language as the applet |
| `server/` | Java + Spring Boot + PostgreSQL | Shares the domain model and crypto checks with the desktop app; Spring Security covers auth, headers and TLS |
| `android/` | Kotlin + Jetpack Compose | Compose forces Kotlin; current Android security APIs (Keystore, BiometricPrompt) are documented Kotlin-first |

The server is the only thing that decides. The desktop and Android apps request actions; the server checks policy and records them. Loans are never stored on the card or decided on the phone.

### 2.1 Hardware

| Item | Why |
|---|---|
| Dual-interface Java Card (JCOP, e.g. J3R180 or J3H145), unfused, default GlobalPlatform keys | Contact for the desk, contactless for the phone. Plain "NFC cards" (MIFARE Classic, NTAG) cannot run an applet. |
| USB smart card reader on the PC | Installs the applet (GlobalPlatformPro needs a PC reader) and is how the graded desktop app talks to the card |
| The member's Android phone with NFC | Reads the card for card login, reads book tags for self-checkout |
| jCardSim | Development and tests without a card |

The phone is not the desk's card reader. Relaying the desktop's APDUs through a phone would send the PIN over the network, add a second app to every desk session, and still leave the applet install needing a PC reader.

Books carry a barcode for the desk (a USB scanner, or typed in) and an NFC tag for phone self-checkout. A desk reader for ISO 15693 tags is not needed.

## 3. The library card

### 3.1 What the card holds

| Field | Stored | Readable |
|---|---|---|
| Card ID (serial) | Clear | Always |
| Member ID, full name, date of birth, CCCD number, phone, member type, expiry date | AES-encrypted | After a correct PIN |
| Member photo (JPEG, resized by the desktop app to at most 8 KB) | AES-encrypted | After a correct PIN |
| RSA private key | Generated on the card, never leaves it | Never |
| RSA public key | Clear | Always (also registered on the server at issue) |
| PIN | `OwnerPIN`, try limit 3 | Never |
| Data key (AES) | Wrapped twice: under a PIN-derived key and under the card's admin key | Never |

The server keeps the master copy of the member profile. The card copy lets the desk identify a member without a network round trip; when they differ, the server wins and the desk rewrites the card.

### 3.2 Card functions

| # | Function | Who | Checkpoint |
|---|---|---|---|
| C1 | Issue: write the card ID and profile, set the first PIN, generate the RSA key pair, return the public key | Librarian | 1 (profile + PIN), 2 (keys, encryption) |
| C2 | Verify PIN; 3 wrong tries block the card | Member | 1 |
| C3 | Change PIN (old PIN required); rewraps the data key only | Member | 1 |
| C4 | Unblock and reset PIN with the admin key, after the librarian checks the member's ID | Librarian | 1 |
| C5 | Read profile (decrypted on the card, after PIN) | Desk, kiosk | 1 (clear), 2 (encrypted) |
| C6 | Update profile (after PIN, re-encrypted on the card) | Librarian | 1 |
| C7 | Authenticate the card: sign a random challenge from the host with the RSA private key; the host checks it with the public key from the server | Desk, kiosk | 2 |
| C8 | Report state: PIN tries left, blocked or not | Desk, kiosk | 1 |
| C9 | Write photo, in chunks of one short APDU each (after PIN or at issue) | Librarian | 1 (clear), 2 (encrypted) |
| C10 | Read photo, in chunks (after PIN) | Desk, kiosk | 1 |

Revoking a lost card happens on the server (card status `lost`), not on the card. A revoked card fails at C7 because the server refuses its card ID.

### 3.3 Session at the desk or kiosk

1. Member inserts the card. The app reads the card ID (clear) and asks the server for its status and public key.
2. The app sends a random challenge; the card signs it (C7). Bad signature or revoked card: stop.
3. The member enters the PIN (C2). The app shows tries left on failure, and the "card blocked, see a librarian" screen when tries run out.
4. The app reads the profile (C5) and photo (C10), shows the photo so staff can match the face, and opens the member's session with the server.

Exact APDUs, key sizes and algorithms go in `smart-card/card-spec.md`, fixed after checking what jCardSim and the target card support.

## 4. Desktop app (physical library)

One JavaFX app with two modes. By default (`SHELFTAP_MODE=kiosk`) it starts on the ATM-style kiosk home screen without requiring a librarian login and without any librarian login button (S13); a librarian machine runs `SHELFTAP_MODE=desk`. With the simulated card (no reader) the "Giả lập" bar hands the one simulated card between the two inside the same process ("Sang kiosk" on the librarian screens, "Về máy thủ thư" on the kiosk ones), because jCardSim keeps its card only in the memory of its process; with a real reader that bar is hidden and the kiosk is its own process. The kiosk still needs the card and its PIN after the switch.

**Kiosk mode** (default startup screen, no librarian account):
- Idle screen waits for a card; when inserted, runs C8 and has the server confirm the card is active (a C7 challenge; no session yet, the server refuses a plain card login from the kiosk), then asks for PIN (C2). The member session opens after the right PIN, with the PIN-bound card login.
- Member screen: profile & photo (C5, C10), borrow, return, renew, change PIN (C3), view current loans and fines, pay fines from wallet balance (with confirmation), view wallet balance, annual fee status, transaction history, and top up via simulated QR.
- Ends session automatically on card removal, "Kết thúc", or 60 seconds of inactivity.

**Librarian mode** (librarian logs in with an account; logging out returns to the kiosk idle screen):
- Members: register with a photo from a file (identity checked against the CCCD card), edit, suspend, search, view open loans, fines and wallet (including cash top-up).
- Cards: issue (C1, C9), re-issue, mark lost, unblock (C4), update the profile and photo on the card (C6, C9).
- Circulation: check out (by book tag), check in (by book tag), view a member's loans, fines and wallet.
- Catalog: add and edit titles and copies, assign each copy its barcode and NFC tag ID.
- Fines & Wallet: see fines (overdue, lost, damaged), record cash payment, record cash wallet top-ups.
- Reports: overdue loans, popular titles, active members.

## 5. Android app (member & librarian)

Member mode:
- Log in with an account, or by tapping the library card to the phone (card authentication C7 through the phone).
- Catalog search that works offline (local index), title details with cover.
- Reserve a title, cancel a reservation, get notified when it is ready. With a copy on the shelf the reservation holds one at once for pickup (§6.3); with none it queues.
- See current loans, due dates, renew.
- Self-checkout: tap the book's tag, the app requests the loan, the server records it.
- Reading history, with an option to turn it off.
- Due-date and reservation notifications.

Librarian mode (`POST /api/staff/login`, separate session state; no card, money, refund, staff-account or policy functions):
- Quick lookup by NFC tag, barcode or ISBN (no member data).
- Take returns by tag or barcode, showing shelf or holds shelf and any fine.
- Holds shelf lists (to fetch, waiting, to put back), identifying books by ticket code and barcode.
- Add titles/copies (auto-generated `ST-` barcode when blank) and enrol or replace NFC tags.
- Exit check: green or red verdict with cover, title and barcode.

## 6. Server

- REST API for the desktop and Android apps, PostgreSQL storage.
- Owns policy: loan period, max loans, renewals, reservations, fines, wallet balance and annual membership fees.
- Holds card public keys and card status; checks every card authentication.
- Gate check endpoint: given a book's tag ID, says whether that copy is on loan (the gate itself is simulated).
- Audit log of every circulation, wallet and card action.

### 6.1 Data model

- `member` (profile, discount add-ons, status, account login, `balance_vnd`, `fee_paid_until`)
- `card` (card ID, member, public key, admin key reference, status: active / blocked / lost / revoked, issued at)
- `title` (ISBN, title, authors, subjects, cover, replacement price) and `copy` (title, barcode, tag ID, shelf, status)
- `loan` (copy, member, out at, due at, returned at, renewals)
- `reservation` (title, member, placed at, ready at, held copy, from shelf, status)
- `ticket` (number, source, title, and the reservation or the loan it belongs to)
- `fine` (loan, kind: overdue / lost / damaged, amount, paid at)
- `loan_report` (loan, kind: lost / damaged, source: member / system, reported at, status)
- `wallet_tx` (member, amount_vnd, kind, ref_id, balance_after, at)
- `topup` (member, amount_vnd, status, created_at, expires_at, paid_at)
- `staff` (librarian and admin accounts)
- `audit_log` (who, what, when, from which device)

### 6.2 Loan policy (defaults, set in config)

Everybody is a member. `STUDENT` and `STAFF` are add-ons granted by staff that only discount the annual fee (base 100000 VND; 50 % and 100 %, the bigger one counts). Money exists for two charges, the annual fee and fines (overdue, lost or damaged book): a member pays what they owe, and staff can pay a remaining balance back in cash.

14-day loans, at most 5 at once, 1 renewal if nobody has reserved the title, overdue fine per day per book, no new loans while a fine is unpaid, a book is out past its due date, or the annual membership fee is past due. The fine of an overdue book is recorded when it comes back; until then the apps show it so far (days late × the daily fine).

### 6.3 Reservations and shelf holds (defaults, set in config)

- **No copy on the shelf:** the reservation queues (`WAITING`). The next copy that comes free is held for the oldest one (`READY`), to be picked up within 3 days.
- **A copy on the shelf** (one or more): a *shelf hold*. One copy is held for the member at once (`READY`); staff move it from the open shelf to the holds shelf, and the member picks it up within 48 hours or it goes back. The last copy can be held too. A member who confirmed a shelf copy that someone else took meanwhile is told so (`COPY_TAKEN`) instead of being queued unasked. A copy held for someone else cannot be borrowed off the shelf when no other copy is free.
- **Hold swap:** a copy held from the shelf stays on the open shelf until staff move it to the holds shelf. If another member taps that very copy to borrow it and the title still has a free copy, they borrow the copy in their hand and the hold moves to the free copy, keeping its pickup deadline (audit `RESERVE_SWAP`); the desk's holds list then shows the new barcode to fetch. With no free copy left the tap is refused (`RESERVED_BY_OTHER`). A queued reservation's held copy, or any copy physically placed on the holds shelf (`holds_shelf_at` set), is never swapped.
- **Holds shelf staging:** staff record when a held copy is physically placed on the holds shelf (`POST /api/desk/holds-shelf`) and when an expired, cancelled or returned-free copy goes back to the open shelf (`POST /api/desk/open-shelf`). Staging does not extend the pickup deadline and is not required before a reader picks up a shelf hold from the open shelf. Lending or changing a copy away from `LENDABLE` clears its holds-shelf mark. No reader names appear on the holds shelf; slips are replaced by ticket codes (`PM-xxxxxx`) and barcodes in the app.
- Limits: one open reservation per member and title; at most 5 open shelf holds per member, and only for a member whose identity the desk has verified. A shelf hold does not stop another member renewing a loan of the title (nobody waits for that copy).

### 6.4 Borrowing tickets

A ticket (phiếu mượn, `PM-000123`) is the record a reservation or a loan carries; its status is derived from that reservation or loan. Reserving creates it; the checkout that serves the reservation keeps it. At the desk a librarian sees every reason a loan would be refused before lending, can lend a copy without an NFC tag, hand over, take back and cancel. A closed ticket is found only by its exact number and shows no member.

### 6.5 Lost and damaged books

A report opens by one tap of the member, or by itself for a loan more than 30 days overdue (once per loan). It charges nothing: it puts the ticket in the desk's work list, and the librarian picks one outcome with the amount already filled in. The same decision works on a borrowed ticket without a report (damage seen at the desk).

| Outcome | Copy | Suggested charge |
|---|---|---|
| Lost | `LOST` | the replacement price |
| Badly damaged | `WITHDRAWN` | the replacement price |
| Slightly damaged | stays lendable | 30 % of the price |
| Dismiss | unchanged, the loan goes on | none |

The price is the title's own, else 150000 VND. The overdue fine is recorded as at a return; for a book the member reported lost, late days stop at the report. The member is mailed the decision and the amounts, never the book's title. A copy found again is lendable: an unpaid lost charge is dropped, a paid one goes back to the balance once, unless the loan has already lost its member link (then the desk refunds by hand).

## 7. Privacy and security constraints

- Reading history is personal data (Law 91/2025/QH15, Decree 356/2025/NĐ-CP) that this project protects at the sensitive level by choice: the member can turn it off, and returned loans lose their member link after a retention period.
- A closed reservation (fulfilled, cancelled or expired) is reading history too: with history off it is deleted, the retention run deletes it after the same period, and a card tap sees only the open ones.
- The server keeps a request log for the admin (who, device, route template, result, time) for 30 days, with no bodies, query strings or ids in paths, so it does not say which book anyone looked at.
- The card's personal data is useless without the PIN; its admin key and the server's database never travel to a member device.
- The 6-digit PIN-derived key could be brute-forced from a dumped chip; that protection rests on the chip's tamper resistance and the 3-try limit. The threat model lives in `security/`.

## 8. Out of scope

Real gate hardware, real payment gateway integration, e-books, a web front end, multiple library branches.

Members have a **server-side wallet** backed by an append-only transaction ledger (`wallet_tx`) on the server for annual membership fees and fine payments, topped up via desk cash or a simulated QR flow (no real bank/VietQR gateway). **The smart card never stores money**: a stored-value balance on the card would be a second money ledger that has to resist cloning and rollback.

## 9. Decisions

- 2026-11-12: real dual-interface Java Card + USB reader on the PC; the phone reads the card only for its own login (§2.1).
- 2026-11-12: books use a barcode at the desk and an NFC tag on the phone (§2.1).
- 2026-11-12: no stored-value balance on the card (§8).
- 2026-11-12: member photo stored on the card, encrypted, not printed (§3.1).
- 2026-11-16: server is Spring Boot, Android is Kotlin + Compose (§2). The REST contract is `server/API.md`.
- 2026-11-16: members do not self-register. Staff create the account after the ID check, and the member must change the first password at first login.
- 2026-12-02: ví trên server, phí thường niên, nạp QR giả lập; kiosk là màn khởi động, không cần thủ thư.
- 2026-12-16: giữ sách từ kệ khi còn ít nhất 2 bản (luôn chừa 1 bản trên kệ), tối đa 5 lượt giữ mỗi người và 2 bản mỗi đầu sách, hạn lấy 48 giờ, chỉ cho tài khoản đã xác minh (§6.3). Thay luật "còn bản trên kệ thì không đặt trước".
- 2026-12-16: đang giữ sách quá hạn thì không mượn thêm được (`OVERDUE_LOAN`), trả xong mới mượn tiếp. Tiền phạt vẫn ghi lúc trả sách; trước đó app hiện số tạm tính.
- 2026-12-25: một loại bạn đọc; sinh viên (giảm 50 %) và cán bộ (giảm 100 %) là ưu đãi phí thường niên. Phiếu mượn gắn với đặt trước và lượt mượn. Trả đúng khoản đang nợ; số dư còn lại rút được bằng tiền mặt.
- 2026-12-24: bỏ luật chừa 1 bản trên kệ (còn bản nào cũng giữ được), mỗi người 1 lượt đặt cho mỗi đầu sách (§6.3).
- 2026-12-25: sách mất, hỏng: bạn đọc (hoặc hệ thống, quá hạn hơn 30 ngày) chỉ báo, thủ thư quyết định một lần (§6.5). Tiền đền là một khoản phạt như phạt quá hạn. Lượt đặt đã đóng là lịch sử đọc: tắt lịch sử thì xoá.
- 2026-12-28: trả sách từ thành viên (`POST /api/me/returns`) chỉ cho phiên kiosk có PIN thẻ (`amr=pin`); thêm kệ đặt trước (`copy.holds_shelf_at`), kiểm tra cửa ra bằng token thủ thư (`POST /api/desk/exit-check`), tra cứu mã sách (`GET /api/desk/lookup`), mã vạch tự sinh (`ST-000123`) và gắn thẻ NFC (`PUT /api/copies/{copyId}/tag`). Xem `WORKFLOW.md`.
