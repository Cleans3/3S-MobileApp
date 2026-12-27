# TODO

Collected 2026-12-23. Items 1-9 and 16-21 are done. Items 10-21 were added 2026-12-25. Of 10-15 none is started, and their order is a proposal the user has not decided. Items marked **Open** wait on a decision.

The screens of items 16-20 were tried on an Android emulator, in a browser and on the desktop with the simulated card (jCardSim), not on a physical phone or card reader.

## 1. CCCD login with trusted accounts

Goal: a member taps their chip CCCD to sign in without typing the CAN (the last 6 digits of the 12-digit CCCD number).

- After a password login, the phone trusts that account (SEC-119). The server returns that member's CAN, taken from the desk-verified `member.cccd`. A member with no CCCD on file gets none.
- The app stores each trusted account's CAN encrypted with the Android Keystore, bound to that account.
- The CCCD login screen shows a list of the trusted accounts by name. The member picks one, taps their card, and the app opens the chip with that account's CAN. There is no CAN input field.
- If no account on the phone is trusted, the CCCD login button is not shown at all.
- Adding another account, or a CAN that no longer opens the chip (a new card), goes through email + password login, which stores the new CAN.
- "Log in with email and password" on that screen is a real button with a return-arrow icon.
- The stored CAN is deleted whenever the trust ends: 90 days without a password login, the session ended from another device, a password change, or the member removing the account on the CCCD screen. Signing out keeps it (changed 2026-12-24 after a test on a real phone).
- Order of work: `server/API.md` (new field) first, then the server, then Android.
- Docs: `smart-card/cccd-login.md` (currently says the CAN is kept in memory only), and a new SEC entry in `security/README.md` saying the CCCD login becomes possession only.
- When one more account signs in with its password than the phone may hold, the least recently used account drops out and its stored CAN is deleted.
- Decided: at most 3 trusted accounts per phone, kept as a setting, not a constant in the code.
- **Done 2026-12-24:** commits 218d2d5 (server), d79115b and 48abcaf (Android).

## 2. Card login screens (library card and CCCD)

- The CCCD screen uses the same layout as the library card screen, but the card tilts to the right and the card picture matches the colours and layout of a real CCCD.
- Both screens drop the text at the bottom. The screen itself says what to do next.
- **Done 2026-12-24:** commits d79115b, 48abcaf.

## 3. Navigation

- Screen A (the first screen when the app opens) cannot be reached again after tapping Start, Login, Register or anything else. The screens switch between each other without ever going back to it.
- The phone's back button does not go back correctly. From the catalog without login it does not return to screen A, and the same happens on Login and Register.
- Fix: one back stack, so back always returns to the screen before.
- **Done 2026-12-24:** commit d79115b.

## 4. Screen A and the login page

- Remove "Create a new account" from screen A. Registering is reached from the login page.
- On the login page, the register option sits below the fold with no hint to scroll. Add a pulsing arrow to show there is more below.
- Replace the library card button and the CCCD text link with one button split in the middle: left "Thẻ thư viện" with a book icon, right "CCCD" with a card icon.
- Below it: "Chưa có tài khoản? **Đăng ký ngay!**", with "Đăng ký ngay!" emphasised and opening the register screen.
- Animation: on "Get started", the login panel slides up and screen A's options fade out over the same background. On the login page, pulling down shows an arrow at the top of the panel, and pulling down again slides the panel down and reverses the animation. The back button does the same.
- **Done 2026-12-24:** commits d79115b, 1b5c0b6, 48abcaf.

## 5. Admin logging

- Decided: mainly an action log, backed by verbose server-side API logs. Each request records the user, `deviceId`, route, outcome or error code, and time.
- An admin page (ADMIN role) lists it with filters: device, user, action/route, error code, time range.
- The server already writes audit rows, but no endpoint shows them yet. Reuse them for the actions and add the request log beside them.
- Book titles and anything that reveals what a member reads stay out of the log (reading history is sensitive personal data). Entries are kept for 30 days.
- **Done 2026-12-24:** commits 218d2d5 (server), 66696c3 (staff web page **Nhật ký**), d79115b (`X-Device-Id`).

## 6. Member app UI

- Many screens show no error message or error screen when something fails. Go through them and add them.
- The reservation list shows no book covers.
- The wallet icon looks like a terminal icon. Use a wallet icon.
- Example of a wrong message: as `fakeaccTHD@gmail.com` on "Cám ơn người lớn", the reserve button said "Còn 1 bản trên kệ · Mượn ngay". This goes away with item 8.
- **Done 2026-12-24:** commits 22f043d, f499631.

## 7. Reserve with a quantity dialog

