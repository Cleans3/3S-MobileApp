# ShelfTap library card: applet spec (v3, 2026-12-22)

This is the wire contract between the Java Card applet (`card/`) and its hosts: the desktop app over a USB reader, and the Android app over NFC. `SPEC.md` §3 says what the card is for; this file says exactly how it works. Function numbers C1–C10 are the ones in `SPEC.md` §3.2.

## 1. Platform

| Item | Choice | Why |
|---|---|---|
| API level | Java Card 2.2.2 (Classic) | jCardSim 2.2.2 is the only jCardSim on Maven Central and is what Lab 1 uses. JCOP 3 (J3H145) and JCOP 4 (J3R180) cards run 2.2.2 applets unchanged. |
| Simulator | jCardSim 2.2.2 | Development and automated tests. Its quirks are listed in §9. |
| Package AID | `F0 53 48 45 4C 46` | `F0` is an unregistered proprietary RID (ISO/IEC 7816-5), then ASCII `SHELF` |
| Applet AID | `F0 53 48 45 4C 46 54 41 50 01` | Package AID + `TAP` + version `01` |
| APDUs | Short APDUs only, CLA `80` | Every response is 255 bytes or less (§9, quirk 1) |

## 2. Cryptography

| Use | Algorithm | Java Card API |
|---|---|---|
| Data encryption (profile, photo) | AES-128-CBC, no padding on the card, fixed all-zero IV (`00`×16, `ZERO_IV`) | `Cipher.ALG_AES_BLOCK_128_CBC_NOPAD` |
| Data key (DK) | 16 random bytes made at issue, never leaves the card | `RandomData.ALG_SECURE_RANDOM` |
| DK at rest | Stored only in two wrapped copies: `wrapPin = AES-128-ECB(KEK_pin, DK)` and `wrapAdmin = AES-128-ECB(K_admin, DK)` | `Cipher.ALG_AES_BLOCK_128_ECB_NOPAD` (one random block, so ECB leaks nothing) |
| DK in use | Unwrapped into a transient key after a correct PIN or admin login, and cleared on select and deselect | `KeyBuilder.TYPE_AES_TRANSIENT_DESELECT` |
| PIN key (v3) | `KEK_pin = first 16 bytes of PBKDF2-HMAC-SHA256(password = PIN, salt, c = 100, dkLen = 32)` (RFC 8018 §5.2, one block), where `salt` is 16 random bytes stored at issue. HMAC-SHA256 (RFC 2104) is built on the card from `MessageDigest`, because Java Card 2.2.2 has no HMAC. 100 iterations is lowered for the course simulation (the lecturer allows it); raise `PBKDF2_ITERATIONS` on a real card after timing it. Argon2 is memory-hard and cannot run in a few KB of card RAM. | `MessageDigest.ALG_SHA_256` |
| Admin key | `K_admin`, 16 bytes per card, set at issue. The server derives it as `first 16 bytes of HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)`. Only the server holds `K_master`. | `AESKey` (persistent) |
| Card key pair | RSA-2048 CRT, generated on the card at issue, public exponent 65537 | `KeyPair.ALG_RSA_CRT`, `LENGTH_RSA_2048` |
| Card signature (C7) | RSASSA-PKCS1-v1_5 with SHA-256 over `cardId ‖ nonce`. The card builds the EMSA-PKCS1-v1_5 block itself and applies the raw RSA private-key operation. | `MessageDigest.ALG_SHA_256` + `Cipher.ALG_RSA_NOPAD`. `ALG_RSA_SHA_256_PKCS1` does not exist before Java Card 3.0.1, and `Cipher.ALG_RSA_PKCS1` signs wrongly on jCardSim (§9). |

The host verifies a C7 signature with standard `Signature.getInstance("SHA256withRSA")`. The server rebuilds the public key from the modulus and the exponent.

