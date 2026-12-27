# ShelfTap Library Workflow

This document explains why ShelfTap's library workflows are designed the way they are, what NFC tags and phones can and cannot do, and what risks honestly remain without gate hardware or cryptographic book tags. It covers the server contract in `server/API.md` and `SPEC.md`.

Assumptions: a small university library, Android phones for members and staff, cheap NTAG (7-byte UID) or ISO 15693 (8-byte UID) stickers read at 1–4 cm, static UIDs stored on the server, no doorway gate antennas, and a server that makes every lending decision.

## 1. Actors

| Actor | Tool | Role |
|---|---|---|
| Guest | Android app | Searches the catalog offline or online; cannot borrow or reserve. |
| Member | Android app, desk, kiosk | Reserves, self-checks out by NFC tap, views loans/bills/tickets, renews, reports lost or damaged books, returns at the desk or a PIN-authenticated kiosk. |
| Librarian | Android phone (staff shell), staff web, desktop | Looks up copies, checks books in and out, manages the holds shelf, enrols copy barcodes and NFC tags, runs exit checks, verifies identity, handles cards and fines (desktop/web). |
| Admin | Staff web, desktop | Manages staff accounts, policy view, reports, request log, and API docs. |

## 2. Traditional library flows and why each step exists

| Flow | Actor(s) | Why it exists (what breaks without it) | Cost |
|---|---|---|---|
| Join & verify | Reader, Desk | Ties verified identity (CCCD) to loans, fines and loss; blocks throwaway accounts. | ID check and account setup. |
| Find | Reader | Locates title, availability and shelf without blind browsing. | Catalog and shelf upkeep. |
| Reserve | Reader | Queues scarce titles fairly (FIFO) and holds shelf copies briefly. | Queue and expiry handling. |
| Fetch | Shelver, Desk | Pulls a reserved copy before a walk-in takes it; saves wasted trips. | Walking time per hold. |
| Holds shelf | Desk, Reader | Separates promised books from open browsing and gives one pickup spot. | Shelf space, expiry clearing, privacy risk. |
| Borrow | Reader, Desk | Binds a copy to a verified member after checking limits, overdue loans, unpaid fines, annual fee and holds. | Desk queue, scanning. |
| Exit check | Staff, Door | Detects or deters unrecorded removal of books. | Staffed door or gate antennas. |
| Renew | Reader, Desk | Extends a loan when nobody else waits in the queue. | Queue check. |
| Return | Reader, Desk, Kiosk | Proves physical receipt, stops late fees, checks damage, routes the copy. | Desk bottleneck, drop-box lag. |
| Reshelve | Shelver | Restores home shelf location and clears expired holds. | Recurring manual labour. |
| Overdue | Server, Desk | Recovers scarce stock through fines and borrowing blocks. | Follow-up and disputes. |
| Lost / damaged | Reader, Desk | Keeps catalog truth honest and bills replacement without ghost copies. | Inspection and refunds. |
| New book / copy | Cataloguer | Gives each title metadata and each physical copy its own barcode, tag and shelf. | Labelling and mix-up risk. |
| Inventory | Shelver, Admin | Reconciles database vs shelves; catches theft, mis-shelving and ghost loans. | Slow manual sweep. |
| Weeding | Cataloguer, Admin | Withdraws obsolete or damaged copies so availability stays honest. | Review and DB updates. |

## 3. What NFC tags and phones remove vs cannot remove

| Removes or shrinks | Cannot remove (and why) |
|---|---|
| Checkout queues: a member's phone taps the book and calls `POST /api/loans`. | **Walk-through theft detection:** 1–4 cm NFC cannot span a doorway; there is no passive antenna alert. |
| Manual ID typing at the desk and during tag enrolment. | **UID cloning:** cheap static UID tags clone in seconds; reading a UID does not prove the physical book is present. |
| Blind lookups inside covers when checking returns or holds. | **Location/root proof:** GPS and device-integrity flags are client claims only (`X-Device-Integrity` is logged, never trusted). |
| Policy drift: the server enforces every limit, fee and hold rule uniformly. | **Physical work and judgement:** fetching, reshelving, face-vs-CCCD checks, damage grading. |
| Slow copy creation when no barcode printer is ready (optional `ST-000123`). | **Bulk inventory:** tapping stickers inside covers one by one is slower than camera barcode sweeps along spines. |
| | **Unassisted remote returns:** a return without staff sight or a drop-box sensor cannot prove the book arrived. |

