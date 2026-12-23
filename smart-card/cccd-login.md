# CCCD login (chip ID card, ICAO 9303)

Added 2026-12-23. A member whose identity the desk verified can sign in on the Android app with their chip CCCD instead of a library card. The wire contract is `server/API.md` "CCCD login"; this file says how the chip part works and why.

## What the chip offers

Measured on a real Vietnamese CCCD with a probe build of the app (0.1.124 to 0.1.129, since removed):

| Check | Result on the card |
|---|---|
| Opening the chip | PACE with the CAN (the last 6 digits of the 12-digit CCCD number) and BAC with the MRZ both work |
| Data groups | listed in EF.SOD; the app reads only EF.SOD, DG1 and DG15 |
| DG1 | the MRZ; its optional data holds the full 12-digit CCCD number |
| Passive authentication | EF.SOD is a CMS signature by a Document Signer certificate issued by `CN=CSCA Vietnam, serialNumber=001, O=VietNam Government Information Security Commission, C=VN`; the DG hashes match |
| Active authentication | DG15 holds an RSA-2048 key; INTERNAL AUTHENTICATE answers with ISO/IEC 9796-2 scheme 1, SHA-1, implicit trailer `BC` |

## Flow

1. The member types the CAN and holds the card to the phone (`android/.../ui/LoginScreens.kt` `CccdLoginScreen`).
2. The phone opens the chip with PACE and reads EF.SOD, DG1 and DG15 (`android/.../nfc/Cccd.kt`, JMRTD). It never reads DG2 (photo) or DG13 (Vietnamese personal data: hometown, ethnicity, religion, family).
3. It asks the server for an 8-byte nonce (`POST /api/auth/cccd/challenge`) and has the chip sign it (Active Authentication).
4. It sends the three files and the signature (`POST /api/auth/cccd`). The phone decides nothing.
5. The server checks the SOD signature and its chain to the Vietnamese CSCA, the DG1 and DG15 hashes, and the chip's signature over its own nonce. Only then does it read the 12-digit number from DG1 and look for a verified member with that `cccd`.

## Why each check is there

- **Passive authentication** makes the data unforgeable: only the issuer can sign a SOD. On its own it proves nothing about who is holding the card, because the signed files can be copied and sent again.
- **Active authentication** closes that: the chip signs a fresh server nonce with a private key that cannot be read out, and its public key is in DG15, which the SOD signature covers. A copy of the files cannot answer a new nonce.
- **Server-side verification**: a modified app could claim any result, so the phone only carries the bytes.

## Same rights as a card tap

A CCCD login proves that someone holds the chip and knows its 6-digit CAN, which is printed on the card. That is possession, like a library card tap without PIN, so it gets the same limits (`server/API.md`): only on a phone where the member signed in with the password (SEC-119), `amr: ["cccd"]`, no money or personal-data routes, no annual fee.

## Personal data

The CCCD number is personal data (Law 91/2025/QH15). The server already holds `member.cccd` from the desk check and stores nothing new from the chip; audit rows carry the masked number only. The CAN is typed for every login and kept in the app's memory only.