**Random values intentionally kept (not padding/IV):**
- **Data key (`DK`)**: 16 random bytes generated at issue so every card has a distinct AES key (even with fixed `ZERO_IV`, two cards with identical profiles produce different ciphertexts).
- **PIN `salt`**: 16 random bytes stored at issue so `KEK_pin` (PBKDF2) differs per card even when two members choose the same PIN.
- **C4 admin challenge** (16 random bytes from the card) and **C7 auth nonce** (32 random bytes from the server): must be fresh and unpredictable to prevent replay attacks.
- **RSA-2048 key pair**: generated randomly on the card at issue so each card has a unique private key. The RSA signature padding (EMSA-PKCS1-v1_5: `00 01 FF…FF 00`) is already fixed and deterministic.

Wrapping DK under the PIN only adds protection if an applet bug ever skips the PIN check. Against someone who dumps the chip, `OwnerPIN` and the 10⁶-value PIN space give no protection, so this rests on the chip's tamper resistance (`SPEC.md` §7).

## 3. PIN

- Exactly 6 ASCII digits (`30`–`39`). Anything else is rejected with `6A80`.
- `OwnerPIN(3, 6)`. Its try counter is persistent and tear-safe: it is decremented before the compare.
- The member picks their own PIN at first use (below); the librarian never sets it. The desktop app refuses `000000`, `123456` and other single-digit or straight runs before sending.
- **Default PIN (v3).** The PIN written at ISSUE is a default PIN: it is always `000000` (since 2026-12-30), the desk shows it once, and the server never sees it. The card sets a persistent flag `mustChangePin = 1` (reported as `flags` b5). While it is set, every command that needs `pinOk` (READ PROFILE, PHOTO READ, and UPDATE PROFILE / PHOTO with a PIN) answers `6984`, so the default PIN opens nothing but CHANGE PIN. The one exception is the session that issued the card, which may still write the profile and photo. CHANGE PIN clears the flag and refuses a new PIN equal to the old one (`6A80`, before a try is used). RESET PIN sets the flag again.
- After 3 wrong tries the PIN is blocked (`6983`). A librarian can also lock the card proactively via `SET LOCK` (`P1=01`); while locked, VERIFY PIN and CHANGE PIN return `6983` immediately without consuming a try. Unlocking via `SET LOCK` (`P1=00`, after C4 admin login) clears the lock and restores the try counter to 3 (`OwnerPIN.resetAndUnblock()`) while keeping the existing PIN. `RESET PIN` (C4) is only for setting a new PIN when the member forgot their PIN. Card authentication (C7) still works while locked or PIN-blocked, so the desk can recognise the card and send the member to a librarian.
- CHANGE PIN and RESET PIN rewrap DK and update the PIN inside one `JCSystem` transaction, so a card pulled mid-command cannot be left with a PIN and a `wrapPin` that disagree.

## 4. State and session

Persistent state: `BLANK` (`00`, applet installed and nothing written) or `ACTIVE` (`01`), plus a 1-byte persistent flag `mustChangePin` (v3, §3) and a 1-byte persistent flag `locked` (`00` = unlocked, `01` = locked by librarian, initialised to `00` at ISSUE). `GET STATUS` reports state `02` (`BLOCKED`) when `locked == 1` OR `triesLeft == 0`, and exposes `locked` in `flags` bit `b4` (`b4 = 1` means locked by librarian; `b4 = 0` with state `02` means blocked by 3 wrong PINs).

Session flags are transient and cleared in `select()` and on deselect:
- `pinOk`: the PIN was verified (`OwnerPIN.isValidated()`).
- `adminOk`: the admin challenge-response succeeded; `adminReset` (v3): it was made with a PIN-reset challenge.
- `issuing` (v3): this session ran ISSUE, so it may write profile and photo with the default PIN.
- `DK`: loaded whenever either flag is set.

**Contactless rule.** Over NFC (`APDU.getProtocol()` media is contactless type A or B) the applet accepts only SELECT, GET STATUS, GET PUBLIC KEY and AUTHENTICATE. Every other command returns `6986`, so a phone can never issue, rewrite or read a card, or try PINs on it.

## 5. Commands

`P` = needs `pinOk`; `A` = needs `adminOk`; `P|A` = either one. Lengths are in bytes.

