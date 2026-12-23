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

1. The member picks one of the accounts this phone trusts and holds the card to the phone. The app uses that account's stored CAN (below); there is no CAN field.
2. The phone opens the chip with PACE and reads EF.SOD, DG1 and DG15 (`android/.../nfc/Cccd.kt`, JMRTD). It never reads DG2 (photo) or DG13 (Vietnamese personal data: hometown, ethnicity, religion, family).
3. It asks the server for an 8-byte nonce (`POST /api/auth/cccd/challenge`) and has the chip sign it (Active Authentication).
4. It sends the three files and the signature (`POST /api/auth/cccd`). The phone decides nothing.
5. The server checks the SOD signature and its chain to the Vietnamese CSCA, the DG1 and DG15 hashes, and the chip's signature over its own nonce. Only then does it read the 12-digit number from DG1 and look for a verified member with that `cccd`.

## Why each check is there

- **Passive authentication** makes the data unforgeable: only the issuer can sign a SOD. On its own it proves nothing about who is holding the card, because the signed files can be copied and sent again.
- **Active authentication** closes that: the chip signs a fresh server nonce with a private key that cannot be read out, and its public key is in DG15, which the SOD signature covers. A copy of the files cannot answer a new nonce.
- **Server-side verification**: a modified app could claim any result, so the phone only carries the bytes.

## Same rights as a card tap

A CCCD login proves that someone holds the chip. The CAN opens the chip but is printed on the card and, since 2026-12-24, stored on the trusted phone, so it is not a second factor: the login is possession only, like a library card tap without PIN, so it gets the same limits (`server/API.md`): only on a phone where the member signed in with the password (SEC-119), `amr: ["cccd"]`, no money or personal-data routes, no annual fee.

## Personal data

The CCCD number is personal data (Law 91/2025/QH15). The server already holds `member.cccd` from the desk check and stores nothing new from the chip; audit rows carry the masked number only.

## The CAN on a trusted phone

The member does not type the CAN. A password login answers it (`cccdCan` in `server/API.md`, the last 6 digits of the desk-verified `member.cccd`; null without a verified CCCD), and only that route does.

- The app keeps one CAN per trusted account, with the member's id, name and email, in one blob encrypted with its own Android Keystore key (`android/.../data/TrustedAccountStore.kt`).
- A phone trusts at most 3 accounts (`max_trusted_accounts`); one more drops the least recently used account and its CAN.
- An account and its CAN are deleted when its trust ends (`android/.../session/SessionManager.kt`):
  - 90 days without a password login;
  - the member removes it from the list on the CCCD login screen (that account only), or erases their library account;
  - a password change or recovery on this phone;
  - a refresh the server refuses (`TOKEN_INVALID`, `TOKEN_REUSED`): the session ran out or was ended elsewhere;
  - a CCCD login answered `DEVICE_NOT_TRUSTED`;
  - a password login that returns no CAN, or that must change the password first.
- A new fingerprint that invalidates the biometric lock key deletes every trusted account.
- Signing out keeps the trust (changed 2026-12-24): otherwise the list is empty exactly when the CCCD login is wanted. The member's name stays on the sign-in screens of that phone until removed; the login still needs the card.
- A change made on another device reaches the phone only at its next refresh or CCCD tap. The server refuses the login from the moment of the change.
- With no trusted account the CCCD login button is not shown. A CAN that no longer opens the chip (a new card) is replaced at the next password login.
- The request log stores no response body, so the CAN is in no server log.