## 4. Answers to the four core design questions

### What stops someone walking out with a book?
Nothing on the tag itself does. A phone reads 1–4 cm, so there is no walk-through detection without HF/RFID gate antennas and a security bit. ShelfTap relies on three layers instead:
1. **Verified identity before the first loan:** desk CCCD check (`identityVerified = true`) ties loans and replacement prices to a real person.
2. **Exit check (`POST /api/desk/exit-check`):** staff tap a book leaving the door and get a full-screen green (`onLoan: true`) or red (`onLoan: false`) screen with the title, cover and barcode. Matching the cover and barcode on screen catches swapped stickers and fake member screenshots. The staff token authorises the call; the separate gate key (`X-Gate-Key` on `GET /api/gate/{tagId}`) never enters the phone.
3. **Shelf inventory (planned, `TODO.md` item 14):** periodic sweeps find what quietly disappeared.

A real doorway gate would ask the server the same `onLoan` question.

### What is the shortest secure borrowing process?
Verified signed-in member, **one NFC tap** on the book (`POST /api/loans` with `Idempotency-Key`), server decides and returns the loan with ticket code (`PM-000123`) and due date. This already exists. It is not shortened to a camera barcode scan, because a photo of a barcode works from home without touching the book.

### Why does a holds (pre-order) shelf exist?
Three practical reasons: (a) a book already returned for a waiting reader must not be taken by a walk-in, (b) the reader finds their reserved book in one predictable place, and (c) staff fetch shelf holds in one round instead of ad-hoc trips.

Privacy rule: no reader names on open holds-shelf slips. The app shows the reader their ticket code and copy barcode; on the staff phone's holds-shelf list, ticket code and barcode identify the book instead of a name. (For backward compatibility, `GET /api/desk/holds` still carries member fields used by desktop/web.)

### Must the librarian move the book to the holds shelf?
- **Returned book someone waits for (`WAITING -> READY`):** yes. It is already in staff hands at the desk and must not go back to the open stacks.
- **Shelf hold (`fromShelf = true`):** useful, not a lock. The reader who arrives first may take it straight from the open shelf and tap to borrow. Staging is a recorded fact (`copy.holds_shelf_at`), never a permission required before pickup, and it does not extend the pickup deadline (`readyAt` stays unchanged).
- **While unstaged**, a walk-in tapping a `fromShelf` held copy can still borrow it if another free copy exists (hold swap shifts the hold automatically and keeps its deadline). **Once placed on the holds shelf** (`holds_shelf_at` set), a copy is never swapped away (`RESERVED_BY_OTHER`).

Hold exchange (letting two readers with holds on the same title take either copy) was dropped after review: it creates AB-BA deadlock risk and could silently displace a staged hold back to the open shelf for a rare case.

## 5. Chosen flows step by step

1. **Quick lookup (`GET /api/desk/lookup?code=`):** staff tap NFC or scan barcode/ISBN. `code` is trimmed (upper-cased for tag match only), never put in a URL path, and the request log drops query strings. Response carries no member data and classifies the copy as `READER`, `HOLDS_SHELF`, `OPEN_SHELF` or `OFF_SHELF`.
2. **Return (`POST /api/desk/returns` or kiosk `POST /api/me/returns`):**
   - Desk accepts `{ tagId }` or `{ barcode }` (exactly one). Returns `ReturnResult` with overdue fine and `held` / `heldFor`, telling staff to place the copy on the open shelf or the holds shelf.
   - `POST /api/me/returns` is **kiosk only** (`amr` contains `pin`, proved by `CARD_PIN`). Password, plain NFC card and CCCD sessions get `403 STEP_UP_REQUIRED`, closing the remote-return hole where a member could close a loan from home with a copied tag ID. A kiosk must still stand in staff sight or have a drop box because a cloned static UID also works there.
