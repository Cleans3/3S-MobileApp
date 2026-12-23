# CSCA trust anchors for CCCD login

Every `*.pem` here is trusted to issue the Document Signer of a chip ID card (`shelftap.cccd.csca`). Add a certificate only
after checking its fingerprint: whoever holds its private key can sign an ID card this server accepts.

## csca-vietnam-001.pem

| | |
|---|---|
| Subject (self-signed) | `CN=CSCA Vietnam, serialNumber=001, O=Vietnam Government Information Security Commission, C=VN` |
| SHA-256 | `6F:0A:20:D6:3A:43:FC:58:9E:AF:0D:8C:52:11:3A:2A:8B:FA:34:1C:6F:2F:AB:04:12:12:38:AA:0C:22:B1:A9` |
| Certificate serial | `043E4658E0BA6CAE891FBCC9EADFCF6C6BCBA55F` |
| Key | ECDSA P-384, SHA-384 |
| Valid | 2021-01-19 to 2046-04-13 (private key usage period ended 2026-01-21) |

Taken 2026-12-23 from public third-party copies, not from the government: its CRL URL `http://ca.gov.vn/csca-vietnam.crl`
answered 404 and no official download was found. The same bytes (same fingerprint) are in:

- VNPT eKYC NFC SDK, `ICNFCCardReader.framework/masterList.pem` (GitHub `definev/vnpt_ekyc`, `MobileTeamIC/ic_nfc_flutter_plugin`)
- GitHub `thieutv/ReadCardWithNFC`, `app/src/main/assets/CSCAVietnam.pem` (first committed 2021-06-24)
- GitHub `phungtiep/CheckID`, `checkid.framework/CSCA Vietnam.cer`

This is not the passport CSCA (`CN=CSCA ePassport Vietnam`, in the German BSI master list), which is deliberately not trusted here.

Limits: no CRL check. Cards whose Document Signer was issued by a later CSCA (the signing period above has ended) need that
certificate added next to this one; until then their login answers `CCCD_AUTH_FAILED` and the audit says `UNTRUSTED_CSCA`.
