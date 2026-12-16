# Đối chiếu bảo mật ShelfTap với chuẩn hiện hành

- **Ngày làm:** 2026-12-01. **Mã được đọc:** nhánh `claude/strange-herschel-81f9b0`, commit `03c33e3`.
- **Phạm vi:** app Android (`android/`) và server (`server/`). App desktop chưa có nên không được đánh giá.
- **Mục đích:** một bản đối chiếu trung thực giữa chuẩn hiện hành và những gì code đang làm. Đây **không** phải bằng chứng rằng app "an toàn hơn" hay "đã nâng cấp", và không có biện pháp nào ở đây là "an toàn tuyệt đối". Mỗi biện pháp ghi rõ nó chống mối đe dọa nào.
- **Cách làm:** đọc code thật (đường dẫn:dòng tính từ gốc repo), không suy từ README. Tra chuẩn trên trang gốc ngày 2026-12-01 (xem §1). **Tôi không chạy test Android hay test server cũ trong lần này**; cột "Test" chỉ nói test có tồn tại và kiểm điều gì, không nói test qua.
- **Quy ước trạng thái:** *Đã áp dụng*, *Một phần*, *Chưa có*, *Không phù hợp* (không hợp với app thư viện này). Chỗ nào code "không tìm thấy" thì ghi đúng như vậy.

## 0. Tóm tắt

**Khớp tốt với chuẩn hiện hành:** refresh token xoay vòng có phát hiện dùng lại (RFC 9700 §4.14.2, ASVS 10.4.5); mật khẩu băm Argon2id; không ép đổi mật khẩu định kỳ và không có quy tắc thành phần (NIST 800-63B-4 §3.1.1.2); khóa tài khoản và giới hạn tốc độ chặt hơn mức NIST cho phép tối đa; khóa Keystore AES-256 không xuất được, thử StrongBox, khóa sinh trắc học theo từng lần dùng và bị hủy khi đăng ký vân tay mới; chỉ HTTPS (TLS 1.2/1.3), cleartext tắt, có pinning (nếu cấu hình); tắt backup; `FLAG_SECURE`; chỉ một activity được export; thanh tra qua audit log không sửa được bằng SQL thường; step-up bằng mật khẩu cho lịch sử đọc, do server ép.

**Khoảng trống quan trọng nhất (xếp theo giảm rủi ro so với công sức, chi tiết ở §6):**

1. **Hạn không hoạt động 5 phút không chống được việc app bị tắt tiến trình.** Bộ đếm nằm trong bộ nhớ (`AppContainer.kt:47`). Tắt hẳn app rồi mở lại: `ShelfTapApp.kt:17` tự đăng nhập bằng refresh token, không hỏi gì (khóa sinh trắc học mặc định tắt). Đã có test xác nhận (§3.1, §8). *(Đã sửa 2026-12-01 ở phía app: mốc hoạt động cuối được lưu và đọc lại khi khởi động; xem §3.1. Chưa thử trên thiết bị.)*
2. **Refresh token không có hạn tuyệt đối.** Mỗi lần xoay lại cấp 30 ngày mới (`TokenService.java:51`), nên một phiên dùng đều đặn sống mãi. NIST 800-63B-4 yêu cầu hạn tuyệt đối; ASVS 10.4.8 (L2) cũng vậy. *(Đã sửa 2026-12-01: hạn tuyệt đối 90 ngày kể từ lúc đăng nhập, cấu hình được; xem §3.2.)*
3. **Thu hồi không có hiệu lực tức thì và có một lỗ thật** *(phần `refresh` đã sửa 2026-12-01, ở commit sau commit tài liệu này)*: `refresh` không kiểm trạng thái thành viên, nay đã kiểm (`AuthService.java`, test `SessionGapsTest`). Còn lại: vẫn không có mã nào khóa thành viên (`SUSPENDED` chỉ có ở enum và schema) và access token 15 phút không bị thu hồi giữa chừng. Các số dòng trong tài liệu này là của mã **trước** bản sửa.
4. **Lịch sử đọc vẫn nằm trong `audit_log`** (cặp `actor_id` thành viên và `target` mã khoản mượn, `LoanService.java:96`) sau khi khoản mượn đã được gỡ liên kết hoặc thành viên tắt lịch sử. *(Đã sửa 2026-12-01 cho các dòng của khoản mượn: migration `V3__audit_scrub.sql`, `Retention.java`; xem §3.4. Còn lại: lần mượn bị từ chối, dòng đặt trước, và chưa có chính sách lưu giữ chung cho `audit_log`.)* Đây là điểm yếu về quyền riêng tư, không phải về mật mã.
5. **Mật khẩu chưa theo NIST 800-63B-4 (bản cuối 07/2025):** tối thiểu 10 ký tự (chuẩn: 15 khi mật khẩu là yếu tố duy nhất), không kiểm danh sách mật khẩu bị lộ hoặc quá phổ biến.
6. **Pinning chỉ có cơ chế, chưa có cấu hình mặc định** (`build.gradle.kts:12,24-26`), không có test.
7. **Căn cứ pháp lý trong tài liệu đã cũ:** Nghị định 13/2023 bị thay bằng Luật 91/2025/QH15 và Nghị định 356/2025/NĐ-CP từ 01/01/2026.

**Không khuyến nghị làm ngay** (mức giảm rủi ro nhỏ so với chi phí cho một app thư viện): DPoP, Play Integrity có chặn, passkey, RASP/chống hook (§5, §6).

## 1. Nguồn đối chiếu (truy cập 2026-12-01)