| C# | Command | CLA INS P1 P2 | Data in | Data out | Needs | NFC |
|---|---|---|---|---|---|---|
| – | SELECT | `00 A4 04 00` | applet AID | – | – | yes |
| C8 | GET STATUS | `80 50 00 00` | – | 13: `cardId`(8) ‖ `state`(1) ‖ `triesLeft`(1) ‖ `flags`(1) ‖ `photoLen`(2) | – | yes |
| C1 | ISSUE | `80 10 00 00` | 30: `cardId`(8) ‖ `PIN`(6) ‖ `K_admin`(16) | – | state `BLANK` | no |
| C2 | VERIFY PIN | `80 20 00 00` | 6: PIN | – | state `ACTIVE` | no |
| C3 | CHANGE PIN | `80 22 00 00` | 12: old PIN ‖ new PIN | – | – (old PIN checked, counts as a try) | no |
| C4 | GET CHALLENGE | `80 24 P1 00` | – | 16: challenge (single use); byte 0 = `P1`, bytes 1–15 random | state `ACTIVE` | no |
| C4 | ADMIN AUTH | `80 26 00 00` | 16: `AES-128-ECB(K_admin, challenge)` | – | a challenge is pending | no |
| C4 | RESET PIN | `80 28 00 00` | 6: new (default) PIN | – | A, made with `P1 = 01` | no |
| C4 | SET LOCK | `80 2A P1 00` | – | – (`P1=01` lock, `P1=00` unlock) | A | no |
| C5 | READ PROFILE | `80 30 00 00` | – | padded profile, ≤ 192 | P | no |
| C6 | UPDATE PROFILE | `80 32 00 00` | padded profile, 16–192, multiple of 16 | – | P\|A | no |
| C9 | PHOTO BEGIN | `80 40 00 00` | 2: padded length `L` (16–8192, multiple of 16) | – | P\|A | no |
| C9 | PHOTO WRITE | `80 42 offH offL` | chunk, 16–240, multiple of 16 | – | P\|A | no |
| C10 | PHOTO READ | `80 44 offH offL` | – (Le = `F0`) | `min(240, L − offset)` bytes | P | no |
| C7 | AUTHENTICATE | `80 60 00 00` | 32: nonce | signature bytes 0–127 | state `ACTIVE` | yes |
| C7 | AUTHENTICATE (part 2) | `80 60 01 00` | – | signature bytes 128–255 | right after part 1 | yes |
| C7 | GET PUBLIC KEY | `80 62 P1 00` | – | `P1=00`: modulus bytes 0–127; `01`: bytes 128–255; `02`: exponent (3) | key generated | yes |

`flags` bits: b0 `pinOk`, b1 `adminOk`, b2 key pair present, b3 photo complete, b4 `locked` (librarian lock), b5 `mustChangePin` (v3: default PIN still in use).

### 5.1 What each command does

