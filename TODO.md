# TODO

Collected 2026-12-23. All nine items are done. Items marked **Open** wait on a decision.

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