- Decided: a member still reserves 1 copy per title (`ALREADY_RESERVED` stays). No quantity control.
- Tapping Reserve opens a confirmation dialog (how many copies are free, pickup window) instead of reserving at once.
- Race condition: someone else can take the last free copy while the dialog is open. The server must hold each copy for one reservation only, and the loser gets a clear answer. The app then shows "Someone has just reserved this book", reloads the count, and offers to join the queue when none is left.
- Check the server: the reservation repository already uses `PESSIMISTIC_WRITE` locks. Add a test with two members reserving the last free copy at the same time.
- **Done 2026-12-24:** commits 218d2d5 (server), 22f043d (Android).

## 8. Remove the "last copy stays on the shelf" rule

- Today, with exactly 1 copy free, a reservation is refused (`COPY_AVAILABLE`) and the last copy stays for whoever comes in (`SPEC.md` §6.3). Remove this: a member in the library also uses the app, reserving with the barcode/NFC or borrowing directly with the NFC tag.
- Decided: a copy held for someone else cannot be borrowed off the shelf (`RESERVED_BY_OTHER` when no other free copy exists). The person at the shelf checks the app for what's free and reserves there.
- Change `SPEC.md` §6.3 and `server/API.md` `POST /api/reservations` first, then the server and the clients.
- **Done 2026-12-24:** commits 218d2d5 (server), 66696c3 (web), 22f043d (Android).

## 9. Barcode scanner in the app

- Scan a book's barcode with the camera instead of relying only on its NFC tag.
- Decided: look up and reserve only. Borrowing stays NFC only, because a printed barcode can be photographed and would not prove the book is in hand.
- New dependency: CameraX + ML Kit barcode scanning.
- **Done 2026-12-24:** commits 218d2d5 (lookup route), 22f043d (scanner).

## 10. Attested device key

**Not started.**

- Today: `deviceId` is a client-chosen UUID kept in the app's storage (`security/README.md` S16). The root and tamper checks run only on the phone, and the server does not verify them. They warn and never decide (SEC-67).
- Work: a hardware-backed Android Keystore key per install. The server checks its attestation chain and binds the session to that key.
- Order: `server/API.md`, server, Android, then the security docs.

## 11. Phone as library card (HCE)

**Not started.**

- Today: `CLAUDE.md` names the phone as a member card via HCE. No code exists: there is no `HostApduService` in the repo.
- Work: the member taps the phone at the kiosk, and the phone answers the card challenge with a Keystore key. Depends on item 10.
- Contract first in `smart-card/card-spec.md`.
- Open: does the user have a contactless USB reader (ACR122U or similar)? Without one it cannot be shown on the real kiosk.

## 12. Missed performance targets

**Not started.** Source: the Targets table in `optimization/README.md`.

- Browsing memory: RSS 228 to 239 MB on the Xiaomi, against under 150 MB.
- Open: does the target mean RSS or PSS? PSS for each run is in the `results.tsv` files under `optimization/ui-ux/measure/`. Settle this first.
- Self-checkout tap under 1 s: never measured.
- Offline search over 100k books: measured on an emulator only (p95 5.0 ms). Not yet run on a low-cost phone.
- Measure before and after each change.

## 13. Reliable notifications

**Not started.**

- Reservation-ready: a 15-minute WorkManager poll, only while signed in and enabled. No push channel is configured (`android/README.md` Limits).
- Due reminders: re-set only when the app opens. After a reboot or a desk return, one can be missing or fire for a returned book (SEC-68, `security/README.md` known limits).
- Open: push (FCM) or keep polling.

## 14. Librarian shelf inventory by phone

**Not started.**

- Today: `CLAUDE.md` says librarians take shelf inventory with a phone. Not built.
- NFC reads one tag at a time at close range, so a full shelf is slow. Consider the barcode camera from item 9.
- Update 2026-12-28: both the server (`GET /api/desk/lookup`, `POST /api/desk/exit-check`, holds shelf staging/clearing, barcode-based desk returns, optional `ST-000123` copy barcodes, `PUT /api/copies/{copyId}/tag`, kiosk-only `POST /api/me/returns`) and Android librarian mode (staff login, lookup, returns, holds shelf, add books and tag, exit check) are built inside the same app (`WORKFLOW.md`). Shelf inventory itself remains next.
- Decided 2026-12-28: staff access lives inside the same Android app, gated by `/api/staff/login` into separate session states (`StaffActive`, `StaffPasswordChangeRequired`).

## 15. Checks owed on real devices

**Not started.**

