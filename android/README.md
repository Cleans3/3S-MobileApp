# ShelfTap Android member app

Kotlin + Jetpack Compose member app with Glass UI and hardware-backed security. Wire contract: `../server/API.md`. Card contract: `../smart-card/card-spec.md` §8 ("Android card login").

This is the member app, and the same install is the librarian's desk tool: the login decides which one opens (see "Librarian mode").

Screens: password login, card login (NFC), forced password change, biometric unlock, catalog search and title detail (reserve), personalized suggestions, my loans (renew, ticket code, report a book lost or damaged and withdraw that report, pay unpaid fines from wallet balance), self-checkout (tap a book tag), reservations (ticket code, shown large once a copy is ready, with the copy, where it is and a "tap to borrow" button), wallet (what you owe now with "pay all from balance" or a top-up of exactly the shortfall, balance, recent transactions, simulated QR top-up with 3 s status polling), reading history, my data (JSON export and erasure), account (privacy toggle, due-date and reservation-ready notifications, biometric lock, change password, signed-in devices with sign-out, logout).

## Librarian mode

"Đăng nhập thủ thư" on the login page takes a staff username and password (`POST /api/staff/login`). An account with role `LIBRARIAN` or `ADMIN` gets five screens instead of the member app; a new account changes its password first. The role in the token only picks the screens, and the server decides every call.

| Screen | What it does |
|---|---|
| Quét | Tap or scan any book: what it is, where it belongs, and the one next action |
| Nhận trả | Return tap after tap; each result says the shelf or the holds shelf, with a fine if there is one |
| Kệ đặt trước | To fetch, waiting for the reader, to put back; a tap does the move of the list the book is in. Ticket codes, no names |
| Thêm sách, gắn thẻ | Scan the ISBN or a copy barcode once, then hold the phone on sticker after sticker. An unknown ISBN opens a short form |
| Kiểm tra cửa ra | Full-screen green (on loan) or red, with icon and words |

Every scan screen reads tags by NFC while it is shown, takes a printed code by camera, and takes it typed by hand ("Nhập mã": a worn barcode, or a phone without NFC). A sticker left on the phone is read once. Member cards are refused.

Tagging when the connection drops: a tag can be on one copy only, so tapping the same sticker again never makes a second copy. Until that save is settled (or skipped), nothing else is saved. After tagging a copy chosen by its barcode, the screen waits for the next barcode instead of guessing which copy the next sticker is for.

Not on the phone: member cards, cash and refunds, staff accounts, loan policy, shelf inventory, and the gate's keyed exit check.

## Build

`android/` is its own Gradle build (own wrapper, Gradle 9.6, AGP 9.5, Kotlin 2.4, JDK 21). The root build does not include it and does not need the Android SDK.

```
cd android
./gradlew assembleDebug assembleRelease testDebugUnitTest
```

- The SDK is found through `ANDROID_HOME` or `android/local.properties` (`sdk.dir=...`, git-ignored).
- compileSdk is 37 (current Compose, lifecycle, navigation, coil and OkHttp require it); targetSdk is 36, minSdk 26. With the SDK licences accepted, AGP downloads the platform by itself on the first build.
- Release has R8 (minify + shrink) on and is unsigned. Sign it yourself; no keystore lives in the repo (`*.jks` and `*.keystore` are git-ignored).
- On-device tests (Keystore vault), needs an emulator or phone: `./gradlew connectedDebugAndroidTest`.

## In-app updates

- Release builds check `https://<apiBaseUrl>/download/version.json` on app start and resume at most once every 6 hours through the pinned OkHttp client (`update/`). Account also shows the installed `versionName` and a manual "Check for updates" button.
- `url` in `version.json` must be a root-relative path resolved against `API_BASE_URL` (absolute URLs and cross-host URLs are rejected). When `BuildConfig.VERSION_CODE < minVersionCode`, the prompt cannot be dismissed.
- Downloads stage under `cacheDir/updates/` (cleaned on startup), verify SHA-256 before install (mismatch deletes the file), and install via Android's `PackageInstaller` session API (`REQUEST_INSTALL_PACKAGES`, prompting for unknown-app-sources permission if needed).

## Run against the dev server

1. Start `server/` (see `../server/README.md`). It listens on `https://localhost:8443` only, no plain HTTP.
2. Make the dev TLS certificate with `../server/scripts/dev-tls.sh`. The certificate must list `localhost` and `10.0.2.2` as subject alternative names, or hostname verification fails from the emulator.
3. Install that certificate on the emulator or phone as a user CA (Settings, Security, Encryption and credentials, Install a certificate, CA certificate). Debug builds trust user CAs; release builds trust system CAs only.
4. `./gradlew installDebug`. The debug build talks to `https://10.0.2.2:8443/` by default (the host machine as seen from the emulator). A real phone needs `-Pshelftap.apiBaseUrl=https://<host>:8443/` with a certificate for that host.

