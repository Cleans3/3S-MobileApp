`demo-book.sql` gives the NFC demo book (Thịnh vượng tài chính tuổi 30) the distributor barcode printed on the physical copy, `8935280911222`, so scanning either of its two barcodes finds it (the other is the ISBN). Run it the same way as `cuong-le.sql` below, after a fresh dev database is seeded.

# Test data: member `cuong.le@shelftap.test`

`cuong-le.sql` puts member **Lê Hoàng Cường** (`cuong.le@shelftap.test`) of the dev demo seed into a state where every loan, fine and
reservation edge case of the server has something to act on: each refusal code of a checkout, renewal, fine payment and reservation,
and each success path (fine charged at return, copy held for the next member, hold swap, pickup). It only works on a stack running
the `dev` profile (the live demo VPS does).

Run it again before each demo, and whenever testing has used the data up. It deletes the rows of its previous run (fixed ids), closes
everything else the account has open (loans as returned on time, unpaid fines as paid, reservations as cancelled) and writes the
state again, dated from now. From the repository root:

```sh
ssh deploy@103.188.242.182 'cd /opt/shelftap && docker compose exec -T db sh -c "psql -q -U \$POSTGRES_USER -d \$POSTGRES_DB"' < deploy/test-data/cuong-le.sql
```

It prints the tags the demo uses, the unpaid fines and the member row. It stops with an error and changes nothing when a seeded member
or copy is missing, or a copy it lends to Cường or holds is on loan to, or held for, someone else.

**Timing.** Run it the same day as the demo: the two overdue loans show 6 days and 1 day for 23 hours after the run, then one day more.
The shelf holds lapse 48 hours after the run, the Sapiens hold 3 days after.

**Logins.** Member app: `cuong.le@shelftap.test` with `SHELFTAP_DEV_MEMBER_PASSWORD` from `/opt/shelftap/.env` (unless a tester
changed it). Staff web `/staff/`: `librarian` with `SHELFTAP_DEV_LIBRARIAN_PASSWORD` (role ADMIN on the VPS).

## State after the script

The member has the STUDENT add-on (annual fee 50 000 VND, due since yesterday), identity not verified yet, active, reading history on.
The wallet is not touched.