3. **Holds shelf (`GET /api/desk/holds`, `GET /api/desk/holds/to-clear`, `POST /api/desk/holds-shelf`, `POST /api/desk/open-shelf`):**
   - State rests on one nullable column, `copy.holds_shelf_at`:
     - **To fetch:** `READY` reservation whose held copy has `holds_shelf_at` null.
     - **Ready for pickup:** `READY` and `holds_shelf_at` set.
     - **To put back:** `LENDABLE` copy with `holds_shelf_at` set, no `READY` hold, not on loan.
   - Staging a copy with a `READY` hold sets `holds_shelf_at` (idempotent). Staging a free copy moves the title's earliest-deadline unstaged `fromShelf` hold onto it and sets `holds_shelf_at`; the copy left behind stays on the open shelf. `readyAt` is untouched.
   - Lending clears `holds_shelf_at`, and changing a copy away from `LENDABLE` (`LOST`, `WITHDRAWN`) clears it too, so lost or withdrawn books never linger in "To put back" or resurrect as staged when found.
   - A partial unique index on `reservation (held_copy_id) where status = 'READY'` guarantees at most one `READY` reservation per copy.
4. **Member reservation & pickup:** `Reservation` returns `onHoldsShelf`, `barcode` (only while `READY`), and `shelf` (only while `READY` and not staged), so the app tells the reader either "at shelf X" or "on the holds shelf" with the barcode to match.
5. **New book & tag enrolment (`POST /api/titles/{titleId}/copies`, `PUT /api/copies/{copyId}/tag`):**
   - An ISBN identifies the **title**; each physical **copy** needs its own barcode and (for phone self-checkout) NFC tag.
   - `barcode` is optional on copy creation: omitting it (or sending blank) generates `ST-000123` from a PostgreSQL sequence, skipping any barcode already taken without aborting the transaction.
   - `PUT /api/copies/{copyId}/tag` assigns or replaces a 14- or 16-hex UID. It rejects tags already on another copy, refuses replacing a different tag unless `replace: true`, and refuses changing the tag of a copy that is on loan (otherwise a loaned tag placed on another book would pass the exit check).
6. **Exit check (`POST /api/desk/exit-check`):** staff tap or scan a copy; server returns `{ copyId, title, coverUrl, barcode, onLoan }` with no member data and audits `EXIT_CHECK` against `copyId` (never logging the tag or barcode).

## 6. Threats and what honestly remains

| Threat | What stops or detects it | What honestly remains |
|---|---|---|
| Walk out without borrowing | Exit check phone tap, staff sightline, planned inventory. | Unchecked doorway = undetected theft until inventory. |
| Peel or swap tags between books | Exit check and return show cover, title and barcode. | Succeeds if staff never glance at title/cover vs physical book. |
| Clone a static NFC UID | Audit trail, policy limits, verified identity, exit check. | Cheap static UIDs cannot prove authenticity; production needs NTAG 424 DNA or similar. |
| Close a loan from home (`POST /api/me/returns`) | Restricted to `CARD_PIN` kiosk sessions (`403 STEP_UP_REQUIRED` otherwise). | A cloned tag still works at an unsupervised kiosk; requires staff sightline or a drop box. |
| Take another reader's staged hold | Staged copies are never swapped (`RESERVED_BY_OTHER`); ticket codes replace names on slips. | Someone could still physically grab a book off an open holds shelf until stopped at exit. |
| Move a loaned book's tag to pass exit check | `PUT /api/copies/{copyId}/tag` returns `409 CONFLICT` while on loan. | Physical peeling of stickers stays possible; tamper-evident stickers help. |
| Fake exit screenshot | Live staff scan via `POST /api/desk/exit-check` (staff token). | Staff trusting a member's screen instead of scanning get fooled. |
| Privacy leak on holds shelf or lookup | `lookup`, `exit-check`, `to-clear` carry no member data; tag/barcode stay out of URL paths and logs. | `GET /api/desk/holds` still carries member fields for desktop/web staff desks. |
| Staff phone left unlocked | Short staff session TTL (12 h idle / 24 h max), 5-min re-auth on sensitive routes, audit log. | Unlocked staff phone can still run returns, exit checks or holds moves until revoked. |
| Concurrent races on holds | Row locks (`member -> copy -> reservation`), `for update of r skip locked` on free-copy staging, `expireHolds` locking each due row, partial unique index on `READY` `held_copy_id`. | Under heavy contention the loser gets `409 CONFLICT` and retries. |

## 7. Not built in this phase

- **Shelf inventory** (`TODO.md` item 14): spine barcode sweep returning missing, misplaced and ghost-loan buckets.
- **Member search & lending for readers without a phone** on mobile (already on staff web and desktop).
- **ISBN autofill:** omitted because Open Library missed Vietnamese titles in testing and Google Books rate-limits unauthenticated calls.
- **Gate hardware** and cryptographic tags (NTAG 424 DNA).