- **ISSUE (C1)** stores `cardId` and `K_admin`, sets the PIN, makes a random `salt` and DK, and writes both wrapped copies. It generates the RSA key pair (checkpoint 2), sets the state to `ACTIVE`, and validates the new PIN so the same session can write the profile and photo. The command is rejected with `6985` once the state is `ACTIVE`. Re-issuing a physical card means deleting and reinstalling the applet with GlobalPlatformPro; the server marks the old card ID `revoked`.
- **VERIFY PIN (C2)** returns `9000`, `63Cx` (wrong PIN, x tries left) or `6983` (blocked). On success it unwraps DK with `KEK_pin`.
- **CHANGE PIN (C3)** checks the old PIN (`63Cx` / `6983` as for VERIFY), then rewraps DK under the new `KEK_pin` and updates the PIN, all in one transaction.
- **Admin login (C4)**: GET CHALLENGE `P1` is the purpose (v3): `00` staff maintenance (lock, unlock, profile, photo), `01` forgotten-PIN reset; anything else is `6B00`. The card writes `P1` into byte 0 of the challenge itself, so the host cannot relabel a challenge, and the server answers a `01` challenge only for role `ADMIN` (`server/API.md`). ADMIN AUTH remembers the purpose of the challenge it consumed: RESET PIN needs an admin login made with `01`; SET LOCK and the profile/photo writes accept either. The card gives a 16-byte challenge. The desktop sends it to the server (`POST /api/cards/{cardId}/admin-response`, librarian session required, audit-logged), and the server returns `AES-128-ECB(K_admin, challenge)`. ADMIN AUTH compares the response in constant time and consumes the challenge whether it matches or not. On success it sets `adminOk` and unwraps DK from `wrapAdmin`; on failure it returns `6982`. `K_admin` is a 128-bit key and every challenge is single use, so no attempt counter is needed.
- **RESET PIN (C4)** sets the new PIN (used when the member forgot their PIN), resets the try counter to 3, clears `locked` if set, sets `mustChangePin = 1`, rewraps `wrapPin`, and validates the new PIN, all in one transaction. DK comes from `wrapAdmin` (unwrapped with `K_admin` at ADMIN AUTH), which is how the data survives a forgotten PIN. Needs an admin login with purpose `01` (`6982` otherwise).
- **SET LOCK (C4)** requires `adminOk` (`6982` otherwise) and is rejected over contactless (`6986`). `P1=01` sets `locked = 1` and clears any open PIN session (`pin.reset()`, keeping `dataKey` loaded for the admin session); `P1=00` executes `locked = 0` and `pin.resetAndUnblock()` in a single `JCSystem` transaction, restoring the try counter to 3 while keeping the existing PIN (unblocking both librarian-locked cards and 3-wrong-PIN cards without requiring a new PIN). Any `P1` other than `00`/`01` (or `P2 != 00`) returns `6B00`. While `locked == 1`, VERIFY PIN and CHANGE PIN return `6983` without decrementing tries, and READ PROFILE / PHOTO READ are blocked because `pinOk` cannot be obtained; GET STATUS, AUTHENTICATE (C7), GET PUBLIC KEY and admin commands (C4, RESET PIN, UPDATE PROFILE, PHOTO BEGIN/WRITE with `adminOk`) continue to work.
- **Profile (C5, C6)**: the host builds the TLV (§6) and zero-pads it (`00` bytes) up to a multiple of 16 (minimum 16; data already a multiple of 16 is not padded further). The card stores only `AES-CBC(DK, ZERO_IV, data)` (up to `PROFILE_MAX = 192` bytes, no IV stored alongside) using the fixed 16-byte all-zero IV (`ZERO_IV`). On read it decrypts with `ZERO_IV` and returns the padded plaintext; the host strips trailing `00` bytes and stops TLV parsing at tag `00` (valid tags are `01`–`07`). With no profile stored, READ returns `6A88`.
- **Photo (C9, C10)**: the host resizes the JPEG to at most 8191 bytes and zero-pads it (`00` bytes) up to a multiple of 16, so `L` is at most 8192. Because every valid JPEG ends with the EOI marker `FF D9` (non-zero), stripping trailing `00` bytes on read is unambiguous and lossless. PHOTO BEGIN clears the old photo (no per-photo IV is stored). PHOTO WRITE takes chunks in order: `offset` must equal the bytes written so far (`6B00` otherwise). Chunk 0 is encrypted with `ZERO_IV`; every later chunk continues CBC from the previous stored ciphertext block, so no cipher state is kept between APDUs. PHOTO READ accepts any 16-aligned offset (using `ZERO_IV` at offset 0 and the previous ciphertext block otherwise). It needs the photo to be complete (`6985` otherwise).
- **AUTHENTICATE (C7)** computes `SHA-256(cardId ‖ nonce)`, builds `00 01 FF…FF 00 ‖ DigestInfo(SHA-256) ‖ hash` (256 bytes), applies the RSA private key, and keeps the signature in a transient buffer until part 2 is read. It needs no PIN: card authentication comes before the PIN, so a member never types a PIN into a fake card.

## 6. Profile TLV

Tag (1 byte), length (1 byte), value. The card does not parse it.