| Nguồn | Phiên bản và ngày | Ghi chú về độ tin cậy |
|---|---|---|
| [OWASP MASVS](https://github.com/OWASP/owasp-masvs/releases) | v2.1.0, gắn "Latest"; trang chỉ hiện "18 Jan" không có năm (công cụ tìm kiếm ghi 18/01/2024) | Đã xác nhận 24 mã điều khiển trong 8 nhóm. Lời văn chỉ đọc được cho PRIVACY-1..4 và NETWORK-2. Lời văn các điều khiển còn lại (STORAGE, CRYPTO, AUTH, PLATFORM, CODE, RESILIENCE) là **nhớ từ MASVS v2.0, chưa đọc lại**; GitHub trả 503 cho AUTH-1..3 và RESILIENCE-1..4. |
| [OWASP MASTG](https://github.com/OWASP/mastg/releases/tag/v2.0.0) | v2.0.0, 30/06/2026 | MASVS v2 không còn mức L1/L2/R gắn vào điều khiển; mức nằm trong "MAS Profiles" ở MASTG. Trang Profiles không đọc được. |
| [OWASP ASVS](https://github.com/OWASP/ASVS) | 5.0.0, 30/05/2025; chưa thấy bản mới hơn (ngày 2026-12-01) | Đọc trực tiếp V6, V7, V9, V10 (bản `v5.0.0_release`). Cách trích: `v5.0.0-<chương>.<mục>.<yêu cầu>`. |
| [OWASP API Security Top 10](https://api-security.owasp.org/editions/2023/en/0x00-header) | 2023 | Tên 10 mục lấy từ menu trang. |
| [OWASP Mobile Top 10](https://owasp.org/www-project-mobile-top-10/) | "2024 Final" | Trang không hiện nội dung; tên mục suy từ tên file trong repo. |
| [RFC 9700](https://www.rfc-editor.org/rfc/rfc9700.html) (BCP 240) | 01/2025 | Đọc §2.x, §4.5-4.17; một đoạn §4.1-4.4 không đọc nguyên văn. Không có con số hạn access token. |
| [RFC 9449](https://www.rfc-editor.org/rfc/rfc9449.html) (DPoP) | 09/2023, Standards Track | Phần từ §6.1 chỉ đọc qua bản tóm tắt của công cụ. |
| [RFC 8725](https://www.rfc-editor.org/rfc/rfc8725.html), [RFC 9068](https://www.rfc-editor.org/rfc/rfc9068.html) | 02/2020; 10/2021 | Đọc đủ. |
| [NIST SP 800-63B-4](https://csrc.nist.gov/pubs/sp/800/63/b/4/final) | Bản cuối, 31/07/2025 (CSRC: "July 2025") | Đọc các trang con `authenticators`, `session`, `aal`, `syncable`, `passwords`. Không có "refresh token" trong văn bản; phần phiên di động chỉ nói chung. |
| [Android: Play Integrity](https://developer.android.com/google/play/integrity/overview), [key attestation](https://developer.android.com/privacy-and-security/security-key-attestation) | Trang không hiện ngày cập nhật | Không tìm được trang release notes (404). Gốc attestation mới có hiệu lực từ 01/02/2026. |
| Android: [thay đổi hành vi 15](https://developer.android.com/about/versions/15/behavior-changes-all), [16](https://developer.android.com/about/versions/16/behavior-changes-all), [17](https://developer.android.com/about/versions/17/behavior-changes-all), [network security config](https://developer.android.com/privacy-and-security/security-config), [Keystore](https://developer.android.com/privacy-and-security/keystore), [BiometricPrompt](https://developer.android.com/identity/sign-in/biometric-auth), [passkey](https://developer.android.com/identity/passkeys), [backup](https://developer.android.com/identity/data/autobackup), [yêu cầu target API](https://developer.android.com/google/play/requirements/target-sdk) | Không hiện ngày | Trang Android 15 bị cắt ở khoảng 40k ký tự; chỉ dùng phần đọc được. |
| Việt Nam: [Luật 91/2025/QH15](https://english.luatvietnam.vn/dan-su/law-on-personal-data-protection-law-no-91-2025-qh15-405135-d1.html), [Nghị định 356/2025/NĐ-CP](https://english.luatvietnam.vn/decree-no-356-2025-nd-cp-dated-december-31-2025-of-the-government-detailing-a-number-of-articles-and-measures-for-the-implementation-of-the-law-on-p-422896-doc1.html), [DLA Piper](https://www.dlapiperdataprotection.com/?c=VN&t=law) (sửa 15/02/2026) | Luật có hiệu lực 01/01/2026; Nghị định ban hành 31/12/2025 | Bản dịch tiếng Anh, trang luật cần đăng nhập: chỉ đọc nguyên văn Điều 1-13 của Luật và Điều 1-8 của Nghị định. Phần còn lại là tóm tắt, ghi rõ "(tóm tắt)" khi dùng. Đây là tóm tắt kỹ thuật, **không phải tư vấn pháp lý**. |

## 2. Bảng đối chiếu theo nhóm

> **Cập nhật 2026-12-01 (cuối ngày):** các bảng §2 và các số dòng ở đây mô tả mã **tại thời điểm rà soát**. Nhiều dòng đã được sửa trong ngày; xem §10 để biết cái nào, và `git log -- security/standards-check.md` cho từng commit.


Cột "Chống" là mối đe dọa mà biện pháp nhắm tới. Cột "Chuẩn" là mục tương ứng. "Test" là tên test hiện có (dòng đầu của test); "–" là không tìm thấy test.

### 2.1 Lưu trữ dữ liệu

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| Refresh token trên máy được niêm phong AES-256-GCM bằng khóa Keystore không xuất được, thử StrongBox rồi lùi về TEE (chống đọc file dữ liệu app trên máy bị lấy mất hoặc có malware không root) | Đã áp dụng | `KeystoreRefreshTokenVault.kt:28-36,176-206`; định dạng blob `AesGcm.kt:13-52`; `keyProtection()` đọc mức bảo vệ thật `:113-126` | MASVS-STORAGE-1, CRYPTO-1/2; Android Keystore: StrongBox "không cần cho đa số app" | `AesGcmTest` (6 test, JVM); `KeystoreRefreshTokenVaultTest` (6 test, `theTokenIsNotOnDiskInPlaintext`:63, `theKeystoreKeyIsNonExportableAes256InHardware`:71) cần thiết bị, **tôi chưa chạy** | Chỉ chống đọc dữ liệu khi nghỉ. Malware có quyền root vẫn dùng được khóa khi app chạy. Khóa "plain" không cần xác thực người dùng (xem §4). |
| Access token chỉ ở bộ nhớ (chống lấy token từ đĩa) | Đã áp dụng | `SessionManager.kt:36-38,49-53` | MASVS-STORAGE-1 | `AuthRefreshTest.loginSendsIntegrityAndDeviceIdAndStoresOnlyTheRefreshToken`:23 | – |
| Tắt backup và chuyển máy (chống rò dữ liệu qua backup đám mây hoặc chuyển thiết bị) | Đã áp dụng | `AndroidManifest.xml:23-24`; `res/xml/data_extraction_rules.xml` loại trừ mọi domain ở cả `cloud-backup` lẫn `device-transfer` | MASVS-STORAGE-2; Android autobackup: tắt nếu app nhạy cảm | – (không test cấu hình manifest) | Android ghi nhận trên API 31+ một số hãng vẫn chuyển máy khi `allowBackup=false`; ở đây quy tắc `device-transfer` đã loại trừ nên được che. |
| Chống chụp màn hình, quay màn hình, ảnh Recents (chống lộ dữ liệu cá nhân qua ảnh chụp) | Đã áp dụng | `MainActivity.kt:42-43`; hộp thoại tách cửa sổ có cờ riêng `AuthScreens.kt:118`, `AccountScreen.kt:268` | MASVS-STORAGE-2, PLATFORM-3; Android 17 dùng `FLAG_SECURE` thay `setContentCaptureEnabled(false)` | – (`UiAuditTest` chỉ nhắc `FLAG_SECURE` trong chú thích) | Không chống người đứng cạnh xem màn hình hay camera. |
| Chống chạm bị che (tapjacking) | Đã áp dụng | `MainActivity.kt:55` | MASVS-PLATFORM-3 | – | – |
| Không ghi log (chống lộ qua logcat) | Đã áp dụng | R8 xóa mọi `Log.*` ở bản release `proguard-rules.pro:1-11`; `grep` thấy không còn `Log.`/`println` trong `src/main` | MASVS-STORAGE-2 | – | Chỉ bản release; bản debug vẫn là mã không bị strip. |
| Dữ liệu cá nhân thành viên ở server: CCCD, ngày sinh, điện thoại lưu rõ trong PostgreSQL | Chưa có (mã hóa cột) | `V1__schema.sql:6-9`; không có mã mã hóa cột trong `server/src/main` | MASVS-STORAGE-1 (phía server: ASVS chương Bảo vệ dữ liệu, V14, chưa đọc); Nghị định 356 Điều 3(7): số định danh cá nhân là dữ liệu *cơ bản* (ảnh giấy tờ mới là nhạy cảm) | – | README đã ghi. Mã hóa đĩa và quyền truy cập DB là việc hạ tầng, repo không có. |
| Mật khẩu và token ở server chỉ lưu dạng băm (chống lộ khi DB bị đọc) | Đã áp dụng | Argon2id `Passwords.java:8-11`; refresh token 256 bit ngẫu nhiên, lưu SHA-256 `TokenService.java:38-46` | ASVS 6.2.x, 9.x; OWASP khuyến nghị Argon2id | `SecurityTest.secretsAreStoredOnlyAsHashes`:110 (kiểm tiền tố `$argon2id$`, không kiểm tham số) | Tham số m=19456 KiB, t=2, p=1 theo chú thích trong code; tôi **chưa tra lại** cheat sheet OWASP trong lần này. |

### 2.2 Xác thực và phiên

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| Refresh token xoay vòng, phát hiện dùng lại thì thu hồi cả họ (chống đánh cắp refresh token) | Đã áp dụng | `AuthService.java:91-120` (dùng lại: `:100-105`); khóa dòng chống hai lần làm mới đồng thời `RefreshTokenRepository.java:13-16` | RFC 9700 §2.2.2, §4.14.2; ASVS 10.4.5 (L1) | `AuthTest.refreshRotatesAndReuseRevokesTheFamily`:51; phía app `AuthRefreshTest.tokenReusedOnRefreshWipesTheVaultAndLogsOut`:77 | Hạn tuyệt đối 90 ngày từ 2026-12-01 (§3.2); trước đó không có. |
| Refresh token gắn với `deviceId` (chống dùng token ở máy khác) | Một phần | `AuthService.java:106-110`; `DeviceIdStore.kt:11-18` | RFC 9700 chỉ chấp nhận ràng buộc mật mã (mTLS, DPoP) là "sender-constrained" | `AuthTest.refreshTokenIsBoundToItsDevice`:69 | `deviceId` là UUID ngẫu nhiên, lưu rõ trong DataStore, gửi trong thân yêu cầu. Chỉ là lớp phụ; **không phải** ràng buộc khóa thiết bị. |
| Đăng xuất thu hồi cả họ refresh token; luôn trả 204 (không lộ token nào tồn tại) | Đã áp dụng | `AuthService.java:122-129`; app xóa cục bộ `SessionManager.kt:121-131,201-205` | ASVS 7.4.1 (L1) với token tham chiếu; MASVS-AUTH-3 | `AuthTest.logoutRevokesTheFamilyAndNeverLeaksTokenValidity`:78; `AuthRefreshTest.logoutStillWipesWhenTheServerIsUnreachable`:148 | Access token của họ đó vẫn dùng được tối đa 15 phút (§3). |
| Đổi mật khẩu thì kết thúc mọi phiên khác | Đã áp dụng | `AuthService.java:131-151` (`:149`) | ASVS 7.4.3 (L2, "đề nghị" chấm dứt); RFC 9700 §4.14.2 | `AuthTest.passwordChangeEndsOtherSessionsButKeepsTheCurrentOne`:112 | – |
| Khóa thành viên, nhân viên ngừng hoạt động thì kết thúc phiên | **Chưa có / sai một phần** (xác nhận bằng test hỏng, rồi **đã sửa**: `refresh` nay trả 401 `TOKEN_INVALID` và thu hồi họ khi thành viên `SUSPENDED`; test `SessionGapsTest.aSuspendedMemberCannotRefreshTheirSession`, `aSuspendedMembersRefreshRevokesTheWholeFamily`. Dòng mã ở cột này là của bản trước khi sửa. Vẫn chưa có chức năng khóa thành viên) | Không tìm thấy mã đặt `SUSPENDED` hay thu hồi token (`SUSPENDED` chỉ ở `Member.java:21`, `V1__schema.sql:11`). `refresh` chỉ kiểm thành viên còn tồn tại và thẻ còn ACTIVE, không kiểm `status` (`AuthService.java:162-168`); nhân viên thì có kiểm `active` (`:170`). `login` cũng không kiểm trạng thái (`:57-72`) | ASVS 7.4.2 (L1): vô hiệu hóa tài khoản phải kết thúc mọi phiên; RFC 9700 §4.14.2 | `LoanTest.aSuspendedMemberCannotBorrowOrReserve`:129 chỉ kiểm mượn/đặt trước bị chặn | Thành viên bị khóa vẫn đăng nhập, xem `/api/me`, lịch sử, gia hạn bị chặn nhưng đọc thì không. Khi thêm tính năng khóa phải thu hồi token. |
| Thẻ bị khóa, mất, thu hồi thì kết thúc mọi phiên mở bằng thẻ đó | Đã áp dụng | `CardService.java:153-172`; `refresh` kiểm thẻ còn ACTIVE `AuthService.java:165` | MASVS-AUTH-1 | `CardLoginTest.aBlockedCardIsRefusedAndItsSessionsEnd`:221 | Access token 15 phút vẫn sống. |
| Đăng nhập bằng thẻ: thách thức 32 byte dùng một lần, hết hạn 60 giây, ràng buộc với `cardId`; chữ ký RSA-2048 SHA-256; khóa công khai ghi một lần (chống phát lại, giả mạo thẻ) | Đã áp dụng | `CardService.java:58-99,124-151`; `CardCrypto.java:44-60` | MASVS-AUTH-1; ASVS 6.5.x (mã dùng một lần) | `CardLoginTest` (16 test; `aNonceWorksOnceOnly`:160, `aNonceExpiresAfterSixtySeconds`:205, `theRegisteredKeyIsWriteOnce`:250, `realAppletSignatureLogsTheMemberIn`:70 dùng applet jCardSim thật) | Thẻ chỉ chứng minh "đang giữ thẻ", không PIN qua NFC (do thiết kế); phiên mang `amr=card`. |
| Step-up: phiên thẻ không đọc được lịch sử hay đổi quyền riêng tư; server trả `STEP_UP_REQUIRED` | Đã áp dụng | `JwtService.java:73-87`; `MeController.java:71-74,81-85`; app `SessionManager.kt:90-104`, `AuthScreens.kt:108-152` | MASVS-AUTH-3; ASVS 7.5.3 (L3) | `CardLoginTest.aCardSessionLendsButCannotReadHistoryOrChangePrivacy`:101; `StepUpTest` (4 test) | Step-up là **theo phiên**, không có "độ tươi": sau một lần đăng nhập mật khẩu, lịch sử đọc được suốt phiên (§3). |
| Khóa sinh trắc học: token chỉ mở được sau một lần quét vân tay/khuôn mặt mạnh; khóa hủy khi đăng ký sinh trắc mới | Đã áp dụng (tính năng tùy chọn, mặc định **tắt**) | `KeystoreRefreshTokenVault.kt:70-101,190-206` (`setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)` `:199`, `setInvalidatedByBiometricEnrollment(true)` `:197`); `BiometricLock.kt:12-39` (BIOMETRIC_STRONG, `CryptoObject`); `AccountScreen.kt:94` mặc định `false` | MASVS-AUTH-2; Android BiometricPrompt: mẫu "khóa chỉ sinh trắc" + CryptoObject; MASWE-0021/0022 | `BiometricLockFlowTest` (7 test, dùng vault giả); `KeystoreRefreshTokenVaultTest.theLockKeyNeedsABiometricForEveryUse`:104 cần thiết bị | **Chưa chạy trên máy có vân tay thật** (README dòng 74 vẫn đúng: không có ghi nhận nào khác trong repo). Không có đường lùi bằng mã PIN thiết bị (chỉ BIOMETRIC_STRONG): máy chưa đăng ký sinh trắc không bật được khóa (`AccountScreen.kt:175,203`). |
| Khóa tài khoản sau 5 lần sai trong 15 phút; tên không tồn tại bị đếm như tên có thật; khóa advisory chống đoán song song (chống dò mật khẩu) | Đã áp dụng | `ShelfTapProperties.java:60-62`; `LockoutService.java:34-46`; `AuthService.java:57-72` | ASVS 6.3.1 (L1); NIST §3.2.2 cho phép tối đa 100 lần sai liên tiếp, ở đây chặt hơn nhiều | `AuthTest.fiveFailuresLockTheAccountForTheWindow`:86, `unknownEmailLocksExactlyLikeAKnownOne`:102 | Khóa theo tên đăng nhập nên kẻ tấn công khóa được nạn nhân 15 phút (README dòng 75 vẫn đúng). ASVS 6.1.1 đòi tài liệu hóa cách chống việc này; chưa thấy tài liệu riêng. |
| Giới hạn tốc độ theo IP (20 yêu cầu/phút) trên đăng nhập, làm mới, đăng nhập nhân viên, thách thức và xác thực thẻ | Một phần | `RateLimitFilter.java:14-16,35`; `RateLimiter.java:10-42`; `ShelfTapProperties.java:64-66` | ASVS 6.3.1, 6.1.1; API4:2023 | `RateLimitTest` (3 test) | Cửa sổ cố định, trong bộ nhớ, một nút, khóa theo `getRemoteAddr()`; không có `forward-headers` nên sau reverse proxy mọi người dùng chung một IP. Các endpoint khác (mượn, tìm kiếm) không bị giới hạn theo người dùng. |
| Đăng nhập không lộ tài khoản tồn tại (cùng thời gian, cùng thông báo) | Đã áp dụng | `Passwords.java:13-23` (băm giả); `AuthService.java:61-67` | ASVS 6.3.8 (L3) | `AuthTest.unknownEmailAndWrongPasswordLookTheSame`:38 | – |
| Mật khẩu một lần do nhân viên cấp, phải đổi ở lần đầu; bộ lọc chặn mọi endpoint thành viên trừ ba | Đã áp dụng | `MemberService.java:36-57`; `PasswordChangeGateFilter.java:36-55` (đọc DB mỗi lần, `:49`) | NIST 800-63B-4 §3.1.1.1 (không ép đổi định kỳ, chỉ ép khi cấp lần đầu) | `AuthTest.mustChangePasswordGatesEveryMemberEndpointButTheThreeAllowed`:130 | – |
| Access token: JWT HS256 15 phút; chỉ nhận HS256 (chống `alg:none`, nhầm khóa); kiểm `exp` và `iss`; khóa tối thiểu 32 byte | Đã áp dụng (một phần so với RFC 9068/ASVS 9.2) | `JwtService.java:41-47,54-70`; `ShelfTapProperties.java:22-25`; `Secrets.java:12-25` | RFC 8725 §3.1, §3.8; ASVS 9.1.1, 9.1.2 (L1), 9.2.1 (L1) | `AuthTest.expiredTamperedAndForgedAccessTokensAreRejected`:152 (`none`, ký bằng khóa khác, giả mạo, hết hạn); `StartupTest` (khóa thiếu hoặc ngắn) | **Không có `aud` và `typ`** (`JwtService.java:56-69`): ASVS 9.2.3 (L2) và RFC 9068 §2.1 đòi. Rủi ro thấp (một dịch vụ, một khóa) nhưng token nhân viên và thành viên chỉ khác nhau ở claim `role`. Khóa đối xứng nên mọi nơi xác minh đều ký được. |
| Mật khẩu: độ dài tối thiểu 10, tối đa 128; không quy tắc thành phần; không ép đổi định kỳ | Một phần | `MeController.java:38`; `MemberController.java:30`; `AuthController.java:19` | NIST 800-63B-4 §3.1.1.2 (≥15 nếu là yếu tố duy nhất; ≥8 nếu chỉ dùng trong đa yếu tố; cho phép tối thiểu 64 ký tự); ASVS 6.2.1 (L1 ≥8, khuyến nghị 15), 6.2.5, 6.2.10 | Kiểm độ dài tối thiểu: chỉ gián tiếp (xác thực DTO); không có test riêng | Phần "không ép thành phần, không ép đổi định kỳ, cho phép 128" **khớp**. Phần "tối thiểu 10" **thấp hơn 15**. Xem §4 về danh sách mật khẩu bị lộ. |
| Danh sách mật khẩu bị lộ hoặc quá phổ biến | Chưa có | Không tìm thấy mã so khớp danh sách nào | NIST §3.1.1.2 (SHALL); ASVS 6.2.4 (L1, top 3000), 6.2.12 (L2, tập bị lộ) | – | – |
| MFA | **Chưa có** (thành viên: một yếu tố mật khẩu hoặc một yếu tố thẻ; nhân viên: chỉ mật khẩu `AuthService.java:74-88`) | – | ASVS 6.3.3 (L2); NIST AAL2 | – | Thành viên là rủi ro thấp (không có tiền). Nhân viên có quyền cấp thẻ và ghi khóa công khai thẻ (`SecurityConfig.java:76-77`): đây là tài khoản đặc quyền. App desktop chưa có nên hoãn nhưng phải có trước khi đưa vào dùng. |
| Passkey / WebAuthn | Chưa có | `grep` không thấy `androidx.credentials` trong `build.gradle.kts`, không thấy WebAuthn trong `server/src/main` | NIST Phụ lục B (passkey đồng bộ tới AAL2); ASVS chỉ nhắc passkey như ví dụ ở L3 | – | Xem §4. |

### 2.3 Truyền tải

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| TLS 1.3/1.2 trên server, không có cổng HTTP thường | Đã áp dụng | `application.yml:22-27` | MASVS-NETWORK-1; ASVS V12 (chưa đọc chương) | `SecurityTest.securityHeadersAreOnSuccessAndErrorResponses`:35 (tiêu đề, không kiểm giao thức) | Bộ mật mã dùng mặc định của JVM. |
| App chỉ HTTPS, cleartext tắt hai lớp (manifest và network security config); bản build bắt buộc URL `https://` | Đã áp dụng | `AndroidManifest.xml:26`; `network_security_config.xml:4`; `build.gradle.kts:16-18`; `Net.kt:42-44` (`RESTRICTED_TLS`), `:45-46` (không theo chuyển hướng) | MASVS-NETWORK-1; Android 17 khuyến cáo bỏ `usesCleartextTraffic`, dùng network security config | – | Android 17 dự định ngừng `usesCleartextTraffic`; cấu hình hiện tại đã dùng network security config nên không vướng. |
| Chỉ tin CA hệ thống; CA người dùng chỉ khi app gỡ lỗi được | Đã áp dụng | `network_security_config.xml:4-15` | MASVS-NETWORK-1 | – | Bản `measure` tin CA người dùng và không ghim (`src/measure/res/xml/network_security_config.xml`; `build.gradle.kts:59-66`): ghi chú trong code "never ship"; không có kiểm tra tự động chặn việc đó. |
| Ghim chứng chỉ khóa công khai (SPKI) trên OkHttp | **Một phần**: cơ chế có, cấu hình mặc định trống | `Net.kt:50-54`; `build.gradle.kts:12,20,24-26,52` (bản release in cảnh báo nếu trống, không dừng build) | MASVS-NETWORK-2 ("ghim danh tính cho mọi điểm cuối do nhà phát triển kiểm soát"); Android: luôn có pin dự phòng, nếu không phải ra bản cập nhật mới để khôi phục kết nối | – (không tìm thấy test nào dùng `CertificatePinner`) | Bản release dựng không có `shelftap.apiPins` thì **không ghim** (README dòng 73 vẫn đúng). Không có gì ép phải có ít nhất hai pin. |
| Tiêu đề bảo mật: HSTS 1 năm, `nosniff`, chặn khung, CSP `default-src 'none'`, `no-referrer`, `no-store` | Đã áp dụng | `SecurityConfig.java:62-65` | ASVS V3, V13 (chưa đọc chương) | `SecurityTest.securityHeadersAreOnSuccessAndErrorResponses`:35 | Phần lớn dành cho trình duyệt; API này chỉ có app gốc gọi. |
| Certificate Transparency | Chưa có | Không thấy `<certificateTransparency>` trong network security config | Android: tùy chọn từ API 36, mặc định bật với app nhắm API 37 | – | App nhắm API 36. Xem §5. |

### 2.4 Toàn vẹn app và thiết bị

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| Phát hiện root, emulator, debugger, sai chữ ký, báo cho server qua `X-Device-Integrity`; app chỉ cảnh báo, không chặn | Một phần (chỉ là tín hiệu tự khai, không thể tin) | `IntegrityChecker.kt:13-32`; `Integrity.kt:25-34`; header gửi khi đăng nhập, làm mới, xác thực thẻ `Apis.kt:15,18,30`; server lưu chuỗi đã lọc `AuditService.java:81-89` | MASVS-RESILIENCE-1 (nhớ lại, chưa đọc lời văn); MASWE-0051/0052/0054 | `IntegrityTest` (7 test, logic thuần); `SecurityTest`/`LoanTest.everyCirculationActionAndDenialIsAudited`:383 (cờ được lưu, lọc theo danh sách cho phép) | Do chính app tự đọc nên Magisk ẩn root, chương trình sửa APK hay emulator giả vờ đều vượt qua; server chỉ ghi lại, không quyết định gì. Cờ `debuggable`/`debugger` luôn bật ở bản debug. |
| Play Integrity API | **Chưa có** | `grep` không thấy `IntegrityManager` hay thư viện `com.google.android.play:integrity` | MASVS-RESILIENCE-1 | – | Xem §4. |
| Chỉ một activity được export; không có bộ nhận broadcast xuất; không WebView | Đã áp dụng | `AndroidManifest.xml:32-41,44-46`; `grep` không có `WebView` hay `addJavascriptInterface` | MASVS-PLATFORM-1, PLATFORM-2 | – | – |
| NFC đọc ở chế độ reader trong app, không khai báo intent filter NFC | Đã áp dụng | `AndroidManifest.xml:31` (chú thích); không có `<intent-filter>` NFC | MASVS-PLATFORM-1 | – (không tìm thấy test cho vòng đời NFC) | Tôi không kiểm lúc nào NFC được bật/tắt theo vòng đời; chỉ đọc manifest. |
| R8 rút gọn, che mã, bỏ log (chỉ bản release) | Đã áp dụng | `build.gradle.kts:50-56`; `proguard-rules.pro` | MASVS-RESILIENCE-3 (nhớ lại) | – | Chỉ làm khó đọc code; app không giữ bí mật mã nào cần giấu (khóa thẻ ở trong chip, mật khẩu thẻ sách không có ở app). |
| minSdk 26, targetSdk 36 | Một phần | `build.gradle.kts:35-36` | MASVS-CODE-1 (yêu cầu nền tảng mới); Play: từ 31/08/2026 app mới và bản cập nhật phải nhắm API 36 trở lên | – | minSdk 26 là chọn có chủ đích cho máy rẻ. Không có cơ chế ép cập nhật app (MASVS-CODE-2): không tìm thấy. |
| Quét lỗ hổng thư viện | Chưa có | Không có thư mục `.github`, không có CI hay Dependabot trong repo | MASVS-CODE-3; Mobile Top 10 M2 | – | Phụ thuộc đã ghim phiên bản (`android/gradle/libs.versions.toml`, `server/build.gradle`). |

### 2.5 Chống tấn công phía server

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| Chỉ cho phép các đường dẫn khai báo; mặc định từ chối; phân quyền theo vai trò | Đã áp dụng | `SecurityConfig.java:72-78` | API5:2023; ASVS V8 (chưa đọc chương) | `SecurityTest.anUnauthenticatedCallGetsProblemJsonWithAStableCode`:22; `CardLoginTest.staffEndpointsNeedAStaffToken`:302; `AuthTest.staffLoginRolesAndSeparation`:173 | – |
| Chống truy cập đối tượng của người khác (BOLA): định danh luôn lấy từ token, không từ đường dẫn; khoản mượn của người khác trả 404 giống khoản không tồn tại | Đã áp dụng | `LoanService.java:101-105`; `MeController.java:27`; `ReservationService.java:73-78` | API1:2023 | `LoanTest.anotherMembersLoanLooksLikeAnUnknownOne`:214 | – |
| Phản hồi lỗi không rò nội bộ; mã lỗi ổn định | Đã áp dụng | `GlobalExceptionHandler.java:25-35`; `application.yml:30-33` | API8:2023; ASVS V16 (chưa đọc chương) | `SecurityTest.errorsNeverLeakInternals`:59 | – |
| Giới hạn kích thước thân yêu cầu 16 KB; giới hạn phân trang | Đã áp dụng | `RequestSizeFilter.java:26-33`; `ShelfTapProperties.java:19` | API4:2023 | `SecurityTest.anOversizedBodyIsRefusedBeforeItIsRead`:82; `CatalogTest` phân trang:34 | Chỉ giới hạn tốc độ theo IP ở các endpoint thông tin xác thực (`RateLimitFilter.java:15-16`). |
| Chống tiêm: JPA/JDBC có tham số | Đã áp dụng | `CatalogTest` cho `LIKE`; `Retention.java:50-53` ghép chuỗi hằng, không từ đầu vào | MASVS-CODE-4; ASVS V1 (chưa đọc chương) | `CatalogTest.likeWildcardsAndSqlInjectionAreInert`:53; `SecurityTest.injectionAttemptsInCredentialsJustFail`:148 | – |
| Mượn sách đồng thời an toàn (khóa dòng, chỉ mục duy nhất) | Một phần | `LoanService.java:53-98`; `V1__schema.sql:69-70` | API6:2023 | `LoanConcurrencyTest` (7 ca qua, 2 ca `@Disabled` vì lỗi mất cập nhật đặt trước, xem `optimization/log/claude-strange-herschel-81f9b0.md`) | Lỗi mất cập nhật `Reservation` chưa sửa. Không có khóa chống lặp cho `POST /api/loans`. |
| Bí mật (khóa JWT, `K_master`, khóa cổng, mật khẩu DB) lấy từ biến môi trường, thiếu hoặc ngắn thì không khởi động | Đã áp dụng | `Secrets.java:12-25`; `ShelfTapProperties.java:22-51`; tài khoản dev chỉ có khi đặt biến môi trường `DevSeed.java:50-56` | MASVS-CRYPTO-2 (phía server: ASVS V13) | `StartupTest.missingKeyStopsStartup`:34 | – |
| Cổng chống trộm: khóa thiết bị gửi qua header, so sánh thời gian hằng số | Đã áp dụng | `GateController.java:40-54` | API2:2023 | `LoanTest.theGateSeesLoanStatusWithItsDeviceKey`:352 | Khóa dùng chung tĩnh, không xoay vòng, không giới hạn tốc độ riêng. Khóa 256 bit nên đoán không khả thi. |

### 2.6 Riêng tư và tuân thủ

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| Thành viên tắt lịch sử thì khoản mượn đã trả bị gỡ liên kết ngay; sau 365 ngày tự gỡ; khoản có phạt chưa trả giữ liên kết | Một phần | `MemberService.java:59-70`; `Retention.java:22-76`; `LoanService.java:152-156`; `ShelfTapProperties.java:68-70` | MASVS-PRIVACY-1/4; Luật 91/2025 Điều 3(3): lưu "trong thời gian phù hợp với mục đích" | `PrivacyTest` (5 test: `turningHistoryOffHidesItAndUnlinksWhatIsStored`:50, `retentionUnlinksReturnedLoansAfterTheRetentionPeriod`:78) | **`audit_log` không được gỡ liên kết**: xem §3.4. |
| Lịch sử đọc chỉ đọc được bằng phiên mật khẩu | Đã áp dụng | `MeController.java:81-85` | MASVS-AUTH-3 | `CardLoginTest.aCardSessionLendsButCannotReadHistoryOrChangePrivacy`:101 | Không có "độ tươi" của lần nhập mật khẩu. |
| Không có thông báo hay đồng ý xử lý dữ liệu trong app | Chưa có | `grep` "consent" và "privacy" trong `res/values/strings.xml` chỉ tìm thấy chuỗi điều khiển lịch sử (`account_history_keep_caption`), không có màn hình thông báo hoặc đồng ý | MASVS-PRIVACY-3; Nghị định 356 Điều 6 (đồng ý phải xác minh được, ai, khi nào, về điều gì) | – | Xử lý có thể dựa trên hợp đồng/nghĩa vụ chứ không cần đồng ý; đó là câu hỏi pháp lý ngoài phạm vi. |
| Quyền của chủ thể dữ liệu: xem, xuất, xóa | Chưa có | Có `PUT /api/me/privacy` và gỡ liên kết lịch sử; không có endpoint xuất hay xóa tài khoản | MASVS-PRIVACY-4; Nghị định 356 Điều 5: trả lời trong 2 ngày làm việc, xóa trong 20 ngày | – | Có thể xử lý thủ công qua nhân viên; chưa có quy trình hay công cụ. |
| Căn cứ pháp lý trong tài liệu | Cần cập nhật | `SPEC.md:139`, `CLAUDE.md`, `security/README.md:13,29,57`, `ShelfTapProperties.java:68`, `Retention.java:18`, `PrivacyTest.java:16` đều ghi Nghị định 13/2023 | Nghị định 356 Điều 42 (tóm tắt): Nghị định 13/2023 hết hiệu lực từ 01/01/2026 | – | Nghị định 356 không liệt kê lịch sử mượn sách trong dữ liệu nhạy cảm; có thể bị xếp vào Điều 4(1)(c), (l) hoặc (m). **Chưa có nguồn nào khẳng định.** Thiết kế thận trọng coi là nhạy cảm (SPEC đã làm vậy). |

### 2.7 Nhật ký và giám sát

| Biện pháp (chống) | Trạng thái | Code | Chuẩn | Test | Giới hạn đã biết |
|---|---|---|---|---|---|
| Ghi nhật ký mọi hành động xác thực, thẻ, mượn trả và bị từ chối: ai, gì, khi nào, IP, thiết bị, cờ toàn vẹn; ghi cùng giao dịch với hành động | Đã áp dụng | `AuditService.java:50-79`; `LoanService.java:96,161-164` | ASVS V16 (chưa đọc chương); MASVS-PRIVACY-1 | `LoanTest.everyCirculationActionAndDenialIsAudited`:383 | Lưu IP và `deviceId` vô thời hạn (§3.4). |
| Nhật ký chỉ ghi thêm: trigger chặn UPDATE và DELETE theo dòng | Đã áp dụng | `V1__schema.sql:148-156` | ASVS V16 | `SecurityTest.theAuditLogCannotBeChangedOrDeleted`:100 | Trigger không chặn `TRUNCATE`; chủ bảng gỡ được trigger. Không có chuyển nhật ký ra ngoài. |
| Giám sát, cảnh báo, theo dõi sự cố | Chưa có | `application.yml:38-39` chỉ lộ `health`; không thấy mã cảnh báo | MASVS-PRIVACY-3 (minh bạch sự cố); Luật 91/2025 Điều 23 (tóm tắt): báo cơ quan trong 72 giờ khi có vi phạm | – | Quy trình ứng phó sự cố là việc tổ chức, không có trong repo. |

## 3. Phiên, thời hạn và thu hồi

Có **hai đồng hồ khác nhau**, cộng một đồng hồ thứ ba trên server.

| Đồng hồ | Giá trị | Nằm ở đâu |
|---|---|---|
| Access token (JWT) | 15 phút | `ShelfTapProperties.java:23`; hết hạn do server kiểm `exp` (`JwtService.java:44-46`) |
| Refresh token | 30 ngày, **trượt**: mỗi lần xoay cấp hạn mới | `ShelfTapProperties.java:24`; `TokenService.java:51` |
| Không hoạt động (app) | 5 phút theo `shelftap.inactivityMinutes` | `build.gradle.kts:14,40`; `InactivityTracker.kt:4-15`; `MainActivity.kt:29-34,58-67,77-84` |

### 3.1 Hạn không hoạt động 5 phút

**Cơ chế đúng như code đọc được** (sửa một giả định trong yêu cầu: có bộ đếm lúc app còn mở):
- `onUserInteraction()` gọi `inactivity.touch()` (`MainActivity.kt:64-67`).
- Khi app ở nền trước, một `Handler` chạy `logoutIfIdle()` mỗi 15 giây (`:29-34,61`), nên app tự đăng xuất trong vòng khoảng 5 phút 15 giây sau lần chạm cuối, không cần người dùng quay lại.
- Khi app ra nền, bộ lặp bị gỡ (`:70`). Không có bộ đếm lúc ở nền. Lần `onStart` kế tiếp kiểm ngay (`:60`) và đăng xuất nếu quá hạn, vì bộ đếm dùng `SystemClock.elapsedRealtime` chạy cả khi ở nền (`AppContainer.kt:47`).
- Đăng xuất = báo server thu hồi họ refresh token (nếu đọc được vault) rồi xóa cục bộ (`SessionManager.kt:121-131`).

**Lỗ hổng tôi thấy từ code (phần ghi nhận trong test, xem bên dưới; chưa chạy trên máy hay emulator):** bộ đếm khởi tạo `lastInteraction = clock()` mỗi khi tạo đối tượng (`InactivityTracker.kt:5-6`), và đối tượng sống trong `AppContainer`, một lần mỗi tiến trình. Nếu tiến trình bị hệ điều hành hay người dùng tắt, lần mở sau (a) có bộ đếm mới nói "vừa hoạt động", và (b) `ShelfTapApp.onCreate` gọi `session.restore()` (`ShelfTapApp.kt:17`), vault ở trạng thái `UNLOCKED` nếu không bật khóa sinh trắc (`KeystoreRefreshTokenVault.kt:128-132`), nên `doRefresh()` cấp phiên mới bằng refresh token (`SessionManager.kt:56-68`). Kết quả: **ai cầm máy đang mở khóa màn hình, vuốt tắt app rồi mở lại, đều vào được phiên của thành viên** mà không cần mật khẩu, và hạn 5 phút bị vô hiệu. Rào chắn thật còn lại chỉ là khóa màn hình của máy.

**Test (sau khi sửa):** `InactivityTrackerTest` (lớp bộ đếm); `ColdStartIdleTest` (6 test, đã chạy, qua): `aNewProcessLearnsHowLongTheAppWasIdle`, `restoreAfterTheIdleLimitEndsTheSessionInsteadOfRenewingIt` (chỉ gửi lệnh thu hồi, không làm mới; kho token bị xóa), `theLocalWipeDoesNotWaitForTheNetwork`, `restoreWithinTheLimitStillRenewsTheSession`, `aBiometricLockedVaultStaysLockedWhateverTheIdleTime`, `anEmptyVaultIsJustLoggedOut`; `ActivityStoreTest` (4 test, DataStore thật trên JVM, đã chạy, qua: không có dữ liệu thì không có câu trả lời, thời gian nghỉ tính theo đồng hồ treo tường, kho mới đọc được dữ liệu cũ, đồng hồ bị lùi tính là nghỉ mãi). **Không có test** cho `MainActivity.logoutIfIdle`, vòng lặp 15 giây, `saveActivity` và `ShelfTapApp.onCreate` (cần Activity hoặc thiết bị): `assembleDebug` biên dịch được, nhưng nối dây thật chưa chạy trên máy.

**Đã sửa 2026-12-01 (đoạn "Lỗ hổng" ở trên mô tả mã trước khi sửa):** `ActivityStore` lưu thời điểm tương tác cuối theo đồng hồ treo tường (`MainActivity.saveActivity`: mỗi 15 giây khi có chạm và khi app rời màn hình). Khi tiến trình mới khởi động, `ShelfTapApp.onCreate` đọc thời gian nghỉ, đặt lại bộ đếm (`InactivityTracker.restoreIdle`) và gọi `restore(idleExpired)`. Nếu quá 5 phút, phiên đang mở bị kết thúc (xóa token cục bộ trước, báo server thu hồi sau, người dùng thấy thông báo hết phiên vì không hoạt động) thay vì được làm mới. Kho token bị khóa sinh trắc vẫn ở trạng thái khóa (sinh trắc là bước xác nhận). Không có dữ liệu thì không tính (cài mới, nâng cấp); đồng hồ máy bị chỉnh lùi thì tính là nghỉ quá hạn. Giới hạn còn lại: ai chỉnh đồng hồ máy *tiến* thì không có lợi gì (chỉ rút ngắn); người dùng chạm vào app trong vòng 5 phút kể từ lần cuối thì vẫn vào được mà không cần nhập gì, đúng thiết kế; và nếu app bị tắt trong khoảng 15 giây sau lần chạm cuối thì thời điểm lưu cũ hơn một chút, nghĩa là nghiêng về phía đăng xuất sớm chứ không muộn.

**Chuẩn hiện hành:**
- NIST 800-63B-4 §2.2.3, §5.2: ở AAL2 hạn không hoạt động *nên* ≤ 1 giờ, hạn tổng *nên* ≤ 24 giờ; ở AAL3 không hoạt động ≤ 15 phút; AAL1 hạn không hoạt động là tùy chọn (hạn tổng *nên* ≤ 30 ngày, **phải** có hạn tổng).
- ASVS 7.3.1, 7.3.2 (L2): có hạn không hoạt động và hạn tuyệt đối, theo phân tích rủi ro có tài liệu; không có con số.
- Một app thư viện chỉ dùng mật khẩu ở mức AAL1 (thẻ thêm là yếu tố sở hữu nhưng không nằm cùng đường đăng nhập).

**Đánh giá:** 5 phút **chặt hơn mức NIST yêu cầu** (AAL2 là 1 giờ; AAL1 không yêu cầu). Chặt không sai về bảo mật, nhưng chi phí dùng thật: thành viên đi giữa các kệ, tra sách, rồi mất phiên, mà mở lại phải nhập mật khẩu (khóa sinh trắc mặc định tắt). Đồng thời, vì lỗ hổng ở trên, mức chặt này **không mua được an toàn thực** khi tắt tiến trình. Đề xuất ở §6: sửa lỗ hổng tiến trình trước, rồi cân nhắc tách "khóa" (chạm lại bằng sinh trắc, ví dụ sau 5 phút) khỏi "đăng xuất" (sau 30 đến 60 phút).

**Phát hiện thêm và đã sửa 2026-12-01 (khóa vân tay và đăng nhập không tính là hoạt động):** `MainActivity.logoutIfIdle` chỉ nhìn bộ đếm chạm màn hình. Với khóa vân tay, app ra nền thì chuyển sang `Locked`, khi quay lại nó tự mở hộp thoại vân tay (`GateScreens.kt:288`, không cần chạm); mở khóa xong, trạng thái thành `Active` với bộ đếm cũ, nên nhịp kiểm 15 giây kế tiếp đăng xuất ngay (`LogoutReason.INACTIVITY`), khiến khóa vân tay vô dụng sau 5 phút nền. Cùng lỗi với đăng nhập bằng thẻ NFC (chạm thẻ vào máy không phải sự kiện chạm màn hình) và đăng nhập sau khi màn hình đăng nhập chờ lâu. Đã **xác nhận bằng test trước khi sửa** (`UnlockIdleTest`: 3 test hỏng với mã cũ: mở khóa, đăng nhập bằng mật khẩu, đăng nhập bằng thẻ). Sửa: `SessionManager` nhận `onSignedIn` và gọi sau `login`, `cardLogin` và `unlock` thành công (không gọi khi làm mới token, nên làm mới ngầm không giữ phiên nghỉ sống); `AppContainer` nối nó với `inactivity::touch`; quy tắc "khi nào đăng xuất vì nghỉ" tách ra `IdlePolicy.idleLogoutDue` để test được. Test còn lại: hủy hộp thoại vân tay không tính là hoạt động; làm mới token không tính là hoạt động. **Chưa chạy trên máy có vân tay thật**; nối dây `AppContainer` chỉ được biên dịch, không có test.
### 3.2 Hạn tuyệt đối của phiên

- Refresh token sống 30 ngày kể từ **lần xoay cuối**. Mỗi `refresh` tạo dòng mới với `expiresAt = now + 30 ngày` (`TokenService.java:51`, gọi từ `AuthService.java:119`). Bảng `refresh_token` không lưu thời điểm bắt đầu họ (`V1__schema.sql:98-111`: chỉ `issued_at` của từng dòng).
- Hệ quả: nếu app làm mới ít nhất 30 ngày một lần thì phiên **không bao giờ hết hạn** cho đến khi người dùng đăng xuất hoặc đổi mật khẩu.
- So với chuẩn: RFC 9700 §4.14.2 nói refresh token *nên* hết hạn khi client không hoạt động một thời gian: hạn trượt 30 ngày **thỏa** ý này. Nhưng ASVS 10.4.8 (L2) đòi "hạn tuyệt đối, kể cả khi dùng hạn trượt", NIST 800-63B-4 §2.1.3 đòi "phải đặt hạn tổng" (khuyến nghị ≤ 30 ngày ở AAL1). **Chưa có.**
- Test (sau khi sửa): `SessionGapsTest.aSessionUsedEvery29DaysEndsAtTheAbsoluteLimit` (làm mới sau 29, 58, 87 ngày thành công; token cuối chỉ còn 3 ngày; sau 116 ngày bị từ chối `TOKEN_INVALID`) và `theAbsoluteLimitCountsFromTheLoginNotFromTheLastRefresh`. Tôi đã chạy lại cả hai với hạn tuyệt đối đặt 10 năm (tức hành vi cũ) và cả hai hỏng, nên test đủ nhạy. Phía app vẫn chỉ có `AuthRefreshTest.expiredRefreshTokenLogsOutAsSessionExpired`:90 với máy chủ giả.

**Đã sửa 2026-12-01 (các gạch đầu dòng ở trên mô tả mã trước khi sửa):** `refresh_token.family_started_at` (migration `V4__refresh_family_start.sql`, điền ngược bằng lần cấp đầu của họ), `TokenService.issue` giữ mốc đăng nhập qua mọi lần xoay và đặt hạn token bằng giá trị nhỏ hơn của (30 ngày trượt, mốc đăng nhập + `shelftap.jwt.refresh-absolute-ttl`, mặc định **90 ngày**). Hết hạn thì `POST /api/auth/refresh` trả 401 `TOKEN_INVALID` như mọi token hết hạn; app đã xử lý bằng "phiên hết hạn". `server/API.md` đã sửa. **Con số 90 ngày do chủ dự án chọn ngày 2026-12-01** (sau khi cân nhắc 30 ngày): NIST 800-63B-4 §2.1.3 nói hạn tổng ở AAL1 *nên* ≤30 ngày, nên đây là một **chênh lệch có chủ đích so với khuyến nghị**; ASVS 7.3.2 và 10.4.8 chỉ đòi có hạn tuyệt đối theo phân tích rủi ro có tài liệu, và lý do chọn nằm ở đây: hạn 5 phút không hoạt động đã buộc người dùng thường nhập lại mật khẩu, nên hạn tuyệt đối chủ yếu là lớp dự phòng khi chìa khóa phiên còn trên máy (chủ yếu khi bật khóa sinh trắc). Muốn theo đúng NIST thì đổi `shelftap.jwt.refresh-absolute-ttl` thành `P30D`, không đổi mã.

### 3.3 Thu hồi: access token 15 phút có đủ nhanh không

- Token là JWT tự chứa, server **không tra DB** khi xác minh (`JwtService.java:41-47`); claim `sid` (họ refresh token) có sẵn trong token (`:64`) nhưng không được dùng để kiểm thu hồi.
- Bộ lọc duy nhất có truy vấn DB mỗi yêu cầu là `PasswordChangeGateFilter` (`:49`), nó chỉ đọc cờ `mustChangePassword`.
- Do đó, sau đăng xuất, thu hồi họ, khóa thẻ hay đổi mật khẩu ở máy khác, **access token cũ vẫn dùng được tối đa 15 phút** (README dòng 70 đúng ở điểm này). Với một thành viên bị khóa thì lâu hơn: refresh vẫn thành công (§2.2).
- ASVS 7.4.1 (L1) nói rõ token tự chứa cần một giải pháp thu hồi (danh sách đã chấm dứt, mốc "không trước thời điểm" theo người dùng, hoặc xoay khóa). **Hiện chỉ dựa vào hạn ngắn.**
- Đủ nhanh không: với app thư viện, thiệt hại tối đa trong 15 phút là mượn vài cuốn bằng thẻ vừa báo mất hoặc đọc lịch sử; không có tiền. Chấp nhận được **nếu** lỗ hổng thành viên bị khóa vẫn refresh được được sửa. Có cách rẻ để rút ngắn: `PasswordChangeGateFilter` đã đọc dòng thành viên mỗi yêu cầu, thêm kiểm `status == ACTIVE` ở đó không tốn thêm truy vấn; thêm một truy vấn có chỉ mục (`refresh_token_family_ix`, `V1__schema.sql:112`) để kiểm họ `sid` chưa bị thu hồi.

### 3.4 Điểm riêng tư nằm cạnh phiên: `audit_log` giữ lịch sử đọc

- `LoanService.checkout` ghi `audit.log("LOAN_OUT", loan.id.toString(), "OK")` (`LoanService.java:96`); `AuditService.log` lấy `actor_id` từ `sub` của token (`AuditService.java:50-58`).
- Khi thành viên tắt lịch sử hoặc quá 365 ngày, `Retention.anonymise` chỉ đặt `loan.member_id = null` và tách `fine.loan_id` (`Retention.java:47-61`). Hàng `audit_log` (`actor_id`, `target` = mã khoản mượn) **không đổi**, và bảng này không sửa hay xóa được (trigger, `V1__schema.sql:148-156`). Ghép `target` với `loan.id` rồi `loan.copy_id`, `copy.title_id` cho lại sách nào của thành viên nào.
- `PrivacyTest` không kiểm `audit_log`. **Đã xác nhận bằng test:** `SessionGapsTest.turningHistoryOffLeavesNoAuditRowThatTiesTheMemberToTheBook` (PostgreSQL thật qua Testcontainers, chạy ngày 2026-12-01) hỏng với "expected 0 but was 1": sau khi trả sách và tắt lịch sử, `audit_log` ghép với `loan`, `copy` vẫn cho ra đầu sách của thành viên.

**Đã sửa cùng ngày** (đoạn trên mô tả mã trước khi sửa): `V3__audit_scrub.sql` cho trigger một ngoại lệ hẹp, chỉ cho đặt `actor_id`, `ip`, `device_id` về NULL ở các dòng `LOAN_OUT`, `LOAN_RENEW`, `LOAN_RETURN`; mọi cột khác, mọi hành động khác đều không sửa được và `DELETE` vẫn bị chặn. `Retention.anonymise` (tắt lịch sử, hết 365 ngày) xóa ba cột đó ở các dòng của những khoản mượn nó gỡ liên kết; `LoanService.checkIn` làm vậy ngay khi trả mà thành viên đã tắt lịch sử. Sự kiện còn nguyên (giờ, kết quả, mã khoản mượn), chỉ mất "ai, từ đâu, máy nào". Có 5 test mới trong `SessionGapsTest`: dòng được xóa sau khi tắt lịch sử; trả khi đã tắt; chỉ đúng thành viên được yêu cầu; trigger vẫn chặn sửa `actor_id` sang giá trị khác, đổi `outcome`, sửa dòng `LOGIN` và `DELETE`. **Còn lại, chưa sửa:** (a) lần mượn bị từ chối (`target` là mã thẻ sách) và dòng `RESERVE` vẫn có `actor_id`, nên "đã thử mượn sách nào" vẫn khôi phục được; (b) dòng `LOGIN`/`REFRESH` giữ IP và `deviceId` vô thời hạn; (c) chưa có hạn lưu giữ chung cho `audit_log`; (d) `TRUNCATE` và việc chủ bảng gỡ trigger vẫn mở.

## 4. Các câu hỏi cụ thể

### 4.1 Ràng buộc token vào khóa thiết bị (DPoP hay tương đương)?

**Chưa có.** `grep` không thấy `dpop`, `cnf`, `jkt` trong `server/src/main` hay app. Cái gần nhất là `deviceId` (`AuthService.java:106-110`), một UUID tự khai: không phải ràng buộc mật mã.

Chuẩn nói gì (đã đọc):
- RFC 9700 §2.2.2: refresh token của client công khai **phải** là sender-constrained *hoặc* xoay vòng có phát hiện dùng lại. App thuộc nhóm thứ hai nên **khớp điều bắt buộc**.
- RFC 9700 §2.2.1, §4.10: access token *nên* sender-constrained (mTLS hoặc DPoP). Mức SHOULD, và §4.10 thừa nhận lý do kiến trúc hay hiệu năng có thể cản.
- ASVS: chỉ ở L3 (10.3.5, 10.4.14); ưu tiên DPoP cho refresh token ở 10.4.5 nhưng cho phép xoay vòng ở L1/L2.
- NIST 800-63B-4 §5.1: phiên bearer *không nên* bền qua khởi động lại app; cơ chế chứng minh sở hữu (device-bound) được phép bền; vẫn phải tuân giới hạn thời gian phiên.

**Có nên làm ở app này:** chi phí vừa (khóa EC P-256 trong Keystore, ký chứng minh mỗi yêu cầu, server kiểm `htm`/`htu`/`iat`/`jti`/`ath`, chống phát lại, xử lý đồng hồ và nonce, cập nhật `server/API.md`). Lợi ích: token bị đánh cắp (log, MITM nếu thiếu pin, malware đọc file) không dùng được ở máy khác. Hiện token ở đĩa đã niêm phong Keystore, backup tắt, và malware có root vẫn ký được khi app đang chạy. Đa số app thư viện cùng loại không làm. **Xếp hạng thấp.** Phương án nhẹ hơn nếu muốn: chỉ yêu cầu chứng minh sở hữu khóa Keystore tại `/api/auth/refresh` (giống ý "device-bound session credentials" của NIST), không ký từng yêu cầu.

### 4.2 Play Integrity (hiện chỉ ghi nhận cờ root, emulator, debugger, tampered mà không chặn)

**Chưa có** (§2.4). Vì sao hiện tại hợp lý khi *không* chặn:
- Cờ do chính app tự đọc và tự khai (`IntegrityChecker.kt:13-32`), nên chỉ là tín hiệu để điều tra, không phải kiểm soát; server cũng chỉ lưu (`AuditService.java:81-89`) chứ không quyết định.
- Quy tắc then chốt của dự án: app không giữ mật khẩu thẻ sách và không quyết định ai được mượn (`CLAUDE.md`). Nên máy bị root hay APK bị sửa không mở thêm quyền nào mà server không kiểm lại. Đó là lý do chính để chưa cần thiết bị đáng tin.

Chuẩn nói gì: MASVS-RESILIENCE-1 (kiểm toàn vẹn nền tảng) có trong MASVS, nhưng chương RESILIENCE phục vụ bảo vệ mã và dữ liệu giá trị cao; MASTG v2 tách thành hồ sơ "R" riêng, không bắt buộc cho mọi app. Android: Play Integrity "không phải biện pháp chống lạm dụng duy nhất", nên triển khai dần, phân bậc phản hồi (cho phép, hạn chế, thử thách, từ chối), có kế hoạch khi dịch vụ ngừng, chạy trước ở chế độ không ép.

Điều kiện để dùng được ở dự án này:
- Gọi API được với mọi app (nhãn `MEETS_DEVICE_INTEGRITY` mặc định, 10 nghìn yêu cầu/ngày). Nhưng các tín hiệu khác (cấp phép, nhận diện, Basic/Strong, Play Protect) và tăng hạn mức cần app cài từ Google Play. App hiện chưa phát hành; README bảo tự ký bản release.
- Cần dự án Google Cloud, tài khoản dịch vụ, giải mã ở server, gắn giá trị băm yêu cầu (`requestHash`) với mỗi lệnh quan trọng.

**Khuyến nghị:** chưa làm. Nếu sau này có phát hành trên Google Play và có hành vi lạm dụng thật (tài khoản giả, tự động hóa mượn sách), thêm yêu cầu *standard* ở đăng nhập, **chỉ ghi nhận** trước. Không chặn. Gốc chứng thực khóa Android đổi từ 01/02/2026 chỉ ảnh hưởng nếu tự xác minh key attestation; dự án không làm nên không áp dụng.

### 4.3 Mật khẩu có hợp NIST 800-63B-4 không

| Yêu cầu NIST (bản cuối 07/2025) | App | Kết luận |
|---|---|---|
| Tối thiểu 15 ký tự nếu mật khẩu là yếu tố duy nhất (SHALL); 8 nếu là một phần của đa yếu tố (§3.1.1.2) | 10 (`MeController.java:38`, `MemberController.java:30`) | **Không khớp.** Đăng nhập mật khẩu là một yếu tố. |
| Cho phép tối thiểu 64 ký tự, đếm mỗi code point là một ký tự | Tối đa 128 (`AuthController.java:19`) | Khớp. Chưa kiểm Unicode (NFKC); mật khẩu kiểm "đúng như nhận được" (ASVS 6.2.8). |
| Không quy tắc thành phần; không ép đổi định kỳ | Không có cả hai | Khớp. Ép đổi chỉ ở lần đầu sau khi nhân viên cấp mật khẩu một lần (`MemberService.java:51`), NIST không cấm. |
| So với danh sách mật khẩu phổ biến, đã lộ, từ theo ngữ cảnh; báo lý do từ chối (SHALL) | Không có | **Chưa có.** |
| Giới hạn thử sai ≤ 100 lần liên tiếp (§3.2.2) | 5 lần/15 phút | Chặt hơn. Tác dụng phụ: khóa nạn nhân (§2.2). |
| Băm có muối, chi phí đủ cao | Argon2id (`Passwords.java:8-11`) | Khớp (thông số chưa tra lại). |

Chi phí sửa nhỏ: tăng tối thiểu, thêm danh sách ngoại tuyến (vài chục nghìn mật khẩu phổ biến; tra mật khẩu bị lộ qua dịch vụ ngoài làm lộ tiền tố băm ra ngoài nên ưu tiên danh sách cục bộ). Cái giá thật là UX: thành viên đổi mật khẩu một lần do nhân viên cấp sẽ phải nghĩ ra cụm 15 ký tự; có thể giảm bằng gợi ý "cụm từ dài".

> Ghi chú 16/12/2026: bảng trên là kết quả kiểm tra ngày đó, giữ nguyên. Sau đó mức tối thiểu được nâng lên 15, rồi theo quyết định của dự án cho buổi demo hạ xuống 8 (thấp hơn chuẩn NIST cho mật khẩu một yếu tố; rủi ro đã chấp nhận, xem `README.md` mục hạn chế đã biết và SEC-90 trong `EVIDENCE.md`).

### 4.4 Passkey

**Chưa có.** Yêu cầu: Credential Manager chạy từ API 28 (minSdk dự án là 26, cần đường lùi), Digital Asset Links (`/.well-known/assetlinks.json` trên một miền thật; dự án chưa có miền, chỉ có `api.shelftap.example`), server cài WebAuthn (đăng ký, xác nhận, lưu khóa công khai, danh sách gốc ký APK). NIST Phụ lục B: passkey đồng bộ được tới AAL2; ASVS chỉ nhắc passkey như ví dụ ở L3.

Cân nhắc: thành viên đa dạng (có người cao tuổi, máy cũ), tài khoản do nhân viên cấp tại quầy, và đã có thẻ NFC (đăng nhập bằng chữ ký RSA, không lộ được qua lừa đảo). **Xếp hạng thấp.** Nên xem lại nếu thêm cổng web hoặc làm app desktop cho nhân viên (passkey phù hợp hơn ở đó, xem §4.5).

### 4.5 Nhân viên: không MFA (đã nêu ở §2.2). 

### 4.6 Không giới hạn số thiết bị, không có danh sách thiết bị

- **Trạng thái:** mỗi lần đăng nhập tạo một họ token độc lập gắn `deviceId` (`AuthService.java:71`, `TokenService.java:43`). Không giới hạn số họ. Không có endpoint liệt kê hay thu hồi (`SecurityConfig.java:72-78`: không có đường dẫn nào cho phiên). Đường thu hồi hàng loạt duy nhất là đổi mật khẩu (`AuthService.java:149`).
- **Chuẩn:** ASVS 7.5.2 (L2) người dùng xem và chấm dứt các phiên đang hoạt động; 7.4.5 (L2) quản trị viên chấm dứt phiên một hoặc mọi người dùng; 7.4.3 đề nghị chấm dứt phiên khác sau đổi yếu tố xác thực.
- **Đã làm phía server 2026-12-01** (phần mô tả bên dưới là hiện trạng lúc rà soát): `GET /api/me/sessions` (mỗi lần đăng nhập một dòng: tên thiết bị do app gửi, mốc đăng nhập, lần dùng cuối, phiên hiện tại), `DELETE /api/me/sessions/{id}`, `DELETE /api/me/sessions` (đăng xuất mọi nơi khác), cả hai lệnh xóa cần đăng nhập bằng mật khẩu; `V5__session_device_name.sql`; `SessionService`; bộ lọc `SessionRevokedFilter` làm access token của phiên đã thu hồi bị từ chối **ngay** (một truy vấn có chỉ mục mỗi yêu cầu), thay vì sống tới 15 phút (§3.3); 11 test trong `SessionListTest`. Giao diện Android làm ở commit sau đó: màn "Thiết bị đã đăng nhập" trong Tài khoản, nhãn thiết bị gửi lúc đăng nhập (`Build.MODEL`), phiên thẻ bấm đăng xuất thì hiện hộp thoại mật khẩu rồi chạy lại lệnh; test `SessionsApiTest` (6) và `SessionsViewModelTest` (5). **Đã chạy trên emulator** (Android 14, tiếng Anh và tiếng Việt, server dev thật): danh sách, xác nhận, đăng xuất một thiết bị, đăng xuất mọi thiết bị khác, và thiết bị bị thu hồi từ máy khác thì lần gọi kế tiếp bị đưa về màn đăng nhập. Lần chạy này lộ một lỗi đã sửa: thiết bị bị thu hồi quay về màn chào mà không có thông báo "phiên hết hạn", vì nhiều yêu cầu cùng chờ một lần làm mới, yêu cầu sau thấy kho token trống và xóa lý do của yêu cầu đầu (`RevokedSessionReasonTest`). Cũng đã làm: **giới hạn 5 phiên mỗi thành viên** (đăng nhập thứ sáu kết thúc phiên dùng lâu nhất chưa tới; `shelftap.auth.max-sessions`) và **nhân viên xem và kết thúc mọi phiên của một thành viên** (`GET`/`DELETE /api/members/{id}/sessions`, vai trò LIBRARIAN hoặc ADMIN, ghi `audit_log` tên nhân viên); thêm 6 test trong `SessionListTest`.
- **Rủi ro giảm được:** mất máy, máy dùng chung, quên đăng xuất: hiện thành viên phải đổi mật khẩu (cần mật khẩu hiện tại) và nhân viên không có cách thu hồi phiên mật khẩu của thành viên.
- **Chi phí:** thấp. Dữ liệu đã có trong `refresh_token` (`device_id`, `method`, `issued_at`, `family_id`); cần hai endpoint (`GET /api/me/sessions`, `DELETE /api/me/sessions/{familyId}` và/hoặc `DELETE /api/me/sessions`), tên thiết bị do app gửi lúc đăng nhập, màn hình. **Phải sửa `server/API.md` trước.** Giới hạn tổng số họ (ví dụ 5, hủy cũ nhất) là phần phụ, ít giá trị hơn.

## 5. Những điểm app đã đi theo chuẩn hiện hành, và khớp đến đâu

| Điểm | Khuyến nghị hiện hành | Mức khớp | Phần còn thiếu |
|---|---|---|---|
| Refresh token xoay vòng + phát hiện dùng lại | RFC 9700 §4.14.2 (MUST cho client công khai, hoặc sender-constrained); ASVS 10.4.5 | **Khớp đầy đủ** về cơ chế, có khóa dòng chống hai lần làm mới đồng thời | Thiếu hạn tuyệt đối (ASVS 10.4.8) |
| Mật khẩu Argon2id | NIST/OWASP: băm có muối, tốn bộ nhớ | **Khớp** | Tham số chưa tra lại; không có pepper (không bắt buộc) |
| Giới hạn tốc độ + khóa tài khoản | NIST §3.2.2 (≤100); ASVS 6.3.1 | **Khớp, chặt hơn** | Không phân tán, một nút; khóa theo tên đăng nhập có thể bị dùng để gây khóa |
| Keystore AES-256, StrongBox, khóa sinh trắc học theo từng lần dùng, hủy khi đăng ký sinh trắc mới | Android Keystore + BiometricPrompt: mẫu khóa chỉ sinh trắc, `CryptoObject`; MASWE-0021/0022 | **Khớp**, kể cả việc StrongBox có nhưng được ghi là "không cần cho đa số app" | Mặc định tắt; chưa chạy trên vân tay thật |
| Chỉ HTTPS, cleartext tắt, chỉ CA hệ thống | MASVS-NETWORK-1; Android 17: bỏ `usesCleartextTraffic` dần | **Khớp** | – |
| Ghim chứng chỉ | MASVS-NETWORK-2; Android: luôn có pin dự phòng | **Một phần** | Mặc định trống; không ép hai pin; không test |
| `FLAG_SECURE`, Recents, tapjacking | MASVS-STORAGE-2, PLATFORM-3 | **Khớp** | Không có test |
| Step-up cho dữ liệu nhạy cảm | MASVS-AUTH-3; ASVS 7.5.3 (L3) | **Một phần** | Server ép, nhưng theo phiên, không có độ tươi |
| Server từ chối mặc định, lỗi không lộ nội bộ | API5, API8:2023 | **Khớp** | – |
| Nhật ký chỉ ghi thêm | ASVS V16 | **Một phần** | Không có chính sách lưu giữ, `TRUNCATE`, chuyển ra ngoài |

## 6. Biện pháp chưa có hoặc một phần: lợi ích, chi phí, mức phù hợp, xếp hạng

Xếp theo **mức rủi ro giảm được so với công sức**. Công sức là ước lượng thô của người đọc code, không đo. "Phù hợp?" là mức phù hợp với đa số app thư viện hoặc app thành viên nhỏ cùng loại.

### Làm sớm (giảm rủi ro cao, công sức thấp)

| # | Biện pháp | Rủi ro giảm | Công sức | Phù hợp? | Thay đổi hợp đồng API? |
|---|---|---|---|---|---|
| 1 *(đã làm 2026-12-01; còn lại: đẩy khóa sinh trắc làm mặc định, thử trên máy thật)* | Lưu mốc hoạt động cuối bền (không chỉ trong bộ nhớ) và kiểm ở `restore()`: quá hạn thì không tự đăng nhập, phải nhập mật khẩu hoặc sinh trắc. Đồng thời cân nhắc nhắc bật khóa sinh trắc | Đóng đường "tắt tiến trình rồi mở lại" (§3.1); chống người cầm máy mở khóa | ~0,5 ngày + test cho `logoutIfIdle` và khởi động nguội | Có, hầu như app nào có phiên dài cũng làm | Không |
| 2 *(đã làm 2026-12-01, 90 ngày, cần người duyệt con số)* | Hạn tuyệt đối của họ refresh token: lưu `family_started_at` (cột mới, migration V2), từ chối làm mới khi vượt hạn (ví dụ 90 ngày, ghi rõ lý do; NIST AAL1 nói nên ≤30 ngày) | Chấm dứt phiên sống vô hạn nếu token bị trộm và liên tục làm mới | ~0,5 ngày + test với đồng hồ giả | Có | Không đổi hợp đồng; lỗi trả vẫn là `TOKEN_INVALID` |
| 3 | *(phần `refresh` đã làm 2026-12-01; còn lại:)* quyết định có cho đăng nhập khi bị khóa hay không, ví dụ để còn xem phí phạt; kiểm `status` và họ `sid` chưa thu hồi ở bộ lọc mỗi yêu cầu; khi có chức năng khóa thành viên thì thu hồi token | Sửa lỗ hổng "thành viên bị khóa vẫn refresh"; rút 15 phút thu hồi xuống gần 0 | ~0,5 đến 1 ngày (thêm ≤1 truy vấn có chỉ mục mỗi yêu cầu) | Có | Có thể: thêm mã lỗi cho tài khoản bị khóa ở đăng nhập (`server/API.md` trước) |
| 4 | *(phần dòng của khoản mượn đã làm 2026-12-01; còn lại: lần mượn bị từ chối, dòng đặt trước, IP và thiết bị ở dòng `LOGIN`, hạn lưu giữ chung)* Chính sách lưu giữ cho `audit_log`: gỡ liên kết `actor_id` và `target` của dòng `LOAN_OUT`/`LOAN_RENEW` khi gỡ liên kết khoản mượn; xóa hoặc ẩn danh IP và `deviceId` sau một thời hạn; thiết kế lại trigger để vẫn chống sửa tùy tiện (ví dụ hàm đặc quyền cho đúng việc ẩn danh, hoặc phân vùng theo tháng rồi bỏ phân vùng cũ) | Lịch sử đọc không còn khôi phục được sau khi thành viên tắt; phù hợp nguyên tắc lưu trữ vừa đủ của Luật 91/2025 (Điều 3(3)) | ~1 ngày + test; nghĩ kỹ để không phá tính toàn vẹn nhật ký | Có, mọi app có dữ liệu nhạy cảm cần chính sách này | Không |
| 5 | Mật khẩu: tối thiểu 15 ký tự (hoặc 8 kèm yếu tố thứ hai); danh sách mật khẩu phổ biến cục bộ; nói rõ lý do từ chối | Chặn mật khẩu yếu và tấn công từ điển trực tuyến; khớp NIST | ~0,5 ngày (danh sách + DTO + thông báo ở app) | Có | `server/API.md` cần ghi lại ràng buộc độ dài; mã lỗi `VALIDATION_FAILED` đã có |
| 6 | Bản release bắt buộc ít nhất hai pin SPKI (một dự phòng), dừng build nếu thiếu; thêm test `CertificatePinner` bằng `MockWebServer` | Chống MITM bằng CA giả; tránh khóa chết app khi đổi chứng chỉ | ~0,5 ngày | Có | Không |
| 7 | Cập nhật căn cứ pháp lý (Luật 91/2025, Nghị định 356/2025) ở `SPEC.md`, `CLAUDE.md`, `security/README.md`, ghi chú trong code; nói rõ "lịch sử mượn xử lý như dữ liệu nhạy cảm theo hướng thận trọng" | Tài liệu và báo cáo không dẫn văn bản đã hết hiệu lực | ~2 giờ (chỉ tài liệu) | Có | Không |

### Làm sau (rủi ro vừa, công sức vừa)

| # | Biện pháp | Rủi ro giảm | Công sức | Phù hợp? | Hợp đồng API |
|---|---|---|---|---|---|
| 8 | Danh sách phiên, thu hồi một phiên và mọi phiên (thành viên); nhân viên thu hồi phiên của thành viên | Mất máy hoặc quên đăng xuất; ASVS 7.5.2, 7.4.5 | ~2 ngày (server + app + `API.md`) | Có | **Có: sửa `server/API.md` trước** |
| 9 | Độ tươi của step-up: thêm claim `auth_time` (RFC 9068 §2.2.1) và đòi mật khẩu trong N phút cho `/api/me/history` và đổi quyền riêng tư | Lịch sử đọc không còn xem được cả tuần chỉ vì một lần nhập mật khẩu | ~1 ngày | Có, nếu coi lịch sử là nhạy cảm | Không đổi dạng; `STEP_UP_REQUIRED` đã có |
| 10 | JWT thêm `aud` và `typ=at+jwt`, bộ kiểm tương ứng | ASVS 9.2.2, 9.2.3 (L2), RFC 9068 §2.1; chống nhầm token giữa các dịch vụ khi thêm dịch vụ thứ hai | ~0,5 ngày (token hiện tại hết hiệu lực sau ≤15 phút khi triển khai) | Có, rẻ | Không |
| 11 | MFA cho nhân viên (TOTP hoặc passkey) trước khi app desktop dùng thật | Chiếm tài khoản đặc quyền (cấp thẻ, ghi khóa công khai thẻ) | ~2 đến 4 ngày | **Rất phù hợp** khi app desktop ra đời | Có (`API.md`: bước thứ hai ở đăng nhập nhân viên) |
| 12 | CI + quét phụ thuộc (OSV-Scanner hoặc Gradle dependency-check), cảnh báo bản vá | MASVS-CODE-3, Mobile Top 10 M2 | ~0,5 ngày | Có | Không |
| 13 | Giới hạn tốc độ cho endpoint đã đăng nhập (mượn, đặt trước, tìm kiếm); cấu hình proxy tin cậy (`forward-headers`) trước khi triển khai sau bộ cân bằng tải | API4:2023; tránh cả hệ thống chung một IP | ~1 ngày | Có | Không (thêm 429 sẵn có) |
| 14 | Khóa chống lặp cho `POST /api/loans` và mã lỗi `ALREADY_BORROWED_BY_YOU` | Yêu cầu gửi lại không báo "đang được mượn" cho chính người mượn (xem báo cáo mượn đồng thời) | ~1 ngày | Có | **Có: `API.md` trước** |
| 15 | Quy trình quyền chủ thể dữ liệu (xem, xuất, xóa) và thông báo xử lý | MASVS-PRIVACY-3/4; Nghị định 356 Điều 5 (2 ngày làm việc trả lời) | Quy trình + endpoint nhân viên, ~2 ngày; màn thông báo ~1 ngày | Có, bắt buộc về pháp lý theo hướng Luật 91/2025 (cần xác nhận pháp lý) | Có |
| 16 | Certificate Transparency trong network security config (API 36+) | Chứng chỉ giả bị cấp sai | ~1 giờ | Có, rẻ | Không |

### Cân nhắc, chưa nên làm ngay

| # | Biện pháp | Vì sao chưa | Khi nào xem lại |
|---|---|---|---|
| 17 | DPoP hoặc chứng minh sở hữu khóa ở `/api/auth/refresh` | Chi phí vừa, rủi ro giảm được nhỏ khi token đã niêm phong Keystore và backup tắt; RFC 9700 chỉ SHOULD cho access token | Nếu có dữ liệu mới về trộm token, hoặc khi xây cổng web |
| 18 | Play Integrity (chỉ ghi nhận) | App chưa phát hành trên Play; cần dự án Cloud và giải mã server; quy tắc dự án là server không tin app | Khi phát hành trên Play và có lạm dụng thật |
| 19 | Passkey cho thành viên | Cần miền, WebAuthn trên server, đường lùi API 26-27; người dùng đa dạng; đã có thẻ NFC | Khi có cổng web hoặc app desktop; ưu tiên cho nhân viên |
| 20 | Mã hóa cột CCCD, ngày sinh, điện thoại | Cơ bản, README đã ghi; mã hóa đĩa của DB giải quyết phần lớn mối đe dọa "mất ổ cứng"; mã hóa cột làm khó tìm theo CCCD | Trước khi có nhiều thành viên thật hoặc có kiểm toán |
| 21 | Giới hạn số thiết bị | Ít giá trị nếu đã có danh sách thiết bị (#8) | Nếu có dấu hiệu chia sẻ tài khoản |

### Không phù hợp với app thư viện (bỏ, không liệt kê cho đủ)

- **Chống hook, chống debugger, RASP, mã hóa chuỗi:** app không giữ bí mật cần giấu (khóa thẻ ở trong chip; server quyết mọi khoản mượn). Chi phí lớn, dễ gây báo sai trên máy rẻ.
- **Chặn máy root hoặc emulator:** hiện chỉ ghi nhận. Chặn làm hỏng người dùng hợp lệ (máy tùy biến) mà không có tiền để bảo vệ.
- **OTP qua SMS:** ASVS 6.6.1 chỉ cho phép khi đã có lựa chọn mạnh hơn, và Android 17 chặn đọc OTP bằng SMS thường. Không thêm giá trị so với thẻ NFC.
- **Xác minh key attestation phía server:** không có khóa nào ở app cần chứng minh nguồn gốc; gốc attestation mới (từ 01/02/2026) không ảnh hưởng.
- **PAR, OAuth đầy đủ (RFC 9700 §2.1, ASVS V10):** server không phải máy chủ OAuth, và không có bên thứ ba.

## 7. Kiểm lại các giới hạn đã liệt kê ở `security/README.md`

| Dòng README | Nội dung | Kết luận sau khi đọc code |
|---|---|---|
| 70 | Access token sống tới 15 phút sau khi chặn, khóa, đổi mật khẩu; refresh token bị thu hồi ngay | **Đúng một nửa khi rà soát; nay gần đủ.** 15 phút đúng (§3.3). "Thu hồi ngay": đúng cho khóa thẻ (`CardService.java:165-172`), đổi mật khẩu (`AuthService.java:149`), đăng xuất. Với khóa thành viên lúc rà soát là **sai** (`refresh` không kiểm trạng thái), đã sửa ngày 2026-12-01: `refresh` từ chối và thu hồi họ. Vẫn chưa có chức năng khóa thành viên. |
| 71 | Bộ giới hạn tốc độ trong bộ nhớ, một nút, khóa theo địa chỉ socket | Đúng (`RateLimiter.java:10,16`; `RateLimitFilter.java:35`). Thêm: cửa sổ cố định, chỉ cho điểm cuối thông tin xác thực. |
| 72 | CCCD, ngày sinh, điện thoại lưu rõ | Đúng (`V1__schema.sql:6-9`). Số CCCD là dữ liệu cơ bản theo Nghị định 356 Điều 3(7); ảnh giấy tờ mới là nhạy cảm (app không lưu ảnh). |
| 73 | Bản release không có `shelftap.apiPins` thì không ghim | Đúng (`build.gradle.kts:24-26`). Thêm: không ép hai pin, không test. |
| 74 | Khóa sinh trắc học chưa chạy với vân tay thật | Đúng theo những gì repo cho biết. Có `KeystoreRefreshTokenVaultTest` cho thiết bị; không có ghi nhận chạy. |
| 75 | Khóa theo tên đăng nhập nên có thể khóa nạn nhân 15 phút | Đúng (`AuthService.java:59`; `LockoutService.java:34-46`). |
| 26 (hàng "Self-checkout") | "Hai lần chạm không thể cùng mượn một bản" | Đúng cho mượn (kiểm `LoanConcurrencyTest`). Chưa đúng cho đặt trước khi trả đồng thời mượn bản khác (lỗi mất cập nhật; xem dòng thêm vào README trong commit trước). |
| 29 (hàng "Reading history") | Căn cứ Nghị định 13/2023; job định kỳ gỡ liên kết khoản đã trả | Căn cứ đã cũ (§2.6). Job chỉ xử lý bảng `loan`, **không** xử lý `audit_log` (§3.4). |
| 32 (hàng "App protection") | "Release builds pin the server certificate" | Đúng *khi có pin*; mặc định không có. |

## 8. Chưa kiểm và không kiểm được

- **Cập nhật 2026-12-01 sau khi sửa:** chạy lại toàn bộ `:server:test`: 90 test, 2 bỏ qua (hai ca đặt trước ở `LoanConcurrencyTest`), 0 lỗi. Test Android: 87, 0 lỗi (chạy trước bản sửa; bản sửa không đụng Android).
- **Trước bản sửa: ngoài các test mượn đồng thời của lần trước và các test mới dưới đây, tôi không chạy test nào.** "Có test" trong bảng nghĩa là test tồn tại và nhắm đúng điều đó, không có nghĩa là đã qua. Test mới: `SessionGapsTest` (server, 3 test: 1 qua, 2 hỏng và đã `@Disabled`), `ColdStartIdleTest` (Android JVM, 2 test, qua). Đã dựng `android/local.properties` trỏ tới SDK máy này (file bị git bỏ qua).
- **Không chạy app trên máy hay emulator.** Ba phát hiện đã có test chạy thật (cập nhật 2026-12-01, cùng ngày): thành viên bị khóa vẫn refresh được (hỏng, đã `@Disabled`), `audit_log` giữ lịch sử đọc (hỏng, đã `@Disabled`), phiên làm mới đều đặn sống quá 30 ngày (qua, mô tả hiện trạng). Phát hiện "tắt tiến trình rồi mở lại" chỉ được xác nhận ở mức lớp `InactivityTracker` và `SessionManager.restore()` (test JVM `ColdStartIdleTest`), **chưa** ở mức `ShelfTapApp` và `AppContainer` thật trên thiết bị. Cập nhật cuối: sau bản sửa hạn không hoạt động và hạn tuyệt đối, `:server:test` chạy lại 91 test (2 bỏ qua, 0 lỗi) và `assembleDebug testDebugUnitTest` của Android 95 test, 0 lỗi.
- **Khóa sinh trắc học chưa thử với vân tay thật** (cả app lẫn `KeystoreRefreshTokenVaultTest`). Không biết StrongBox có thật trên máy dùng để thử hay chỉ rơi về TEE.
- **Không có test cho:** `MainActivity.logoutIfIdle`, `FLAG_SECURE`, tapjacking, ghim chứng chỉ, cấu hình manifest và network security config, hạn 30 ngày của refresh token ở server, bước kiểm độ dài mật khẩu tối thiểu.
- **Chưa đọc:** các chương ASVS V1, V3, V4, V8, V11, V12, V13, V14, V16 (chỉ dựa vào tên và hành vi quan sát); lời văn MASVS ngoài PRIVACY và NETWORK-2 (xem §1); tham số Argon2 so với cheat sheet OWASP; hạ tầng triển khai (DB, mạng, bộ cân bằng tải) vì không có trong repo.
- **Pháp lý:** phần Việt Nam dựa trên bản dịch tiếng Anh và tóm tắt, chỉ một phần là nguyên văn (§1). Chưa xác nhận: lịch sử mượn sách thuộc nhóm nào, quy định trẻ em dưới 16 tuổi, văn bản xử phạt có hiệu lực chưa. Tài liệu này không phải tư vấn pháp lý; cần người có chuyên môn xác nhận trước khi dùng cho báo cáo tuân thủ.
- **Không đánh giá:** app desktop (chưa có), hạ tầng, quy trình vận hành, chuỗi cung ứng build của bên thứ ba ngoài việc có hay không quét phụ thuộc.

## 9. Danh sách đề xuất theo thứ tự ưu tiên

1. **Đóng đường tắt-tiến-trình** của hạn không hoạt động, và thêm test cho `logoutIfIdle` và khởi động nguội (§6 #1).
2. **Hạn tuyệt đối** cho họ refresh token (#2).
3. **Kiểm trạng thái thành viên và họ chưa thu hồi** ở `refresh`, `login` và mỗi yêu cầu; viết thu hồi vào chức năng khóa thành viên khi nó được làm (#3).
4. **`audit_log`**: chính sách lưu giữ và ẩn danh phù hợp với tắt lịch sử đọc (#4). Làm trước khi có dữ liệu thành viên thật.
5. **Mật khẩu theo NIST**: ≥15 ký tự, danh sách mật khẩu phổ biến (#5).
6. **Ghim chứng chỉ bắt buộc cho release**, hai pin, có test (#6).
7. **Cập nhật căn cứ pháp lý** trong tài liệu (#7).
8. Danh sách phiên và thu hồi (#8, sửa `server/API.md` trước), độ tươi của step-up (#9), `aud`/`typ` (#10), MFA nhân viên khi có app desktop (#11).
9. Phần còn lại ở §6 theo thứ tự bảng.

Tôi **không đổi mã** ở lần này. Mỗi đề xuất có đụng hợp đồng API (#3, #5, #8, #11, #14, #15) phải sửa `server/API.md` trước khi sửa server và app.

## 10. Cập nhật cuối ngày 2026-12-01: cái gì đã đổi so với các bảng trên

Mỗi dòng là một việc đã làm kèm test chạy thật (tên test trong `optimization/log/claude-strange-herschel-81f9b0.md`). "Chưa thử" nghĩa là chưa chạy trên máy thật hoặc môi trường thật.

| Mục ở §6/§9 | Việc | Kết quả |
|---|---|---|
| Hạn không hoạt động qua tắt tiến trình | `ActivityStore`, `restore(idleExpired)`; đăng nhập và mở khóa vân tay tính là hoạt động | Đã làm; test JVM và emulator; chưa thử trên máy có vân tay thật |
| Hạn tuyệt đối refresh token | 90 ngày từ lúc đăng nhập (do chủ dự án chọn, lệch so với 30 ngày của NIST) | Đã làm, có test |
| Thu hồi: khóa thành viên, token bị thu hồi bị từ chối ngay | `PUT /api/members/{id}/status`, `SessionRevokedFilter` | Đã làm, có test |
| `audit_log` | Xóa tên khi tắt lịch sử (kể cả lần mượn bị từ chối, đặt trước), hạn lưu giữ 365 ngày, ngoại lệ hẹp của trigger | Đã làm, có test; chưa chạy V5 trên bản sao DB có dữ liệu thật |
| Mật khẩu | 15 ký tự, danh sách chặn, lý do trả về | Đã làm; danh sách ngắn làm tay, không phải kho mật khẩu bị lộ |
| Ghim chứng chỉ | Release cần hai pin; test bắt tay TLS thật | Đã làm; chưa dựng release có pin thật |
| Căn cứ pháp lý | Luật 91/2025/QH15 thay Nghị định 13/2023 trong tài liệu, chú thích, chuỗi | Đã làm; không phải tư vấn pháp lý |
| Danh sách thiết bị, thu hồi, giới hạn 5 phiên, nhân viên thu hồi | Server và màn Android | Đã làm; màn đã chạy trên emulator |
| Độ tươi của step-up | `auth_time`, 15 phút | Đã làm, có test |
| Quyền xem và xóa dữ liệu, thông báo xử lý dữ liệu | `GET /api/me/export`, `POST /api/me/erasure`, màn "Dữ liệu của tôi" | Server có test; màn Android chỉ có test của ViewModel, **chưa chạy trên emulator** |
| `ALREADY_BORROWED_BY_YOU`, khóa chống lặp | Server và Android | Đã làm; chưa thử với thẻ NFC thật |
| Mất cập nhật đặt trước | Khóa dòng và giải phóng bản đang giữ | Đã làm; 4 lần chạy 100 vòng đua không lệch |
| JWT `aud`, `typ` | `at+jwt`, `aud: shelftap-api` | Đã làm, có test |
| Giới hạn tốc độ cho người đã đăng nhập | 120 yêu cầu mỗi phút theo `sub` | Đã làm; con số chưa đo với app thật |
| Proxy tin cậy | Hướng dẫn trong `application.yml` và README | **Chỉ tài liệu, chưa thử** |
| CI, quét phụ thuộc | `.github/workflows/ci.yml`, `.github/dependabot.yml` | **Chưa chạy ở đâu**; tên đầu vào một số action viết theo trí nhớ |
| Certificate Transparency | `xml-v36` (có bản riêng cho build `measure`) | Đóng gói đã kiểm bằng `aapt2`; **chưa thử trên máy API 36** |

**Vẫn mở:** MFA cho nhân viên (chờ app desktop); DPoP, Play Integrity, passkey (đã quyết chưa làm, §6); mã hóa cột CCCD, ngày sinh, điện thoại; nhật ký không có chuyển ra ngoài và `TRUNCATE` chưa bị chặn; danh sách mật khẩu bị lộ thật; quy trình ứng phó sự cố và hồ sơ đánh giá tác động (việc của tổ chức); chạy toàn bộ trên thiết bị thật (vân tay, NFC, màn "Dữ liệu của tôi", Certificate Transparency); hai con số do AI chọn chưa ai duyệt (5 phiên, 15 phút step-up, 120 yêu cầu mỗi phút, 365 ngày lưu nhật ký, 48 giờ khóa chống lặp).