The debug build needs no certificate file and no property to compile.

## Gradle properties

Set with `-P` or in `~/.gradle/gradle.properties`. They end up in `BuildConfig`.

| Property | Default | Meaning |
|---|---|---|
| `shelftap.apiBaseUrl` | debug `https://10.0.2.2:8443/`, release a placeholder host | API base URL. Must be `https://` and end with `/`. A real release build must set it. |
| `shelftap.apiPins` | empty | Comma list of `sha256/<base64>` SPKI pins for the API host. **Release only**; debug never pins. A release build (`assembleRelease`) needs **two different pins** (current and backup) and stops otherwise; `-Pshelftap.allowUnpinnedRelease=true` builds an unpinned one with a warning. |
| `shelftap.signingCertSha256` | empty | SHA-256 (hex) of the release signing certificate. Empty skips the tamper check. |
| `shelftap.inactivityMinutes` | 5 | Idle minutes before auto-logout. The time of the last touch is saved on the phone, so killing and restarting the app does not give a new 5 minutes. |
| `shelftap.versionCode` | 1 | Integer `versionCode` (CI passes `GITHUB_RUN_NUMBER`). |
| `shelftap.versionName` | `0.1.0` | Version name string (CI passes `0.1.$GITHUB_RUN_NUMBER`). |

A pin, from the server certificate: `openssl s_client -connect HOST:443 -servername HOST </dev/null 2>/dev/null | openssl x509 -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64`, prefixed with `sha256/`. Pin a backup key too, so a certificate rotation does not lock every installed app out.
The signing certificate digest: `apksigner verify --print-certs app-release.apk`.

## Security mechanisms

| Mechanism | Where |
|---|---|
| Refresh token sealed with AES-256-GCM, key non-exportable in the Android Keystore, StrongBox when the device has one (falls back to the TEE) | `security/KeystoreRefreshTokenVault.kt`, blob format in `security/AesGcm.kt` |
| Token store is DataStore; the access token is never stored, memory only | `KeystoreRefreshTokenVault.kt`, `session/SessionManager.kt` (`access`) |
| Optional biometric lock: a strong-biometric-bound Keystore key (needed for every use, invalidated when biometrics change) unwraps the secret that seals the token, so rotation works without a prompt but the token cannot be read from disk without the user | `KeystoreRefreshTokenVault.kt` (`beginEnableLock` ...), `security/BiometricLock.kt`, `ui/LockScreen` in `ui/AuthScreens.kt`, toggle in `ui/AccountScreen.kt` |
| Locks when the app goes to the background; a changed fingerprint resets the lock and forces a new login | `MainActivity.onStop`, `SessionManager.lockIfEnabled` / `unlock` |
| Auto-logout after inactivity, including time spent in the background | `session/InactivityTracker.kt`, `MainActivity.logoutIfIdle` |
| Cleartext off everywhere (manifest, network security config, OkHttp connection spec); TLS 1.2/1.3 only, no redirects | `AndroidManifest.xml`, `res/xml/network_security_config.xml`, `api/Net.kt` |
| Release trusts system CAs only; debug additionally trusts user CAs (dev certificate) | `res/xml/network_security_config.xml` (`debug-overrides`) |
| Certificate pinning in release | `api/Net.kt` (`CertificatePinner`), `app/build.gradle.kts` (`shelftap.apiPins`) |
| `FLAG_SECURE` on the one window all screens live in: no screenshots, recordings or Recents thumbnail; touches ignored while overlaid | `MainActivity.onCreate` |
| No backups, no device-to-device transfer | `allowBackup=false`, `res/xml/data_extraction_rules.xml` |
| Only the launcher activity is exported; the exported `ProfileInstallReceiver` that Compose brings in is removed | `AndroidManifest.xml` |
| NFC only in the foreground (reader mode while a tag screen is resumed); no tech or NDEF intent filters | `nfc/TagReader.kt`, `NfcReaderEffect` in `ui/Common.kt` |
| R8 minify and resource shrinking; `Log` calls stripped in release (including libraries) | `app/build.gradle.kts`, `app/proguard-rules.pro` |
| Device integrity signals (root, emulator, debugger or debuggable, tampered signing certificate) sent as `X-Device-Integrity`, shown as a warning. The app never blocks on it | `security/Integrity.kt`, `security/IntegrityChecker.kt`, `SessionManager.login/refresh/cardLogin`, `IntegrityBanner` |
| One refresh and one retry on `401 TOKEN_INVALID`; `TOKEN_REUSED` wipes everything and goes to login | `api/Net.kt` (`TokenAuthenticator`), `SessionManager.refreshAfterUnauthorized` / `doRefresh` |
| Tokens and passwords never logged: request DTOs mask `toString`, errors carry status and code only | `api/Dtos.kt`, `api/ApiException.kt` |
| Card session is step-up gated: `403 STEP_UP_REQUIRED` on history or privacy opens a password dialog (own `FLAG_SECURE`), swaps in a password session and revokes the card session's refresh token; cancelling or a wrong password keeps the card session | `SessionManager.stepUpLogin`, `StepUpDialog` in `ui/AuthScreens.kt`, `HistoryViewModel` in `ui/MemberScreens.kt`, `AccountViewModel.setHistoryEnabled` |
| Passwords are never saved to instance state | `ui/AuthScreens.kt` |
| Per-install random `deviceId`, bound to the refresh token server-side | `data/DeviceIdStore.kt` |
| The app never holds a tag password and never decides whether a book may leave: self-checkout sends the tag ID and shows the server's answer; no tag write, no AFI/EAS | `nfc/TagId.kt`, `ui/MemberScreens.kt` (`CheckoutViewModel.tagTapped`), `data/Repository.checkout` |
| Staff session is its own state: same token vault, device binding and idle logout; signing in cancels the previous member's alarms and notified ids, and no member call or worker runs | `session/SessionManager.kt`, `session/SessionState.kt`, `reminder/SessionCues.kt` |
| Staff screens never read a member's name (the response classes have no such field) and write no tag: they send tag IDs | `api/StaffApi.kt`, `ui/staff/` |
| Card login sends no PIN and reads no profile: SELECT, GET STATUS, AUTHENTICATE x2 only | `nfc/Apdu.kt`, `SessionManager.cardLogin` |
| Covers load through the same pinned, TLS-only client, without the bearer token | `ShelfTapApp.newImageLoader` |