| Row | What | Book (barcode, tag) | Edge case it covers |
|---|---|---|---|
| L1 | Loan, overdue 6 days | Refactoring (`DEMO-9780134757599-2`, `258BE88F50A7AA98`) | `OVERDUE_LOAN`, renewal refused (overdue), fine so far 6 000, charged at return |
| L5 | Loan, overdue 1 hour | Mindset (`DEMO-9780345472328-2`, `6B698EFB0DE372F6`) | a started day counts as one: 1 day, 1 000 VND |
| L2 | Loan, due in 2 days | The Little Prince (`DEMO-9780156012195-1`, `A75FF7309B40F27C`) | renew once (An's shelf hold on the other copy does not block it), then no renewals left; due reminder at 07:30 tomorrow |
| L6 | Loan, renewal used | The Hobbit (`DEMO-9780547928227-1`, `35BC03E4F2CD7AD1`) | renewal refused (1 of 1 used) |
| L7 | Loan, Dung waits | Atomic Habits (`DEMO-9780735211292-2`, `3C92D9EBE5065C4E`) | renewal refused (another member waiting) |
| L8 | Loan, Bình waits | Cảm ơn người lớn (`DEMO-9786041132016-1`, `671BD8305C224A1A`) | return: the copy is held for Bình (`held`, `heldFor`) |
| L9 | Loan, plain | Clean Code (`SHELF-0012`, `00000000000C04E0`) | `ALREADY_BORROWED_BY_YOU`, return on time without a fine |
| F1 | Unpaid fine 15 000 | The Alchemist, returned 15 days late | pay from the wallet |
| F2 | Unpaid fine 4 000 | Cosmos, returned 4 days late | pay at the desk; paying it again is `CONFLICT` |
| F3 | Unpaid fine, 1 000 VND more than the wallet held at the run (at least 20 000) | The Count of Monte Cristo, returned that many days late | `INSUFFICIENT_BALANCE` from the wallet |
| R1 | Reservation READY (queued, copy held 3 days) | Sapiens (held `DEMO-9780062316110-2`, tag `6389DCF464E27CF2`) | pickup turns it FULFILLED; ready notice |
| S3 to S6 | 4 shelf holds (48 hours) | Clean Architecture, Head First Java, Grokking Algorithms, The Kite Runner | the 5th shelf hold works, the 6th is `HOLD_LIMIT_REACHED` |
| S1 | An's shelf hold, last free copy | The Little Prince (`DEMO-9780156012195-2`, `F3425E1637FC964D`) | `RESERVED_BY_OTHER` |
| S2 | An's shelf hold, other copies free | Brave New World (`DEMO-9780060850524-1`, `2B842BCF210A3F90`) | hold swap: Cường gets this copy, An's hold moves to another |
| O1 | Đức's loan of the only copy | Tắt đèn (`SHELF-0008`, `00000000000804E0`) | `COPY_NOT_AVAILABLE`; reserving it queues (WAITING) |
| O2, W1, W2 | Đức has the other Cảm ơn người lớn copy; Dung waits for Atomic Habits, Bình for Cảm ơn người lớn | | keep both titles fully out with a queue |
| (seed) | Withdrawn copy | Chí Phèo (`SHELF-0011`, `00000000000B04E0`) | `COPY_NOT_AVAILABLE` (not lendable) |
| (seed) | A free copy | Outliers (`DEMO-9780316017930-1`, `8BF6048D992C64CD`) | the checkout every refusal below is tried with, and the final plain borrow |

7 loans are out while the limit is 5, on purpose.

## Demo steps, in this order

Checkout refusals follow the server's order of checks: the copy first, then identity, annual fee, unpaid fine, overdue book, loan limit,
and last a copy held for someone else. Each step clears one block, so the next try shows the next code. "Desk" is staff web
`/staff/`. "Desk checkout" is **Phiếu mượn** → **Tạo phiếu mượn** with member Cường, then the tag typed or scanned as the book; the
form lists every reason at once, the code in Expected among them, and keeps **Tạo phiếu** off. "Desk return" is **Phiếu mượn**:
search the tag, open the ticket, **Nhận trả**. The phone's self-checkout answers with the one code in Expected. Do part A before Cường signs
in to the app with the password: that sign-in collects the fee.

| # | Function | Where | Steps | Expected |
|---|---|---|---|---|
| **A** | **Desk, before the app sign-in** | | | |
| 1 | Copy on loan to someone else | Desk checkout | Tag `00000000000804E0` (Tắt đèn) | 409 `COPY_NOT_AVAILABLE` |
| 2 | Copy not lendable | Desk checkout | Tag `00000000000B04E0` (withdrawn Chí Phèo) | 409 `COPY_NOT_AVAILABLE` |
| 3 | Copy already his | Desk checkout | Tag `00000000000C04E0` (Clean Code) | 409 `ALREADY_BORROWED_BY_YOU` |
| 4 | Identity not verified | Desk checkout | Tag `8BF6048D992C64CD` (Outliers) | 403 `IDENTITY_NOT_VERIFIED` |
| 5 | Verify identity | Staff web, **Thành viên**, Cường, **Sửa hồ sơ** | Check the ID, **Lưu thay đổi** | The "Chưa xác minh danh tính" badge is gone |
| 6 | Annual fee due | Desk checkout | Outliers again | 409 `MEMBERSHIP_FEE_DUE` |
| **B** | **Fines and loans** | | | |
| 7 | Fee collected at sign-in | App, password login | Sign in, open Wallet | `ANNUAL_FEE` −50 000, fee paid for a year; Sapiens ready notice. (Wallet under 50 000: the fee stays due until a top-up, which collects it) |
| 8 | Borrow blocked by a fine | Desk checkout | Outliers again | 409 `UNPAID_FINE` |
| 9 | Loans and overdue | App, My loans | Open the list | 7 loans; Refactoring 6 days overdue, 6 000 so far; Mindset 1 day, 1 000 so far |
| 10 | Renew, then no renewals left | App, My loans | Renew The Little Prince twice | First: due 14 days later. Second: refused |
| 11 | Renew refused | App, My loans | Renew Refactoring, The Hobbit, Atomic Habits | Refused: overdue, no renewals left, another member waiting |
| 12 | Balance too low | App, Fines | Pay The Count of Monte Cristo | 409 `INSUFFICIENT_BALANCE` |
| 13 | Pay from the wallet | App, Fines | Pay The Alchemist (15 000) | Paid; `FINE_PAYMENT` row in the wallet |
| 14 | Pay at the desk, then again | **Thành viên**, Cường, **Tiền phạt**, then the app | Leave the app on Fines; record payment for Cosmos at the desk (**Ghi nhận đã thu**); then tap Pay on Cosmos in the app | Desk: paid. App: 409 `CONFLICT` (already paid) |
| 15 | Pay a big fine at the desk | **Thành viên**, Cường, **Tiền phạt** | Record payment for The Count of Monte Cristo | Paid; no fine left |
| 16 | Borrow blocked by an overdue book | Desk checkout | Outliers again | 409 `OVERDUE_LOAN` |
| 17 | Return late | Desk return | Tags `258BE88F50A7AA98` (Refactoring), `6B698EFB0DE372F6` (Mindset) | Fines 6 000 and 1 000, the amounts step 9 showed; 5 loans |
| 18 | The new fines block again | Desk checkout | Outliers again, then pay both fines (step 13 or 15) | 409 `UNPAID_FINE`, then paid |
| 19 | Loan limit | Desk checkout | Outliers again | 409 `LOAN_LIMIT_REACHED` (5 loans) |
| 20 | Return on time | Desk return | Tag `00000000000C04E0` (Clean Code) | No fine; 4 loans |
| 21 | Return to a waiting member | Desk return | Tag `671BD8305C224A1A` (Cảm ơn người lớn) | Held for Bình: goes on the holds shelf (**Phiếu mượn**, "Chờ lấy"); 3 loans |
| 22 | Copy held for another member | Desk checkout | Tag `F3425E1637FC964D` (The Little Prince, An's shelf hold, no other copy free) | 409 `RESERVED_BY_OTHER` |
| 23 | Hold swap | Desk checkout | Tag `2B842BCF210A3F90` (Brave New World, An's shelf hold) | Loan created; "Chờ lấy" shows An's hold on another Brave New World copy, same hold-until; 4 loans |
| 24 | Pick up a reservation | App self-checkout or desk | Tag `6389DCF464E27CF2` (held Sapiens) | Loan created; the reservation is FULFILLED; 5 loans |
| 25 | Plain borrow | Desk return, then checkout | Return `35BC03E4F2CD7AD1` (The Hobbit), check out Outliers | Loan due in 14 days; 5 loans |
| **C** | **Reservations** | | | |
| 26 | Reserve, all copies out | App, catalog | Tắt đèn | WAITING |
| 27 | One per title | App, catalog | Tắt đèn again, or The Little Prince (on loan to him) | The button is off and says why (`ALREADY_RESERVED`) |
| 28 | Cancel | App, Reservations | Cancel Tắt đèn | CANCELLED |
| 29 | Shelf hold | App, catalog | Harry Potter and the Prisoner of Azkaban (copies on the shelf) | READY at once, held 48 hours (5th shelf hold) |
| 30 | Shelf hold limit | App, catalog | Quiet | 409 `HOLD_LIMIT_REACHED` |
| 31 | Last copy taken (optional, two phones) | App, catalog | Cường opens a title with one copy on the shelf (Becoming); another member reserves it; Cường confirms | 409 `COPY_TAKEN`; the app offers the queue |
| **D** | **Account** | | | |
| 32 | Reading history | App, History (password login) | Open it | The returned books, including The Alchemist, Cosmos, The Count of Monte Cristo and the returns above |
| 33 | My data export | App, My data | Export | Profile, loans, history, fines, wallet, sessions |
| 34 | Suspend | Staff web, **Thành viên**, Cường | **Tạm khóa**; try a checkout, a renewal and a reservation; **Mở khóa** | 403 `FORBIDDEN` for checkout and reservation, renewal refused; the app session ends |

Card login and the kiosk need a card, and this member has none: issue one in the desktop app (jCardSim) first.
Do not erase or delete this account (`DELETE /api/members/{id}`): that removes the seeded member. Then this script stops with an error.
