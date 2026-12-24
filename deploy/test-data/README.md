`demo-book.sql` gives the NFC demo book (Thịnh vượng tài chính tuổi 30) the distributor barcode printed on the physical copy, `8935280911222`, so scanning either of its two barcodes finds it (the other is the ISBN). Run it the same way as `cuong-le.sql` below, after a fresh dev database is seeded.

# Test data: member `cuong.le@shelftap.test`

`cuong-le.sql` puts member **Lê Hoàng Cường** (`cuong.le@shelftap.test`, type STAFF) of the dev demo seed into a state where
every member and desk function has something to act on. It only works on a stack running the `dev` profile (the live demo VPS does).

Run it again whenever testing has used the data up (fines paid, books returned). It deletes the rows of its previous run (fixed ids)
and writes them again, dated from now. From the repository root:

```sh
ssh deploy@103.188.242.182 'cd /opt/shelftap && docker compose exec -T db sh -c "psql -q -U \$POSTGRES_USER -d \$POSTGRES_DB"' < deploy/test-data/cuong-le.sql
```

It stops with an error and changes nothing when the member does not exist or a test copy is on loan to someone else.

**Logins.** Member app: `cuong.le@shelftap.test` with `SHELFTAP_DEV_MEMBER_PASSWORD` from `/opt/shelftap/.env` (unless a tester
changed it). Staff web `/staff/`: `librarian` with `SHELFTAP_DEV_LIBRARIAN_PASSWORD` (role ADMIN on the VPS).

## State after the script

| What | Book (barcode, tag) | Notes |
|---|---|---|
| Overdue loan | Refactoring (`DEMO-9780134757599-2`, `258BE88F50A7AA98`) | due 6 days ago |
| Loan due in 2 days | The Little Prince (`DEMO-9780156012195-1`, `A75FF7309B40F27C`) | renewable |
| Loan, renewal used | The Hobbit (`DEMO-9780547928227-1`) | renewals 1 of 1 |
| Loans with a waiting member | Atomic Habits (Dung waits), Cảm ơn người lớn (Bình waits) | |
| Loan, plain | Clean Code (`SHELF-0012`) | |
| Unpaid fine 15 000 VND | The Alchemist, returned 15 days late | |
| Unpaid fine 4 000 VND | Cosmos, returned 4 days late | |
| Reservation READY | Sapiens (held copy `DEMO-9780062316110-2`, tag `6389DCF464E27CF2`) | on the holds shelf for 3 days |
| Reservation WAITING | Tôi thấy hoa vàng trên cỏ xanh | 3rd in the queue |
| Wallet | 172 000 VND, annual fee paid to 2027-12-15 | |

6 loans are out while the limit is 5, on purpose: it shows `LOAN_LIMIT_REACHED` until two books come back.

## Test steps, in this order

The order matters: borrowing is blocked first by the unpaid fines, then by the overdue book (Refactoring), then by the loan limit.

| # | Function | Where | Steps | Expected |
|---|---|---|---|---|
| 1 | Borrow blocked by a fine | App or staff web, Circulation | Check out tag `1D085ACEE532F408` (1984) | 409 `UNPAID_FINE` |
| 2 | Loans and overdue | App, My loans | Open the list | 6 loans, Refactoring marked overdue with its fine so far (6 000 VND, not yet a fine) |
| 3 | Renew | App, My loans | Renew The Little Prince | New due date 14 days later |
| 4 | Renew refused | App, My loans | Renew Refactoring, The Hobbit, Atomic Habits | Refused: overdue, no renewals left, another member waiting |
| 5 | Pay a fine from the wallet | App, Fines | Pay The Alchemist (15 000) | Paid; wallet 157 000; a `FINE_PAYMENT` row in the wallet |
| 6 | Pay a fine at the desk | Staff web, Fines (or member page) | Record payment for Cosmos (4 000) | Paid; no fine left |
| 7 | Borrow blocked by an overdue book | App or staff web | Check out tag `1D085ACEE532F408` again | 409 `OVERDUE_LOAN` |
| 8 | Return an overdue book | Staff web, Circulation, Return | Tag `258BE88F50A7AA98` (Refactoring) | Returned with a 6 000 VND fine (the amount step 2 showed); pay it (step 5 or 6) |
| 8b | Borrow blocked by the limit | App or staff web | Check out tag `1D085ACEE532F408` again | 409 `LOAN_LIMIT_REACHED` (5 loans out) |
| 9 | Return | Staff web, Circulation, Return | Tag `00000000000C04E0` (Clean Code) | Returned, no fine (4 loans left) |
| 10 | Pick up a reservation | App self-checkout or staff web checkout | Tag `6389DCF464E27CF2` (held Sapiens) | Loan created; the reservation becomes FULFILLED |
| 11 | Borrow | App self-checkout or staff web checkout | Tag `1D085ACEE532F408` (1984) | Loan created, due in 14 days (5 loans: limit reached again) |
| 12 | Reserve | App, catalog | Lão Hạc (its only copy is out) | WAITING reservation |
| 13 | Reserve refused | App, catalog | A title with a copy on the shelf, e.g. Dune | Refused: a copy is on the shelf |
| 14 | Cancel a reservation | App, Reservations | Cancel Tôi thấy hoa vàng trên cỏ xanh | CANCELLED |
| 15 | QR top-up | App, Wallet | Top up 50 000, confirm the simulated transfer | Balance +50 000, `TOPUP_QR` row |
| 16 | Cash top-up | Staff web, member page, wallet | 100 000 (asks for the password again after 5 min) | Balance +100 000, `TOPUP_CASH` row |
| 17 | Reading history | App, History (password login) | Open it | The returned books, including The Alchemist and Cosmos |
| 18 | Due reminder | Phone | Keep a loan due the day after tomorrow (The Little Prince, before step 3) | Notification at 07:30 the day before it is due |
| 19 | Reservation-ready notice | Phone | Log in with notifications on | Notice for Sapiens |
| 20 | My data export | App, My data | Export | Profile, loans, history, fines, wallet, sessions |
| 21 | Suspend | Staff web, member page | Suspend, try to borrow, then unsuspend | 403 `FORBIDDEN` while suspended |

Self-checkout on the phone reads a real NFC tag. Without the tags, use the staff web desk checkout with the tag ids above. Card login and
the kiosk need a card, and this member has none: issue one in the desktop app (jCardSim) first.
Do not erase or delete this account (`DELETE /api/members/{id}`): that removes the seeded member. Then this script stops with an error.
