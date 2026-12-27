# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

3S-MobileApp is a mobile app that serves three subjects:

1. **Smart card development**: working with smart cards from the device (NFC / contactless cards, APDU exchange).
2. **Mobile app optimization**: performance work such as startup time, rendering, memory, battery and app size.
3. **Mobile app security**: secure storage, transport security, platform hardening and protecting the app against tampering.

The app that brings the three subjects together is **ShelfTap**, an NFC smart library app. Members search the catalog and self-checkout by tapping a book's tag. Librarians check books in and out, register members and take shelf inventory with a phone.

- **Chips:** book tags are ISO 15693 (`NfcV`, ISO 28560 data model, AFI/EAS anti-theft bit) and do not use APDUs. Member cards (DESFire/JavaCard, or the phone via HCE) use APDU challenge-response. New members are identity-checked by reading their chip ID card (CCCD, ICAO 9303).
- **Key security rule:** the member app never holds a tag password and never decides whether a book may leave. It only requests a loan; the server records it, and the gate or staff kiosk checks loan status with the server. Reading history is personal data (Law 91/2025/QH15, Decree 356/2025/NĐ-CP) that this project protects at the sensitive level by choice.
- **Optimization topics (course list):** 1 UI/graphics and 2 memory/resources are the main topics, supported by 6 computation (offline full-text search), 7 performance + security, 3 scheduling/multithreading and 5 AI. Every optimization is measured before and after on a low-cost device against these targets: offline search over 100k books under 50 ms, catalog scrolling at 60 fps with covers, memory under 150 MB while browsing, self-checkout tap under 1 s.

Each subject has a source-of-truth folder at the repo root for its docs and specs: `smart-card/`, `optimization/`, `security/`. Write subject material in its own folder, never in another subject's.

The `lab/` folder at the repo root is for storing labs. Put each lab there, not in a subject folder, as `lab/labN/<subject>/` (`smart-card`, `optimization` or `security`, since each subject numbers its labs separately), with a `README.md` that starts with the lab's date and subject.

Keep each subject as its own module or feature area, so that one subject's code and dependencies do not leak into another. Smart-card and security code needs native platform APIs (NFC, Keystore/Keychain), so keep it behind a narrow interface the rest of the app calls.

## Current state

The product spec is `SPEC.md`. The system is a Java Card applet, a JavaFX desktop app, a Java server with PostgreSQL, and an Android app. The card, the server and the Android app exist. The desktop app covers SPEC §4: checkpoint 1, circulation (desk checkout/return/fines), the librarian catalog, fines, reports and Admin tabs (staff accounts and read-only loan policy, shown only for the ADMIN role), member edit, card mark-lost and re-issue, and an ATM-style kiosk (card insert starts a C7 + PIN session, server-side wallet with annual fee and simulated QR top-up, 60 s idle end). The staff web, Android and desktop clients follow the server on fee discounts, borrowing tickets, bills, and lost and damaged books; what each one leaves to another is in `TODO.md` items 16-20.

Build: Gradle 9.4.1 through the wrapper, one multi-project build rooted at `settings.gradle` (`card`, `server`, `desktop`), running on JDK 21. `android/` is its own Gradle build with its own wrapper, so the root build does not need the Android SDK.

| Module | What | Status |
|---|---|---|
| `card/` | Java Card 2.2.2 applet `shelftap.card.LibraryCardApplet`, the wire contract in `smart-card/card-spec.md` | Built, 17 jCardSim tests |
| `server/` | Spring Boot REST API + PostgreSQL. The wire contract is `server/API.md`, and run steps are in `server/README.md` | Staff cards, member & desk circulation (kiosk-only `/api/me/returns`, barcode returns), borrowing tickets, staff search by any key, lookup, holds shelf staging/clearing, exit check, optional `ST-` copy barcodes & tag enrolment, fines, lost and damaged books, bills and payments |
| `android/` | Kotlin + Jetpack Compose member & librarian app, run steps in `android/README.md` | Member mode: account + NFC card login + chip CCCD login (`smart-card/cccd-login.md`), offline catalog search, reserve, loans/renew, self-checkout, reading history, wallet, bills and settle top-up, fine payment, ticket codes, fee discounts, report a book lost or damaged, due + reservation-ready notifications. Librarian mode: staff login, lookup, returns, holds shelf, add books and tag, exit check |
| `desktop/` | JavaFX 21 librarian + kiosk app over `CardService` (jCardSim, PC/SC), `TagReader` (`SHELFTAP_TAG=sim\|pcsc`), `LibraryApi` and `MemberSession` (REST). Run steps in `lab/lab3/smart-card/README.md` (checkpoint 1 notes: `smart-card/checkpoint-1.md`) | Covers SPEC §4: librarian mode (members incl. edit, cards incl. mark lost + re-issue, circulation with ready-ticket hand-over and lost/damaged decisions, catalog, fines, reports, Admin tab for ADMIN only) + ATM-style kiosk with wallet and bills (`SHELFTAP_MODE=kiosk\|desk`) |
| `web/` | Vite + React + TypeScript staff web portal served at `/staff/` by Caddy (same origin `/api`, cookie refresh mode, memory-only access token) | Built: Thành viên, Sách and Phiếu mượn pages (search by any key, ticket lend and return, the list of reported books with the decision and "found again", fines, payments, cash top-up and refund, title price); ADMIN also gets reports, Admin, the request log and the API page; password change. No card/NFC hardware |

Deployment (one VPS, Docker Compose; a push to `main` only tests, and CI deploys `main` when someone starts the `CI` workflow by hand): `deploy/README.md`.

The API contract is `server/API.md`. Change it there first, then change the server and the clients. The security mechanisms built into each function are listed in `security/README.md`.

Commands:
- All root tests: `./gradlew test` (server tests need Docker for Testcontainers)
- Card tests only: `./gradlew :card:test`
- One test: `./gradlew :card:test --tests 'shelftap.card.LibraryCardAppletTest.threeWrongPinsBlockTheCard'`
- Server tests: `./gradlew :server:test`
- Desktop tests: `./gradlew :desktop:test` (the JavaFX UI tests need a display: they skip without one, and fail when `CI` is set; CI runs under `xvfb-run`); run the app: `./gradlew :desktop:run` (`SHELFTAP_API=fake` for UI without a server; `SHELFTAP_MODE=desk` opens the librarian login instead of the kiosk waiting screen)
- Android: `cd android && ./gradlew assembleDebug testDebugUnitTest`
- Staff web: `cd web && npm ci && npm run typecheck && npm test && npm run build` (dev server: `cd web && npm run dev`)

Card code rules:
- Applet code is compiled with `--release 8` against the Java Card API that jCardSim ships. Use only the Java Card subset: `byte`, `short` and `boolean`, no `int`/`long`/`String`, no allocation outside the constructor.
- `smart-card/card-spec.md` §9 lists the jCardSim quirks the applet works around. Read it before touching RSA or APDU lengths.
- A CAP file for the real card is not built yet. That needs the Oracle Java Card SDK and ant-javacard, and gets added when the card arrives.