## Tests

- JVM (`testDebugUnitTest`): the API client against MockWebServer (refresh and rotation, one retry, `TOKEN_REUSED`, error-code mapping, integrity header, wallet/top-up/pay-from-balance endpoints), session and biometric-lock states against a fake vault, the card flow against a scripted card, APDU bytes, step-up login, tag ID formatting, AES-GCM format, integrity decisions, inactivity clock, the catalog download (chunks, 304, a catalog that changes mid-download), text folding for search, the catalog's fallback to the copy on the phone, due-date reminder planning, reservation-ready notification deduplication/pruning, top-up QR polling stop conditions, fine payment from wallet balance, paying the bills (balance covers it, short, nothing owed, double tap) and reporting a loan lost or damaged; for staff, which session each role opens (and that no member work runs in it), the desk API's paths and bodies, the tagging loop (new copy, untagged copy, tag in use, lost answer), the repeated-tag gate, the holds-shelf moves, returns, the exit verdict, and the second notification when a held book reaches the holds shelf.
- Screenshots of the librarian screens with fake data (`androidTest/uiaudit/StaffShotsTest.kt`, skipped unless asked): install both debug APKs, then `adb shell am instrument -w -e class shelftap.android.uiaudit.StaffShotsTest -e staffShots 1 shelftap.android.test/androidx.test.runner.AndroidJUnitRunner` and pull `/sdcard/Android/data/shelftap.android/files/staff-shots/`. Theme, font scale and language are the device's.
- Device (`connectedDebugAndroidTest`): the real Keystore vault, covering round trip, no plaintext on disk, non-exportable key, tampered blob, clear. The lock-key test is skipped unless a strong biometric is enrolled. Also the offline catalog's search and staged swap (`OfflineCatalogTest`) and the 100k-book search benchmark (`OfflineSearchBenchmark`, logcat tag `OfflineSearchBench`).

By hand, with a biometric enrolled: turn on Biometric lock in Account, send the app to the background and reopen it (the unlock prompt must appear), then enrol another fingerprint (the app must ask for a fresh login).

## CCCD login

`nfc/Cccd.kt` reads a chip CCCD (ICAO 9303) for the CCCD login (`server/API.md` "CCCD login", `smart-card/cccd-login.md`): PACE with the CAN (the last 6 digits of the CCCD number; the member does not type it, it is the one `data/TrustedAccountStore.kt` keeps encrypted for the picked trusted account), then only EF.SOD, DG1 and DG15, then Active Authentication over the server's 8-byte nonce. It never reads DG2 (photo) or DG13 (personal data) and stores nothing from the chip. The phone verifies nothing itself: the server checks the government signature and the chip's signature. JMRTD and BouncyCastle do the chip protocol; R8 keeps them whole because they load classes by name.

## Limits

- Offline search covers the catalog list only. A book's page and availability still need the server (`optimization/offline-search.md`).
- Local notifications cover due-date reminders (AlarmManager) and ready reservations (again when the copy is put on the holds shelf) (WorkManager 15-minute poll while signed in and enabled); no remote push (FCM) channel is configured.
- The refresh token is replaced on the server before it is stored here; killing the process in that window leaves a stale token, and the next start ends in `TOKEN_REUSED` and a fresh login.