| Tag | Field | Format | Max |
|---|---|---|---|
| `01` | Member ID | ASCII | 16 |
| `02` | Full name | UTF-8 | 64 |
| `03` | Date of birth | ASCII `YYYYMMDD` | 8 |
| `04` | CCCD number | ASCII digits | 12 |
| `05` | Phone | ASCII | 15 |
| `06` | Member type | 1 byte: `01` student, `02` staff, `03` public | 1 |
| `07` | Card expiry | ASCII `YYYYMMDD` | 8 |

The worst case is 138 bytes, or 144 after zero-padding (`00` up to a multiple of 16), which fits the 192-byte limit. Valid tags are `01`–`07`, so tag `00` marks the start of padding.

## 7. Status words

| SW | Meaning |
|---|---|
| `9000` | OK |
| `63Cx` | Wrong PIN, `x` tries left |
| `6700` | Wrong data length |
| `6982` | Needs `pinOk` / `adminOk`, or the admin response was wrong |
| `6983` | PIN blocked or card locked by librarian (`locked == 1`) |
| `6984` | v3: the PIN is still the default one (`mustChangePin == 1`): only CHANGE PIN is allowed |
| `6985` | Wrong state: ISSUE on an active card, no challenge pending, photo incomplete, part 2 without part 1 |
| `6986` | Command not allowed over contactless |
| `6A80` | Bad data: PIN not 6 digits, length not a multiple of 16 |
| `6A84` | Too large: profile over 192, photo over 8192 |
| `6A88` | No profile stored |
| `6B00` | Bad offset or parameter in P1P2 (e.g. `SET LOCK` with `P1` not `00`/`01`) |
| `6D00` / `6E00` | Unknown INS / CLA |

## 8. Host flows

**Issue at the librarian desk (contact reader):**
1. The server creates the `card` row, assigns a random 8-byte `cardId`, and derives `K_admin`.
2. The desktop sends ISSUE with the default PIN `000000`.
3. The desktop sends UPDATE PROFILE, then PHOTO BEGIN and PHOTO WRITE ×n.
4. The desktop reads GET PUBLIC KEY ×3 and the server stores the public key against `cardId`.

`K_admin` passes through the desktop's memory once, here. After issue it only exists on the card and as a derivation on the server.

**Desk/kiosk session (`SPEC.md` §3.3):**
1. SELECT, then GET STATUS gives `cardId`.
2. The desktop asks the server for a nonce: `POST /api/cards/{cardId}/challenge` returns 32 random bytes, single use, valid for 60 s.
3. AUTHENTICATE ×2. `POST /api/cards/{cardId}/auth {nonce, signature}`. The server checks the signature and that the card status is `active`.
4. VERIFY PIN, READ PROFILE, PHOTO READ ×n.

**Android card login:** steps 1–3 over NFC. The phone sends no PIN and reads no profile.

**Card authentication at other points of use (v3).** The card has one signing command (C7), used at these points:

| Point | What the card signs (the 32 bytes after `cardId`) | Server check |
|---|---|---|
| Card inserted at the kiosk or desk (login) | `nonce` | `POST /api/cards/{cardId}/auth` |
| Kiosk pays a fine from the wallet | `SHA-256(nonce ‖ "FINE_PAY|<fineId>")` | `POST /api/me/fines/{fineId}/pay-from-balance` |
| Kiosk creates a QR top-up order | `SHA-256(nonce ‖ "TOPUP|<amountVnd>")` | `POST /api/me/topups` |

Each `nonce` is a fresh single-use 32-byte value from `POST /api/cards/{cardId}/challenge` (60 s). Hashing the transaction text into the signed value binds the signature to that one payment or amount, with no new card command. Payments run inside a kiosk session that already passed C7 and the PIN.