- Biometric lock never run on a phone with an enrolled fingerprint (SEC-55, `security/EVIDENCE.md`).
- `NfcGateTest` has run only on an emulator: 2 passed, 1 skipped (the case that needs NFC). Run it on a phone with NFC (SEC-62). Source: `optimization/log/opt-ui-ux.md` line 773.
- `security/EVIDENCE.md` line 31 still says the Android instrumented tests were not run. `optimization/log/opt-ui-ux.md` line 158 records `KeystoreRefreshTokenVaultTest` passing on the Xiaomi, so the SEC-54 and SEC-55 evidence needs an update. Not edited yet.
- CAP file and real card not built (SEC-80, PLANNED). Needs the Oracle Java Card SDK and ant-javacard.

## 16. Member add-ons

**Done 2026-12-25** on the server, the staff web, Android and the desktop app.

- Before: three exclusive member types that only set the annual fee (`server/API.md` "Annual fees").
- Work: one member kind. `STUDENT` and `STAFF` become discount add-ons, granted by staff. Base fee 100000 VND, `STUDENT` 50 % off, `STAFF` 100 % off. Both may be set; the bigger discount counts, they never add up.
- "Bạn đọc ngoài" disappears. The deprecated `memberType` stays for installed app versions that still require it.
- Assumption, not a user decision: the labels "Sinh viên" and "Cán bộ", and that a discount applies to the annual fee only.
- Order: `server/API.md`, server, clients.

## 17. Borrowing tickets

**Done 2026-12-25** on the server, the staff web, Android (ticket code on loans and reservations) and the desktop app (hand over a ready ticket, decide a reported or lost loan). Left: finding a ticket by its code, the check-before-lending list, lending without a tag and cancelling are in the staff web only.

- Before: a reservation held a copy, but nothing tied it to the loan, and the desk typed a tag by hand for each loan.
- Work: a ticket (phiếu mượn, code `PM-000123`) is the borrowing record a reservation or a loan carries. Its status is derived from that reservation or loan, never stored twice.
- Reserving creates the ticket at once. Phone, kiosk and desk checkouts serve the member's reservation ticket, or create one.
- At the desk: check before lending and list every problem, lend without an NFC tag, hand over, take back, cancel.
- A closed ticket is found only by its exact code and shows no member: staff never see reading history.

## 18. Staff web redesign and search with any key

**Done 2026-12-25** on the server and the staff web. Left: the desktop app keeps its own screens. Its member search goes through the same server search, without showing why a row matched; its book search is the catalog search (title, author, ISBN, subject).

- Three pages: **Thành viên**, **Sách**, **Phiếu mượn**. `ADMIN` also gets Báo cáo, Quản trị, Nhật ký and API.
- Each page starts with a search bar and a create button. Choosing a result opens a split view below the list: a sticky info panel on the left, lists on the right that are switched on and off from the panel.
- Search takes any key (member, card, ticket code, barcode, tag, ISBN, title), and the page shows why a row matched.
- The three pages refresh what is on screen every 20 s, without losing scroll, selection or a half-filled form.
- "Tạo phiếu mượn" on a member or a book opens ticket creation with that side filled. When that side has problems, the page stays and shows the reasons.

## 19. Payments: pay what you owe

**Done 2026-12-25** on the server, the staff web, Android and the desktop kiosk. Left: the cash refund is in the staff web only; the QR top-up is still simulated, with no payment gateway (SEC-78); SEC-42 "no refund" is closed only for cash from the balance (SEC-132).

- What was wrong: money is topped up without saying what for, it cannot be taken back (SEC-42), and a fine paid in cash leaves no line in the payment history.
- Work: money exists for two charges only, the annual fee and overdue fines. The member sees the bills and pays exactly what is short, or all of it from the balance. Staff can pay a balance back in cash. One payment history includes cash fines.

## 20. Charge for a lost or damaged book

**Done 2026-12-25** on the server, the staff web (work list, decision, found again, title price), Android (report, withdraw, bill labels) and the desktop app (decision from the member's loans, fine kinds; setting a lost copy back to lendable settles its charge). Left: a price is typed by hand per title in the staff web (else 150000 VND); the desktop app has no price field and no list of all reports; a copy found after its loan was unlinked from the member is refunded by hand.

- A member reports a book lost or damaged, or the server does for a loan more than 30 days overdue. A report charges nothing: the librarian picks one outcome with the amount filled in (`SPEC.md` §6.5, `server/API.md` "Lost and damaged books").
- The charge is a fine of kind `LOST` or `DAMAGED`. A price per title, else 150000 VND; slight damage costs 30 % of it.
- A copy found again drops an unpaid charge or puts a paid one back on the balance, once. After the loan lost its member link the desk refunds by hand.

## 21. Closed reservations keep member and title after history is off

**Done 2026-12-25** on the server. No client change was needed for the fix itself.

- With history off, closed reservations are deleted (at the switch and as each one closes); the retention run deletes old ones (SEC-135).
- `GET /api/me/reservations` gives a session without a fresh password login (a card tap) only the open ones.
