# TODO

Collected 2026-12-23. Items without a status line are not started. Items marked **Open** wait on a decision.

## 1. CCCD login with trusted accounts

Goal: a member taps their chip CCCD to sign in without typing the CAN (the last 6 digits of the 12-digit CCCD number).

- After a password login, the phone trusts that account (SEC-119). The server returns that member's CAN, taken from the desk-verified `member.cccd`. A member with no CCCD on file gets none.
- The app stores each trusted account's CAN encrypted with the Android Keystore, bound to that account.
- The CCCD login screen shows a list of the trusted accounts by name. The member picks one, taps their card, and the app opens the chip with that account's CAN. There is no CAN input field.
- If no account on the phone is trusted, the CCCD login button is not shown at all.
- Adding another account, or a CAN that no longer opens the chip (a new card), goes through email + password login, which stores the new CAN.
- "Log in with email and password" on that screen is a real button with a return-arrow icon.
- The stored CAN is deleted whenever the trust ends: 90 days without a password login, sign-out, the session ended from another device, or a password change.
- Order of work: `server/API.md` (new field) first, then the server, then Android.
- Docs: `smart-card/cccd-login.md` (currently says the CAN is kept in memory only), and a new SEC entry in `security/README.md` saying the CCCD login becomes possession only.
- When one more account signs in with its password than the phone may hold, the least recently used account drops out and its stored CAN is deleted.
- Decided: at most 3 trusted accounts per phone, kept as a setting, not a constant in the code.
- **Status 2026-12-24:** server done (`cccdCan` on password login), docs done (`server/API.md`, `smart-card/cccd-login.md`, SEC-127). Android is not part of this change.

## 2. Card login screens (library card and CCCD)

- The CCCD screen uses the same layout as the library card screen, but the card tilts to the right and the card picture matches the colours and layout of a real CCCD.
- Both screens drop the text at the bottom. The screen itself says what to do next.

## 3. Navigation

- Screen A (the first screen when the app opens) cannot be reached again after tapping Start, Login, Register or anything else. The screens switch between each other without ever going back to it.
- The phone's back button does not go back correctly. From the catalog without login it does not return to screen A, and the same happens on Login and Register.
- Fix: one back stack, so back always returns to the screen before.

## 4. Screen A and the login page

- Remove "Create a new account" from screen A. Registering is reached from the login page.
- On the login page, the register option sits below the fold with no hint to scroll. Add a pulsing arrow to show there is more below.
- Replace the library card button and the CCCD text link with one button split in the middle: left "Thẻ thư viện" with a book icon, right "CCCD" with a card icon.
- Below it: "Chưa có tài khoản? **Đăng ký ngay!**", with "Đăng ký ngay!" emphasised and opening the register screen.
- Animation: on "Get started", the login panel slides up and screen A's options fade out over the same background. On the login page, pulling down shows an arrow at the top of the panel, and pulling down again slides the panel down and reverses the animation. The back button does the same.

## 5. Admin logging

- Decided: mainly an action log, backed by verbose server-side API logs. Each request records the user, `deviceId`, route, outcome or error code, and time.
- An admin page (ADMIN role) lists it with filters: device, user, action/route, error code, time range.
- The server already writes audit rows, but no endpoint shows them yet. Reuse them for the actions and add the request log beside them.
- Book titles and anything that reveals what a member reads stay out of the log (reading history is sensitive personal data). Entries are kept for 30 days.
- **Status 2026-12-24:** done on the server and the staff web page **Nhật ký** (SEC-128). Android still has to send `X-Device-Id`.

## 6. Member app UI

- Many screens show no error message or error screen when something fails. Go through them and add them.
- The reservation list shows no book covers.
- The wallet icon looks like a terminal icon. Use a wallet icon.
- Example of a wrong message: as `fakeaccTHD@gmail.com` on "Cám ơn người lớn", the reserve button said "Còn 1 bản trên kệ · Mượn ngay". This goes away with item 8.

## 7. Reserve with a quantity dialog

- Decided: a member still reserves 1 copy per title (`ALREADY_RESERVED` stays). No quantity control.
- Tapping Reserve opens a confirmation dialog (how many copies are free, pickup window) instead of reserving at once.
- Race condition: someone else can take the last free copy while the dialog is open. The server must hold each copy for one reservation only, and the loser gets a clear answer. The app then shows "Someone has just reserved this book", reloads the count, and offers to join the queue when none is left.
- Check the server: the reservation repository already uses `PESSIMISTIC_WRITE` locks. Add a test with two members reserving the last free copy at the same time.
- **Status 2026-12-24:** server done (`expect: "SHELF"`, `COPY_TAKEN`, concurrent test). The dialog is Android work.

## 8. Remove the "last copy stays on the shelf" rule

- Today, with exactly 1 copy free, a reservation is refused (`COPY_AVAILABLE`) and the last copy stays for whoever comes in (`SPEC.md` §6.3). Remove this: a member in the library also uses the app, reserving with the barcode/NFC or borrowing directly with the NFC tag.
- Decided: a copy held for someone else cannot be borrowed off the shelf (`RESERVED_BY_OTHER` when no other free copy exists). The person at the shelf checks the app for what's free and reserves there.
- Change `SPEC.md` §6.3 and `server/API.md` `POST /api/reservations` first, then the server and the clients.
- **Status 2026-12-24:** done in `SPEC.md`, `server/API.md`, the server and the staff web. Android still has to drop `COPY_AVAILABLE`.

## 9. Barcode scanner in the app

- Scan a book's barcode with the camera instead of relying only on its NFC tag.
- Decided: look up and reserve only. Borrowing stays NFC only, because a printed barcode can be photographed and would not prove the book is in hand.
- New dependency: CameraX + ML Kit barcode scanning.
- **Status 2026-12-24:** server done (`GET /api/catalog/lookup`). The camera scanner is Android work.