**First use and forgotten PIN (v3).** Issue: the desk uses the default PIN `000000` (the same for every card, since 2026-12-30), ISSUE stores it with `mustChangePin = 1`, and the desk shows it once. First use at the kiosk: C7, VERIFY PIN with the default PIN, GET STATUS shows b5, and the kiosk asks for a new PIN twice and sends CHANGE PIN before it opens the member screen. Forgotten PIN: an `ADMIN` checks the member's ID card, then GET CHALLENGE `P1=01`, the server's answer (`ADMIN` only), ADMIN AUTH, RESET PIN with the default PIN `000000`, and the member changes it at the next use.

Over the contact reader the PIN travels in clear between the PC and the card; no secure channel is used. Malware on the desk PC is in the threat model (`security/`), not handled on the card.

## 9. jCardSim 2.2.2 quirks (probed 2026-11-12)

Each item was reproduced with a probe applet run on `jcardsim-2.2.2.jar` from Lab 1 (SHA-1 `9dfb3223…`).

| # | Quirk | How the applet handles it |
|---|---|---|
| 1 | A 256-byte response (`Le = 00`) fails with SW `0003` (`APDUException.BAD_LENGTH`); 255 bytes works | Every RSA-sized output is split into two 128-byte parts (§5) |
| 2 | `RSAPublicKey.getModulus` writes 257 bytes (a leading `00` sign byte) | Write into a 258-byte buffer and keep the last 256 bytes |
| 3 | `Cipher.ALG_RSA_PKCS1` with the private key builds a 61-byte padded block (`01`, 8×`FF`, `00`, data) and zero-fills the rest, so the signature fails `SHA256withRSA` verification | Not used. The applet builds the PKCS#1 v1.5 block itself (§2). |
| 4 | `Cipher.ALG_RSA_NOPAD` rejects a 256-byte input (`CryptoException.ILLEGAL_USE`) but accepts the same block as 255 bytes (leading `00` dropped). A real card needs 256. | The applet passes 256 and retries with the last 255 bytes on `ILLEGAL_USE`. Both forms give the same value, and the simulator output verified with `SHA256withRSA`. |
| 5 | `Signature.ALG_RSA_SHA_256_PKCS1` is missing from the 2.2.2 API | See quirk 3; SHA-256 itself (`MessageDigest.ALG_SHA_256`) works |
| 6 | Re-selecting the applet does not clear a `TYPE_AES_TRANSIENT_DESELECT` key | `select()` clears the session itself (§4) |
| 7 | `APDU.getProtocol()` always reports contact (`00`) | The contactless rule is only testable on the real card |
| 8 | jCardSim 3.x is not on Maven Central (only 2.2.1 and 2.2.2) and has no GitHub release | Stay on 2.2.2 and the Java Card 2.2.2 API |
| 9 | `APDU.setOutgoing()` does not return the command's Le | PHOTO READ always returns a fixed 240-byte chunk (less at the end) instead of honouring Le |
| 10 | `Simulator.installApplet(aid, class)` passes empty install parameters, so the usual `register(bArray, bOffset + 1, bArray[bOffset])` fails | Tests install with GlobalPlatform-style parameters (AID length, AID, empty privileges, empty applet data) |

**Check on the real card when it arrives:** RSA-2048 key generation time at ISSUE; that the 256-byte NOPAD path signs and verifies without the retry; that the contactless rule returns `6986` from the phone; and free EEPROM after ISSUE plus an 8 KB photo (about 10 KB is needed).

## 10. Checkpoint staging

| Checkpoint | Card scope |
|---|---|
| 1 (2026-11-30) | ISSUE without key generation, VERIFY / CHANGE / RESET PIN with the 3-try limit, admin challenge-response, GET STATUS, profile and photo stored in clear |
| 2 (2026-12-14) | DK and both wraps; profile and photo AES-encrypted; RSA key pair at ISSUE, GET PUBLIC KEY, AUTHENTICATE |
| 3 (2026-12-28) | No new card commands. The desktop app and the server complete the flows in §8. |

The host-side command set is the same at every checkpoint. Checkpoint 2 changes how the card stores data, not the wire format.

As of 2026-12-22 the applet in `card/` implements checkpoints 1 and 2, active librarian lock/unlock (`SET LOCK`, v2), and v3: PBKDF2 PIN key, default PIN that must be changed, purpose-tagged admin challenges.

## Thay đổi so với v1

- **Khóa / mở khóa chủ động (`SET LOCK`, `80 2A P1 00`):** thêm cờ lưu liên tục `locked` (1 byte, khởi tạo `0` khi ISSUE) và bit `b4` trong `flags` của `GET STATUS`. `GET STATUS` báo state `02` (`BLOCKED`) khi `locked = 1` hoặc `triesLeft = 0` (`b4 = 1` là thủ thư khóa; `b4 = 0` mà `state = 02` là khóa do sai PIN 3 lần). `SET LOCK` cần `adminOk` (C4), bị chặn qua NFC (`6986`): `P1 = 01` khóa thẻ và xóa phiên PIN; `P1 = 00` mở khóa và gọi `pin.resetAndUnblock()` trong một `JCSystem` transaction (khôi phục 3 lượt thử, giữ nguyên PIN cũ, không bắt đặt PIN mới). `RESET PIN` (`80 28 00 00`) chỉ còn dùng khi quên PIN.
- **Bỏ chuỗi ngẫu nhiên trong mã hóa dữ liệu (IV và phần đệm cố định toàn `0x00`):** AES-128-CBC cho hồ sơ và ảnh dùng IV cố định 16 byte `0x00` (`ZERO_IV`); mảng `profile` thu gọn còn `PROFILE_MAX = 192` byte (bỏ 16 byte IV lưu kèm) và bỏ mảng `photoIv` (16 byte). Phía máy tính đổi phần đệm từ ISO 7816-4 (`80 00…`) sang đệm toàn `0x00` đến bội số 16 byte (bội số 16 không đệm thêm); `ProfileTlv.decode` dừng ở tag `0x00`, ảnh JPEG kết thúc bằng `FF D9` nên bỏ `0x00` cuối an toàn. Giữ nguyên các giá trị ngẫu nhiên không phải phần đệm (DK, salt của PIN, challenge C4, nonce C7, cặp khóa RSA).

## Thay đổi so với v2 (2026-12-22)

- **Khóa dẫn xuất từ PIN dùng PBKDF2:** `KEK_pin = 16 byte đầu của PBKDF2-HMAC-SHA256(PIN, salt, 100 vòng)` thay cho một lần SHA-256. HMAC-SHA256 tự cài trên thẻ bằng `MessageDigest` (Java Card 2.2.2 không có HMAC). Số vòng giảm còn 100 để mô phỏng chạy nhanh (cô cho phép). Khóa dữ liệu DK (master key, 16 byte ngẫu nhiên) vẫn được bọc hai lần: dưới `KEK_pin` và dưới `K_admin`. Test `pinKeyIsPbkdf2HmacSha256OfThePin` so với `PBKDF2WithHmacSHA256` chuẩn của JDK.
- **PIN mặc định, bắt đổi lần đầu:** ISSUE đặt cờ lưu liên tục `mustChangePin = 1` (bit `b5` của `flags`). Khi cờ còn bật, mọi lệnh cần `pinOk` trả `6984`, trừ phiên vừa phát hành (ghi hồ sơ, ảnh). CHANGE PIN xóa cờ và từ chối PIN mới trùng PIN cũ (`6A80`, không trừ lượt thử). RESET PIN bật lại cờ.
- **Thử thách C4 có mục đích:** GET CHALLENGE `P1 = 00` (bảo trì: khóa, mở khóa, sửa hồ sơ, ảnh) hoặc `01` (cấp lại PIN khi quên). Thẻ tự ghi `P1` vào byte 0 của thử thách; máy chủ chỉ trả lời thử thách `01` cho tài khoản `ADMIN`; RESET PIN chỉ chạy sau một lần đăng nhập quản trị với `01`.
- Không đổi định dạng ISSUE, VERIFY, CHANGE PIN, hồ sơ, ảnh và C7. Xác thực ở điểm thanh toán, nạp tiền và cổng ra vào dùng lại C7, ký `SHA-256(nonce ‖ giao dịch)` (§8).
