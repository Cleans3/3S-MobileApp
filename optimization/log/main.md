# Nhật ký: main

- **Tách từ:** (nhánh chính, không tách)
- **Mục đích:** việc làm thẳng trên `main`
- **Môn:** optimization

## 2026-12-15 10:50 · Tìm sách khi không có mạng (100k sách)

- **Vấn đề:** chưa có tìm offline. Mục tiêu "tìm offline trong 100k sách dưới 50 ms" chưa làm và chưa đo. API tải danh mục mới chỉ là ghi chú (`backend-catalog-api-note.md`).
- **Thay đổi:**
  - Server: `GET /api/catalog` (`CatalogSnapshotController`, `Catalog.entries/version`) trả từng khối theo id, có ETag/304 và gzip. Migration `V8__catalog_version.sql` thêm `updated_at` và trigger. Cập nhật `server/API.md` và `SecurityConfig`.
  - App: gói `catalog/` gồm `Fold`, `OfflineCatalog` (SQLite FTS4), `CatalogSync` và `CatalogSyncWorker` (WorkManager 2.12.0).
  - Danh mục lấy kết quả từ bản trên máy khi mất mạng. Màn "Không kết nối được thư viện" có thêm nút "Tìm sách khi không có mạng".
  - Sửa `uiaudit/AuditData.ApiFake` vốn không còn biên dịch được với `ShelfTapApi` hiện tại.
- **Đo trước → sau:**
  - Trước: không có tìm offline.
  - Sau: `OfflineSearchBenchmark` trên emulator `test34` (Android 14, x86_64, bản debug, 1 lần chạy), 100k sách, 300 truy vấn. p50 3,88 ms, p95 5,02 ms, max 8,24 ms. Nạp mất 33,9 s, DB 26,0 MB.
  - Chưa đo trên máy giá rẻ.
- **AI:** Claude Code (Claude Opus 5.5).
  - Prompt: "start offline search".
  - AI thiết kế API, kho FTS4, đồng bộ, giao diện và bài đo, rồi viết toàn bộ code và kiểm thử.
  - Chưa có người duyệt code.
- **Kiểm thử:**
  - `./gradlew :server:test`: 201 test, 0 lỗi, có `CatalogSnapshotTest` mới.
  - `cd android && ./gradlew testDebugUnitTest`: 177 test, 0 lỗi, có `FoldTest`, `CatalogSyncTest`, `CatalogOfflineFallbackTest`.
  - `connectedDebugAndroidTest` cho `OfflineCatalogTest` và `OfflineSearchBenchmark`: 6 test, 0 lỗi.
  - `assembleDebug` qua.
- **Ghi chú cho báo cáo:**
  - Giao diện ngoại tuyến chưa được xem trên màn hình thật, vì chưa có lượt nào đồng bộ từ máy chủ dev.
  - Chưa đo dung lượng tải nén.
  - Trang chi tiết sách vẫn cần mạng.
  - Giới hạn đầy đủ ở `optimization/offline-search.md`.

## 2026-12-15 11:45 · Triển khai lên VPS và bản APK release ký thật

- **Vấn đề:** chưa có cách chạy hệ thống ngoài máy dev. Bản release chưa được ký và chưa có chỗ tải APK.
- **Thay đổi:**
  - Thư mục `deploy/`: Docker Compose (PostgreSQL 17, server, Caddy), `vps-setup.sh`, `make-env.sh`, trang tải APK.
  - CI: job `deploy` dựng jar và APK release ký thật, chép lên VPS rồi khởi động lại.
  - `android/app/build.gradle.kts`: ký release bằng khoá từ biến môi trường, `versionCode` lấy từ `-Pshelftap.versionCode`.
- **Đo:**
  - APK release (R8, thu gọn tài nguyên): 3 212 314 byte.
  - Server trong Docker, profile dev, lúc rảnh ngay sau khi khởi động: 411 MiB trên giới hạn 768 MiB. PostgreSQL 58 MiB, Caddy 17 MiB. Đo bằng `docker stats` trên máy dev, 1 lần.
- **AI:** Claude Code (Claude Opus 5.5).
  - Prompt: "setup everything for me, CI CD".
  - AI viết toàn bộ cấu hình triển khai và job CI.
  - Chưa có người duyệt.
- **Kiểm thử:**
  - `assembleRelease` có khoá và pin qua; `apksigner` xác nhận chữ ký khớp `SIGNING_CERT_SHA256`.
  - Chạy cả stack trên máy dev (cổng 18443, chứng chỉ nội bộ của Caddy): `/actuator/health` 200, `/api/catalog` 200, trang tải 200, APK 200 với đúng content type, `/actuator/env` 404, có HSTS nên server nhận đúng `X-Forwarded-Proto` từ Caddy.
- **Ghi chú cho báo cáo:** bộ nhớ server ở đây là của tiến trình Java phía máy chủ, không phải mục tiêu 150 MB của app.

## 2026-12-15 22:30 · Deploy thành bước thủ công, qua environment `production`

- **Vấn đề:** S10 trong đợt audit 2026-12-15. Mỗi lần push lên `main` là CI tự deploy lên VPS, không có ai duyệt. Từ hôm nay việc đã xong được push thẳng lên `main`, không qua PR, nên một commit lỗi hoặc độc hại sẽ lên server công khai ngay. User `deploy` lại ngang quyền root qua nhóm `docker`.
- **Thay đổi:**
  - `.github/workflows/ci.yml`:
    - Thêm trigger `workflow_dispatch`.
    - Job `deploy` chỉ chạy khi có người khởi chạy workflow bằng tay trên `main` (`github.event_name == 'workflow_dispatch'`).
    - Gắn job vào environment `production`, có URL của server.
    - Push lên `main` giờ chỉ build và test.
  - `deploy/README.md`: viết lại cách deploy (nút Run workflow hoặc `gh workflow run CI --ref main`) và cách rollback.
  - `security/README.md`: thêm SEC-117 (IMPLEMENTED), cập nhật tổng số và dòng S10.
- **Đo trước → sau:**
  - Số commit lên server mà không ai chủ động bấm: mọi push lên `main` → 0.
  - Thời gian deploy: chưa đo vì không đổi, vẫn là các job cũ.
- **AI:**
  - Claude Opus 5.5 đề xuất mục A1 khi rà các yêu cầu bảo mật còn thiếu.
  - Claude kiểm tra thấy tài khoản CuongHayHo chỉ có quyền write, không phải admin, nên không tạo được environment có người duyệt.
  - Người dùng chọn cách deploy thủ công.
- **Kiểm thử:** xem mục kiểm tra sau khi push.
  - Push này phải chạy test nhưng job deploy bị bỏ qua.
  - Chưa chạy thử một lần deploy thủ công.
- **Ghi chú cho báo cáo:**
  - Bất kỳ ai có quyền write đều khởi chạy deploy được, nên đây là một bước chủ động chứ chưa phải duyệt bởi người thứ hai.
  - Muốn có người duyệt thật thì admin repo (Cleans3) phải thêm required reviewers cho environment `production`. Nên chuyển `DEPLOY_SSH_KEY` sang secret của environment đó, để chỉ job đã được duyệt mới đọc được khoá.
  - Còn lại của S10: chưa ghim action theo SHA, user `deploy` vẫn ngang root.

## 2026-12-15 23:10 · Server kết nối DB bằng role chỉ được sửa dữ liệu (S8)

- **Vấn đề:** S8 trong đợt audit 2026-12-15. Server dùng chính tài khoản owner mà Flyway dùng (trên VPS là superuser của image postgres). Một lỗi SQL injection có thể DROP bảng, TRUNCATE `audit_log`, hoặc tắt trigger chỉ-ghi-thêm của nhật ký kiểm toán và sổ ví. Như vậy yêu cầu "audit log append-only" của SPEC §6 chỉ đứng vững khi server không có lỗi.
- **Thay đổi:**
  - `config/AppDbRole.java` là callback Flyway `AFTER_MIGRATE`, chạy bằng quyền owner sau mỗi lần migrate. Nó tạo hoặc cập nhật role `spring.datasource.username` với các thuộc tính:
    - `LOGIN`, không superuser, không tạo DB hay role, không `BYPASSRLS`.
    - `CONNECT`, `USAGE` trên schema; `SELECT/INSERT/UPDATE/DELETE` trên mọi bảng; `USAGE/SELECT` trên sequence.
    - Bỏ `DELETE` trên `audit_log`, bỏ `UPDATE/DELETE` trên `wallet_tx`, bỏ mọi quyền trên `flyway_schema_history`.
    - Không có `TRUNCATE`/`TRIGGER`/`CREATE`, không sở hữu bảng nào.
    - Quyền được cấp lại mỗi lần khởi động, nên bảng thêm sau tự được phủ.
    - Tên và mật khẩu được quote ở phía server bằng `format(%I, %L)`.
  - `application.yml`:
    - `spring.flyway.user/password` dùng owner (`SHELFTAP_DB_USER/PASSWORD`).
    - Datasource dùng `SHELFTAP_DB_APP_USER/APP_PASSWORD`. Thiếu thì quay về owner và log WARN, để máy dev cũ vẫn chạy.
  - Deploy:
    - `make-env.sh` tự thêm `SHELFTAP_DB_APP_PASSWORD` (48 ký tự hex) nếu `.env` chưa có.
    - `compose.yml` đặt `SHELFTAP_DB_APP_USER=shelftap_app` và bắt buộc có mật khẩu.
  - Test:
    - `IntegrationTest` cho Flyway chạy bằng owner của container, còn server chạy bằng `shelftap_app`, nên cả bộ test chạy dưới role mới.
    - Mới: `AppDbRoleTest`.
    - Sửa `SecurityTest.theAuditLogCannotBeChangedOrDeleted`: lệnh DELETE giờ bị chặn từ quyền, còn lệnh UPDATE vẫn bị trigger chặn.
    - `StartupTest` thêm cấu hình Flyway.
  - Tài liệu: `server/README.md`, `server/.env.example`, `security/README.md` (SEC-118 VERIFIED, S8 xong, ghi chú trigger).
- **Đo trước → sau:** lệnh mà role của server làm được.

  | Lệnh | Trước | Sau |
  |---|---|---|
  | `drop table`, `alter table`, `create table`, `truncate` | được | bị từ chối |
  | `disable trigger`, thay hàm trigger | được | bị từ chối |
  | `delete from audit_log`, `update/delete wallet_tx` | trigger chặn | bị từ chối ngay từ quyền |
  | Đọc `flyway_schema_history` | được | bị từ chối |

  Thời gian: chưa đo. Mỗi lần khởi động thêm khoảng 10 câu lệnh GRANT.
- **AI:**
  - Claude Opus 5.5 đề xuất A3 khi rà các yêu cầu bảo mật.
  - Claude chọn callback chạy mỗi lần khởi động thay vì migration. Lý do: mật khẩu nằm trong biến môi trường, quyền tự phủ bảng mới, và tạo role lại được nếu bị xoá.
  - Người dùng duyệt làm.
- **Kiểm thử:**
  - `./gradlew :server:test`: 276/276 đạt, 0 bỏ qua, toàn bộ chạy bằng `shelftap_app`.
  - `make-env.sh` chạy thử trong thư mục tạm: tạo mới có mật khẩu; xoá rồi chạy lại thì thêm đúng một dòng, các dòng khác giữ nguyên.
  - `docker compose config` báo lỗi rõ ràng khi thiếu mật khẩu.
- **Ghi chú cho báo cáo:**
  - Mật khẩu owner vẫn nằm cùng file `.env` trên VPS. Ai chiếm được cả server vẫn lấy được, nên S8 chỉ chặn lỗi SQL trong server chứ không chặn việc chiếm máy.
  - Thủ thư hay thành viên vẫn sửa được dữ liệu đúng như trước. Role này không thay cho phân quyền ở tầng ứng dụng.

## 2026-12-16 00:10 · Chạm thẻ chỉ đăng nhập trên điện thoại đã tin cậy (A4, SEC-119)

- **Vấn đề:** SEC-13. Đăng nhập Android bằng chạm thẻ (mode `CARD`) chỉ chứng minh người đó đang cầm thẻ. Thẻ cố ý từ chối VERIFY PIN qua NFC (card-spec §4), nên điện thoại không nhập được PIN. Người nhặt được thẻ có thể dùng điện thoại của mình để đăng nhập, xem các khoản đang mượn, và mượn hay gia hạn sách dưới tên chủ thẻ.
- **Thay đổi:**
  - Người dùng chọn cách "chỉ máy đã tin cậy". Ba cách khác bị bỏ: thêm PIN ứng dụng (nhiều việc), cho phiên thẻ chỉ được xem (giảm ích lợi của chạm thẻ), cho nhập PIN qua NFC (đi ngược quyết định trong card-spec).
  - `V12__trusted_device.sql` tạo bảng `trusted_device (member_id, device_id, trusted_at)`, xoá theo thành viên. Migration này cũng đánh dấu tin cậy sẵn cho các điện thoại đang có phiên mật khẩu còn sống trong 90 ngày, để người đang dùng app không bị chặn sau khi deploy.
  - `auth/TrustedDevices.java`:
    - Đăng nhập bằng mật khẩu đánh dấu tin cậy cho điện thoại đó (`AuthService.login`).
    - Các trường hợp gỡ tin cậy:
      - Kết thúc phiên của một điện thoại thì gỡ điện thoại đó.
      - "Đăng xuất mọi nơi khác" và đổi mật khẩu thì gỡ mọi điện thoại trừ máy hiện tại.
      - Thủ thư kết thúc mọi phiên thì gỡ tất cả.
      - Xoá tài khoản thì gỡ theo.
  - `CardService.authenticate`:
    - Mode `CARD` từ điện thoại chưa tin cậy, hoặc tin cậy đã quá `shelftap.auth.trusted-device-age` (mặc định P90D), nhận 403 `DEVICE_NOT_TRUSTED` và ghi audit `DENIED_UNTRUSTED_DEVICE`.
    - Việc kiểm tra nằm sau bước kiểm chữ ký, nên chỉ người cầm thẻ mới thấy lỗi này.
    - `CARD_PIN` (kiosk) không bị ảnh hưởng.
  - `server/API.md`: thêm mã lỗi mới và đoạn "Trusted phone for a plain tap".
  - Android: thêm `ErrorCode.DEVICE_NOT_TRUSTED` và thông báo vi/en hướng dẫn đăng nhập bằng mật khẩu một lần.
  - `security/README.md`: SEC-119 (VERIFIED), ghi chú giới hạn.
- **Đo trước → sau:** thẻ nhặt được, chạm trên điện thoại của người nhặt: đăng nhập được → bị từ chối (test `aTapOnAPhoneThatNeverSignedInWithThePasswordIsRefused`). Thời gian: chưa đo. Mỗi lần chạm thẻ thêm một truy vấn theo khoá chính.
- **AI:**
  - Claude Opus 5.5 phát hiện việc nhập PIN qua NFC bị thẻ cấm, nên đưa ra 4 cách. Người dùng chọn cách "chỉ máy đã tin cậy".
  - Claude thêm phần đánh dấu tin cậy sẵn trong migration, để người đang dùng app không bị chặn ngay sau khi deploy.
- **Kiểm thử:**
  - Server: `./gradlew :server:test` 280/280 đạt, trước khi thêm phần đánh dấu tin cậy sẵn. Sau đó chạy lại `TrustedDeviceMigrationTest`, `EncryptCccdMigrationTest` và `CardLoginTest`, đều đạt.
  - Test mới trong `CardLoginTest`:
    - Điện thoại chưa tin cậy bị từ chối, không tạo phiên, có dòng audit; `CARD_PIN` vẫn qua.
    - Đăng nhập mật khẩu chỉ làm tin cậy đúng điện thoại đó.
    - Hết hạn sau 90 ngày.
    - "Đăng xuất mọi nơi khác" gỡ điện thoại kia.
  - `TrustedDeviceMigrationTest`: chỉ phiên mật khẩu còn sống trong 90 ngày được đánh dấu sẵn. Phiên bị thu hồi, phiên thẻ, phiên quá cũ và token đã xoay vòng thì không.
  - Android: `testDebugUnitTest` 209/209 đạt.
- **Ghi chú cho báo cáo:**
  - `deviceId` là UUID do app tự tạo và lưu trong DataStore (S16). Ai lấy được nó từ một điện thoại đang mở khoá vẫn giả được máy tin cậy, nên đây là ràng buộc theo thiết bị chứ chưa phải attestation.
  - App cũ (chưa có mã lỗi mới) sẽ hiện thông báo lỗi chung cho tới khi cài APK mới.

## 2026-12-16 00:40 · Ghim khoá của chính server thay cho root Let's Encrypt (A5, SEC-120)

- **Vấn đề:** SEC-97, A5. Bản release ghim ba root của Let's Encrypt (ISRG X1, X2, Root YE). Như vậy bất kỳ chứng chỉ Let's Encrypt nào cấp cho domain đều qua được, nên ghim hầu như không thêm gì so với kiểm tra TLS thường. Root được ghim vì Caddy tạo khoá mới mỗi lần gia hạn chứng chỉ (60–90 ngày).
- **Thay đổi:**
  - `deploy/Caddyfile`: site thêm `tls { key_type p256; reuse_private_keys }`, nên Caddy giữ nguyên khoá P-256 qua mỗi lần gia hạn. Đã kiểm tra với Caddy 2.11.9, cùng bản trên VPS: `caddy adapt` ra `reuse_private_keys: true` và vẫn giữ issuer `acme`.
  - `deploy/api-pins.txt`, giá trị công khai, nằm trong repo:
    - Pin 1: khoá đang chạy. Đã đối chiếu với chứng chỉ trên mạng và với khoá Caddy lưu trên VPS (chỉ băm khoá công khai, không in khoá ra).
    - Pin 2: khoá dự phòng P-256 mới tạo, chỉ nằm trên máy chủ dự án (`%USERPROFILE%\.shelftap\pin-backup-key.pem`), không có trên VPS hay trong repo.
  - `ci.yml`: CI đọc pin từ file này, không dùng biến `SHELFTAP_API_PINS` nữa. Biến đó chỉ owner repo sửa được, còn file thì được duyệt cùng code.
  - `deploy/README.md`: viết lại mục "Certificate pins", gồm cách kiểm tra pin và quy trình chuyển sang khoá dự phòng.
  - `security/README.md`: SEC-120 (IMPLEMENTED), sửa các câu nói về pin root.
- **Đo trước → sau:** chứng chỉ khác của cùng domain, kể cả chứng chỉ Let's Encrypt thật: qua pin → bị từ chối.
  - `curl --pinnedpubkey` với bộ pin mới: 200.
  - Chỉ với pin dự phòng: lỗi 90 (pin không khớp), đúng như mong đợi.
- **AI:**
  - Claude Opus 5.5 đề xuất A5 và kiểm tra Caddy có hỗ trợ `reuse_private_keys`.
  - Claude tạo khoá dự phòng ngoài VPS, đổi CI sang đọc pin từ file, và viết quy trình chuyển khoá.
  - Người dùng duyệt làm.
- **Kiểm thử:**
  - `caddy adapt` Caddyfile mới.
  - Đối chiếu pin với chứng chỉ trên mạng và với khoá Caddy lưu.
  - `curl --pinnedpubkey` cả hai trường hợp.
  - Thử pipeline `grep | paste` của CI ra đúng hai pin.
  - Chưa build release trên máy (cần keystore). CI build và deploy sẽ kiểm tra tiếp.
- **Ghi chú cho báo cáo:**
  - Phải giữ khoá server, nằm trong volume `caddy_data`, và khoá dự phòng. Mất cả hai thì app đã cài không kết nối được, phải cài APK mới. Trang tải APK không bị ảnh hưởng, vì trình duyệt không dùng pin của app.
  - APK cũ ghim root vẫn chạy, vì chứng chỉ vẫn do Let's Encrypt cấp.
  - Bản desktop dùng `SHELFTAP_API_PINS` riêng của nó, không đổi trong lần này.

## 2026-12-16 01:00 · SEC-81 (Admin) chuyển sang PARTIAL theo đúng thực tế (A6, chỉ tài liệu)

- **Vấn đề:** `security/README.md` và `EVIDENCE.md` ghi SEC-81 "Admin functions" là PLANNED, kèm câu "no endpoint or desktop screen manages staff accounts". Thực tế phần quản lý tài khoản thủ thư đã có:
  - `/api/staff/**` chỉ role ADMIN gọi được, và mọi thao tác đổi cần đăng nhập mới;
  - desktop có `AdminController`;
  - có test `StaffAdminTest` (8 test).
- **Thay đổi:** chỉ sửa tài liệu, không đổi code.
  - SEC-81 chuyển PLANNED → PARTIAL, kèm bằng chứng.
  - Bảng tổng: PARTIAL 6, PLANNED 2.
  - Mục "Not done" ghi rõ hai phần chưa làm: sửa chính sách mượn (vẫn để trong config theo SPEC §6.2) và quản lý khoá thẻ (một `K_master`, không xoay khoá, phát hành thẻ không cần người duyệt thứ hai).
  - `EVIDENCE.md` thêm đoạn cập nhật ngày 2026-12-15.
- **Đo trước → sau:** chưa đo, vì chỉ sửa tài liệu.
- **AI:**
  - Claude Opus 5.5 rà SPEC §1 với code và thấy phần tài khoản thủ thư đã xong. Claude đưa ra 4 hướng: chỉ sửa tài liệu, cho sửa chính sách mượn, xoay khoá master, Admin duyệt phát hành thẻ.
  - Người dùng chọn chỉ cập nhật tài liệu.
- **Kiểm thử:** `StaffAdminTest` nằm trong lần chạy `./gradlew :server:test` 280/280 hôm 2026-12-15.
- **Ghi chú cho báo cáo:** sửa chính sách mượn và quản lý khoá thẻ là quyết định để lại, không phải lỗi. Báo cáo nên nói rõ lý do (SPEC §6.2; xoay khoá master cần có thẻ thật).

## 2026-12-16 · Màn Ví Android: tải lại số dư khi quay lại, phí quá hạn, giờ giao dịch, TalkBack

- **Vấn đề:** màn Ví trên main (bản của Cleans3, có nạp QR trong app) chỉ tải ví một lần lúc tạo ViewModel. ViewModel sống theo phiên, nên sau khi nạp tiền ở kiosk hoặc quầy, quay lại màn Ví vẫn thấy số dư cũ. Ngoài ra:
  - phí năm quá hạn không có cảnh báo, chỉ có dòng "Đã đóng đến";
  - giao dịch không có giờ và dùng dấu `-`;
  - TalkBack đọc từng ô chữ riêng;
  - một loại giao dịch mới từ server (kind lạ) làm hỏng cả màn;
  - `Wallet` in số dư ra log qua `toString()`.
- **Thay đổi:** chuyển các phần tốt của bản `opt/ui-ux` sang bản của Cleans3, giữ nguyên phần nạp QR.
  - `WalletViewModel.refreshWallet()` được gọi trong `LifecycleResumeEffect`. Số cũ vẫn hiện trong lúc hỏi lại; nếu lỗi thì hiện lỗi kèm nút thử lại, không giữ số dư có thể đã cũ. Không hỏi trùng khi lần tải đầu còn đang chạy. `load()` huỷ lần tải trước.
  - `WalletSummary`: STAFF hiện "Miễn phí"; phí quá hạn hiện ô đỏ, icon và câu hướng dẫn; còn lại hiện ngày đã đóng đến và mức phí/năm.
  - Dòng giao dịch có ngày giờ theo múi giờ máy, dùng dấu trừ thật `−`, tiền vào màu xanh, tiền ra màu chữ thường. TalkBack đọc cả dòng thành một câu ("cộng/trừ").
  - `WalletTxKind.OTHER` làm mặc định cho kind lạ (nhờ `coerceInputValues`). `Wallet` và `WalletTx` không in số tiền trong `toString()`.
  - Chuỗi mới có cả tiếng Việt và tiếng Anh.
- **Đo trước → sau:** không đo hiệu năng. Thêm một lần gọi `GET /api/me/wallet` mỗi khi màn Ví hiện lại.
- **AI:** Claude Opus 5.5 so sánh hai bản, đề xuất giữ bản của Cleans3 làm gốc và chuyển các ưu điểm sang. Người dùng đồng ý.
- **Kiểm thử:** `WalletViewModelTest` thêm 7 test (tải lại, không hỏi trùng, lỗi khi tải lại, phí quá hạn, dấu tiền, giờ, tên loại giao dịch). `WalletApiTest` thêm 5 test (Bearer, kind lạ, refresh token, 401 lần hai, không in số dư).

## 2026-12-16 · App Android: kéo xuống để tải lại, và tự hỏi lại server khi quay lại màn

- **Vấn đề:** các ViewModel sống suốt phiên đăng nhập và chỉ tải dữ liệu một lần, khi được tạo. Mượn hoặc trả ở quầy, sách được giữ cho mình, nộp phạt ở quầy: màn Sách đang mượn, Đặt trước, Lịch sử không đổi, phải tắt app hoặc đăng xuất mới thấy. App cũng không có cách làm mới bằng tay nào (không có pull-to-refresh).
- **Thay đổi:**
  - `Fetches` (Common.kt): mỗi màn chỉ có một lần gọi server tại một thời điểm.
    - `restart` là tải từ đầu: lần đầu, hoặc nút Thử lại.
    - `again` là hỏi lại khi màn đã có dữ liệu: khi kéo xuống (có vòng quay) hoặc lặng lẽ khi quay lại màn. Đang có lần gọi chạy thì không gọi thêm.
  - `RefreshBox`: Material 3 `PullToRefreshBox` theo màu của theme.
  - **Sách đang mượn:** kéo xuống, và tự hỏi lại khi quay lại màn. Lấy lại lượt mượn, tiền phạt và số dư. Danh sách vẫn hiện trong lúc chờ; nếu lỗi thì giữ danh sách và báo lỗi ở trên.
  - **Đặt trước:** kéo xuống và tự hỏi lại khi quay lại màn, nên thấy WAITING chuyển sang READY.
  - **Lịch sử:** chỉ kéo xuống. Không tự hỏi lại, vì phiên đăng nhập bằng thẻ không được đọc lịch sử, tự hỏi lại sẽ chỉ bật hộp nhập mật khẩu. Lịch sử trống vẫn là một danh sách cuộn được, nên kéo được.
  - **Ví:** thêm kéo xuống. Tự hỏi lại khi quay lại màn đã có từ trước, nay dùng chung `Fetches`.
- **Đo trước → sau:** không đo hiệu năng. Mỗi lần mở lại màn Sách đang mượn tốn thêm 3 request (lượt mượn, tiền phạt, ví), màn Đặt trước thêm 1 request.
- **AI:** Claude Opus 5.5 phát hiện app không có cách làm mới và đề xuất sửa. Người dùng đồng ý làm ngay để kịp demo.
- **Kiểm thử:** `ScreenRefreshTest` có 8 test:
  - mượn ở quầy hiện ra khi quay lại màn mà không hiện khung tải;
  - kéo xuống thì hiện vòng quay; lỗi thì giữ danh sách;
  - lần tự hỏi lại ngay sau lần tải đầu không gọi trùng;
  - kéo xuống trong lúc đang tự hỏi lại thì chỉ gọi một lần;
  - kéo xuống khi lần tải đầu chưa xong thì vòng quay tắt đúng lúc lần tải đó xong;
  - đặt trước chuyển READY;
  - lịch sử kéo xuống, và trả 403 thì hiện thẻ nhập mật khẩu;
  - ví kéo xuống.
  - Kết quả: Android 229/229. Chạy lại 3 lớp test liên quan thêm 2 lần, đều qua.
- **Lỗi bắt được khi viết test:** bản đầu của `Fetches` coi lần gọi là xong ngay khi các lệnh con vừa được khởi chạy. Hậu quả là kéo xuống đúng lúc lần tải đầu chưa xong thì vòng quay không bao giờ tắt. Đã sửa bằng `coroutineScope`: lần gọi chỉ xong khi mọi câu trả lời đã về.

## 2026-12-16 · App Android: tải lại trang chi tiết sách và danh mục, giữ kết quả 15 giây; sửa vị trí vòng quay

- **Vấn đề:**
  - Trang chi tiết sách tải một lần cho mỗi quyển và giữ suốt phiên đăng nhập. Số "còn N bản" và ảnh bìa vừa sửa không đổi, kể cả khi mở lại.
  - Danh mục và "Tất cả sách" chỉ tải lúc mở app, nên sách thủ thư vừa thêm không hiện.
  - Lỗi trong bản 0.1.72: các trang cuộn dưới thanh tiêu đề dạng kính, nên vòng quay kéo-để-tải-lại bị thanh tiêu đề che mất.
- **Thay đổi:**
  - **Trang chi tiết sách:** hỏi lại server mỗi khi mở hoặc quay lại trang. `LifecycleResumeEffect` lấy `titleId` làm khoá, nên chọn quyển khác ở bố cục hai cột cũng hỏi lại. Thêm kéo xuống để tải lại. Lỗi khi hỏi lại thì giữ trang và báo dưới tên sách.
  - **Giữ kết quả 15 giây** (`FRESH_MS`): mở lại cùng quyển trong vòng 15 giây thì dùng kết quả vừa có, không gửi request. Lý do: các route danh mục tính chung 120 request/phút cho mỗi IP, mà điện thoại dùng chung Wi-Fi thư viện thì chung một IP. Kéo xuống thì luôn hỏi lại.
  - **Danh mục (trang chủ) và Tất cả sách:** kéo xuống để tải lại trang đầu với từ khoá đang tìm, thay cho các trang đã tải. Đang tải một trang thì kéo không làm gì. Lỗi thì giữ danh sách và báo ở cuối.
  - **`RefreshBox`:** vòng quay nằm dưới thanh tiêu đề (`LocalPageInsets.top`), cộng thêm `indicatorTop` ở chế độ danh sách, nơi ô tìm kiếm nổi trên các dòng.
- **Đo trước → sau:**
  - Mở trang sách: trước đây 1 request cho mỗi quyển trong cả phiên; nay 1 request mỗi lần mở, nếu lần hỏi trước đã quá 15 giây.
  - Mỗi lần kéo xuống: 1 request.
  - Chưa đo trên máy thật.
- **AI:** Claude Opus 5.5 đề xuất làm phần này cùng việc giữ kết quả để giảm request trên Wi-Fi dùng chung, người dùng đồng ý. Claude tự phát hiện lỗi vòng quay bị che khi đọc `pagePadding`.
- **Kiểm thử:**
  - `CatalogRefreshTest` có 5 test:
    - mở lại trong 15 giây không gửi request, đủ 15 giây thì hỏi lại;
    - kéo xuống luôn hỏi lại và cập nhật ảnh bìa;
    - lỗi thì giữ trang;
    - kéo xuống ở danh mục thì hiện sách mới;
    - kéo xuống lúc đang tải không gửi thêm, lỗi thì giữ danh sách.
  - Android 234/234. Chạy lại 3 lớp test liên quan thêm 2 lần, đều qua.
  - Vị trí vòng quay chưa được kiểm chứng bằng mắt, vì test không vẽ giao diện.

## 2026-12-16 · App Android: dòng sách trong danh mục theo kịp trang chi tiết

- **Vấn đề (người dùng báo trên 0.1.74):** ở trang chi tiết sách, kéo xuống thì số bản còn lại cập nhật. Nhưng quay về "Xem tất cả sách" thì dòng của quyển đó vẫn là số cũ, phải kéo xuống ở danh mục thêm một lần nữa. Lý do: trang chi tiết và danh mục mỗi bên giữ dữ liệu riêng, không báo cho nhau.
- **Thay đổi:**
  - `Repository.title()` lưu kết quả mới vào bộ nhớ `seen` và phát nó qua `titleUpdates` (SharedFlow, chỉ trong bộ nhớ, toàn là dữ liệu danh mục công khai).
  - `CatalogViewModel` lắng nghe `titleUpdates` và thay đúng dòng của quyển đó (số bản còn lại, ảnh bìa) ở trang chủ, Tất cả sách và kết quả tìm kiếm. Không gửi thêm request nào.
- **Đo trước → sau:** không thêm request. Trước đây phải kéo xuống ở danh mục, tốn 1 request; nay không cần.
- **AI:** người dùng phát hiện khi thử bản 0.1.74 trên máy. Claude Opus 5.5 tìm ra nguyên nhân và sửa.
- **Kiểm thử:** `CatalogRefreshTest` thêm 1 test: trang sách nhận số mới thì dòng trong danh sách đổi theo, các dòng khác giữ nguyên, danh sách không gọi lại server. Android 235/235; chạy lại 2 lớp test danh mục thêm 2 lần, đều qua.

## 2026-12-16 · App Android: danh mục tự tải lại khi cũ hoặc sau khi mượn; vòng quay quay tối thiểu 1 giây

- **Vấn đề:**
  - Sau khi mượn sách (trong app hoặc ở quầy), số "còn N bản" trong danh mục vẫn là số cũ cho đến khi kéo xuống.
  - Người dùng thử 0.1.74: kéo xuống thì vòng quay biến mất gần như ngay lập tức, vì request xong dưới 100 ms, nên không biết đã tải lại chưa.
- **Thay đổi:**
  - `Repository` đánh dấu danh mục là cũ sau khi tự mượn sách (`checkout`) hoặc huỷ đặt trước (`cancelReservation`, có thể trả bản sao đang giữ về kệ). Đọc dấu này bằng `takeCatalogStale()`, chỉ dùng được một lần.
  - `CatalogViewModel.refreshIfStale()` chạy khi danh mục hiện lại (`LifecycleResumeEffect`). Nó lặng lẽ tải lại trang đầu khi:
    - điện thoại vừa đánh dấu danh mục là cũ; hoặc
    - trang đầu đã quá 1 phút (`STALE_MS`) **và** người dùng chưa cuộn sang trang sau. Trường hợp này bắt được cả mượn hoặc trả ở quầy.
    - Như vậy cách này gửi tối đa 1 request mỗi phút, phù hợp giới hạn 120 request/phút chia chung theo IP.
  - Nếu người dùng cuộn tới cuối trong lúc đang tải lại, app huỷ lần tải lại và tải trang tiếp theo. Tránh kẹt ở 20 quyển, và tránh kết quả tải lại thay mất trang đang xem.
  - `RefreshBox`: sau mỗi lần kéo, vòng quay quay ít nhất `MIN_REFRESH_SPIN_MS` = 1 giây; request lâu hơn thì quay tới khi xong.
  - Tham số `nowMs` của `CatalogViewModel` đặt trước `offlineSearch`, để `offlineSearch` vẫn là lambda cuối như test cũ đang dùng. Nơi tạo ViewModel trong app đổi sang truyền theo tên.
- **Đo trước → sau:** quay lại danh mục tốn tối đa 1 request mỗi phút, hoặc 1 request sau mỗi lần mượn trong app. Chưa đo trên máy thật.
- **AI:** Claude Opus 5.5 đề xuất vá chỗ lệch dễ thấy nhất trước demo, thay cho việc gom dữ liệu về một nơi chung (để sau demo). Thời gian quay tối thiểu của vòng quay là ý của người dùng.
- **Kiểm thử:**
  - `CatalogRefreshTest` thêm 2 test:
    - mượn trong app thì lần hiện danh mục kế tiếp tải lại, và dấu chỉ dùng một lần;
    - dưới 1 phút thì không tải lại, đủ 1 phút thì tải lại, đã cuộn sang trang sau thì không.
  - Android 237/237, build lại từ đầu. Chạy lại 2 lớp test danh mục thêm 3 lần, đều qua.
  - Vòng quay 1 giây là thay đổi giao diện, chưa có test và chưa xem trên máy.

## 2026-12-16 · App Android: các trang con của Tài khoản có thanh tiêu đề, nội dung không còn bị che

- **Vấn đề (người dùng báo trên 0.1.78):** ba trang Dữ liệu của tôi, Thiết bị đã đăng nhập và Đổi mật khẩu bị lệch bố cục; trang Lịch sử đọc thì bình thường. Nguyên nhân:
  - `titleOf()` trả `null` cho ba trang con này (`password`, `sessions`, `mydata`), nên chúng không có thanh tiêu đề và không có nút ←.
  - Dải kính phía trên vẫn được vẽ đè lên đầu trang.
  - Mỗi trang tự vẽ tiêu đề với padding cố định. Dữ liệu của tôi và Thiết bị không chừa chỗ cho thanh trạng thái; Đổi mật khẩu chỉ chừa thanh trạng thái, nên phần đầu vẫn nằm dưới dải kính.
- **Thay đổi:**
  - `subTitleOf()` trong AppRoot: ba trang con có thanh tiêu đề giống trang danh sách sách, gồm nút ← (mô tả "Quay lại tài khoản", chuỗi mới `back_to_account`) và tên trang. Trên màn hình rộng dùng `AppTitleBar`. `AppTopBar` có thêm tham số `backDescription`.
  - Bỏ tiêu đề tự vẽ trong ba trang, vì thanh đã có tên trang. Riêng màn đổi mật khẩu bắt buộc lần đầu không có thanh nên vẫn giữ tiêu đề.
  - Dữ liệu của tôi dùng `pagePadding`. Dòng "Đã lưu tệp" có màu xanh.
  - Thiết bị: dòng lỗi nằm trong danh sách, ngay dưới thanh tiêu đề.
  - Nội dung: chú thích "Xóa tài khoản" và lỗi `ACCOUNT_HAS_OPEN_ITEMS` nay nói thêm điều kiện ví chưa có giao dịch, đúng luật của server (`server/API.md`, `POST /api/me/erasure`). Trước đây chỉ nói sách và phạt, nên ai đã dùng ví sẽ không hiểu vì sao xoá không được.
- **Đo trước → sau:** không đo, chỉ là bố cục.
- **AI:** người dùng phát hiện trên máy và chỉ ra rằng mọi trang con của Tài khoản đều lỗi, trừ Lịch sử đọc. Claude Opus 5.5 tìm ra nguyên nhân chung ở `titleOf` và cách vẽ dải kính.
- **Kiểm thử:** Android 237/237, build debug thành công. Bố cục chưa được kiểm chứng bằng mắt: test không vẽ giao diện, và Claude không đăng nhập được vào tài khoản trên VPS.

## 2026-12-16 · App Android: nội dung đầu các trang con của Tài khoản không còn bị mờ

- **Vấn đề (người dùng báo trên 0.1.80):** dòng đầu của ba trang Đổi mật khẩu, Thiết bị đã đăng nhập, Dữ liệu của tôi hơi mờ. Dải kính dưới thanh tiêu đề (`GlassBand`) cao bằng thanh cộng thêm `Spacing.l` (16 dp), và độ mờ giảm dần trong 16 dp đó. Nội dung ba trang lại bắt đầu chỉ cách thanh 8 dp (Đổi mật khẩu là 0 dp), nên dòng chữ đầu nằm trong vùng còn mờ.
- **Thay đổi:** thêm hằng `BelowBand` = 24 dp (PageInsets.kt). Ba trang bắt đầu nội dung cách thanh 24 dp, ra hẳn khỏi vùng mờ. Màn đổi mật khẩu bắt buộc lần đầu không có thanh nên giữ nguyên.
- **Đo trước → sau:** không đo, chỉ là bố cục.
- **AI:** người dùng phát hiện trên máy. Claude Opus 5.5 đọc `GlassBand` để tìm ra chiều cao vùng mờ.
- **Kiểm thử:** Android 237/237, build debug thành công. Chưa kiểm chứng bằng mắt.

## 2026-12-16 · Đặt trước: thủ thư thấy sách đang giữ, bản mới giao cho người chờ, không đặt trước khi sách còn trên kệ

- **Vấn đề:** ba chỗ thiếu của đặt trước.
  1. Thủ thư không thấy gì. Trả sách ở quầy không báo bản đó đang giữ cho ai, và không có danh sách sách đang giữ, nên dễ xếp nhầm sách lên kệ.
  2. Thêm bản mới, hoặc đưa bản về LENDABLE, không giao cho người đang chờ. Bản mới ai cũng mượn được trong khi đặt trước vẫn WAITING.
  3. Đặt trước được cả khi sách còn trên kệ. Khi đó đặt trước chỉ nằm chờ lượt trả kế tiếp.
- **Thay đổi:**
  - **API (`server/API.md` sửa trước):**
    - `ReturnResult` có thêm `held` và `heldFor`. `heldFor` gồm `reservationId`, `memberId`, `fullName`, `holdUntil`, và chỉ có ở `POST /api/desk/returns`.
    - Route mới `GET /api/desk/holds` trả `[HoldRow]`, chỉ cho nhân viên, audit `HOLDS_VIEW`.
    - Mã lỗi mới `COPY_AVAILABLE` (409).
    - Thêm một đoạn mô tả cách đặt trước đi theo bản sách.
  - **Server:**
    - `ReservationService.holdFreeCopies(title)` giao mọi bản trống (cho mượn được, không ai đang mượn, không đang giữ) cho người chờ lâu nhất. Truy vấn khoá hàng `copy` bằng `for update of c`.
    - `copyChanged(copy)`: bản đang giữ bị đổi sang WITHDRAWN hoặc LOST thì đặt trước quay về WAITING, giữ nguyên chỗ trong hàng (`seq`), audit `RESERVE_RELEASE`. Sau đó giao lại các bản trống.
    - `CatalogAdmin.createCopy` và `editCopy` gọi hai hàm trên.
    - `Retention.run` mỗi giờ gọi `holdFreeCopiesEverywhere()`, sửa luôn dữ liệu cũ đang lệch.
    - `reserve()` từ chối khi `copiesAvailable > 0`.
    - `/api/me/returns` trả `held` nhưng không trả tên người giữ.
  - **Web và desktop:**
    - Trả sách ở quầy hiện banner "Bản này đang được giữ cho … đến …: để lên kệ sách đặt trước", và kết quả có thêm dòng "Đặt trước".
    - Bảng mới "Sách đang giữ chờ lấy" (tên sách, mã vạch, kệ, giữ cho, giữ đến), kèm nút Tải lại.
    - Kiosk: trả một bản có người đặt trước thì nhắc để sách ở quầy.
  - **Android:**
    - Trang sách còn bản trên kệ thì nút đặt trước tắt và ghi "Còn trên kệ · mượn ngay".
    - Server trả `COPY_AVAILABLE` (có bản vừa được trả lúc trang đang mở) thì trang hỏi lại số bản trước, rồi mới báo lý do.
  - `security/README.md`: nhân viên chỉ thấy tên người khi bản sách đã được giữ (READY), không thấy ai đang chờ. Thành viên tự trả sách chỉ biết bản đó đang được giữ.
- **Đo trước → sau:** không đo, chỉ là chức năng.
- **AI:** người dùng yêu cầu sửa ba chỗ thiếu mà Claude đã chỉ ra khi giải thích chức năng đặt trước. Claude Opus 5.5 thiết kế và viết toàn bộ.
- **Kiểm thử:**
  - Server 355/355: thêm `ReservationHoldsTest` 8 test, sửa 4 test cũ vốn đặt trước khi sách còn trên kệ.
  - Hai test tranh chấp trong `LoanConcurrencyTest` nay tạo trạng thái "có người chờ bên cạnh một bản trống" trực tiếp trong DB, vì API không còn để lại trạng thái đó.
  - Desktop 251/251 (+2). Web: typecheck và 36/36.
  - Android 282, 1 hỏng là `ForgotPasswordViewModelTest`, từ nhánh accounts và không liên quan. Chạy lại 3 lần cùng `CatalogRefreshTest` đều 18/18, nên test đó chỉ chập chờn (hết 5 s chờ).
  - Chưa thử trên giao diện thật.

## 2026-12-16 · App Android: mọi màn bắt đầu dưới dải mờ của thanh trên, màn ngoài khung chính tránh thanh hệ thống

- **Vấn đề (người dùng báo trên 0.1.93):** vài màn bị lệch lên. Kiểm kê mọi route và mọi trạng thái gốc của `AppRoot`, rồi chụp app thật trên emulator `lowend36` ở hai cấu hình (720x1280 và 720x1600) bằng `UiAuditTest.tour`. Mép trên của nội dung được đo bằng điểm ảnh.
  - **Dính vào dải mờ** (dải này lấn 16 dp dưới thanh): Gợi ý, Ví, Lịch sử đọc, Tài khoản (nội dung cách thanh 8 dp) và ô tìm kiếm của Tất cả sách.
  - **Đè lên thanh hệ thống:** màn đổi mật khẩu lần đầu ("Đặt mật khẩu của riêng bạn") nằm ngoài khung chính nên khoảng trống phía trên bằng 0. Chip nằm dưới đồng hồ, nút Đăng xuất sát thanh cử chỉ. Màn khoá và màn mất mạng cùng kiểu: chúng căn giữa nên chỉ bị đè khi chữ cỡ lớn.
  - **Chỉ thấy khi đọc code, bộ chụp không tới được:** đăng nhập bằng thẻ (0 dp, emulator không có NFC nên không mở được màn này); khung xương lúc đang tải của mọi danh sách (0 dp); trang chủ Danh mục khi đang tải, lỗi hoặc rỗng (thấp hơn trạng thái thường 8 dp, nên nhảy khi có dữ liệu).
- **Thay đổi:**
  - `pagePadding` có thêm tham số `top`.
  - Gợi ý, Ví, Lịch sử đọc, Tài khoản, khung xương (`SkeletonList`) và đăng nhập bằng thẻ bắt đầu cách thanh `BelowBand` (24 dp).
  - Khối tìm kiếm của Tất cả sách hạ 16 dp, kéo theo dải mờ, danh sách và vòng quay "kéo để tải lại".
  - Trang chủ Danh mục khi đang tải, lỗi hoặc rỗng: + 8 dp.
  - Màn đổi mật khẩu lần đầu, khoá và mất mạng dùng `systemBarsPadding()`.
- **Đo trước → sau** (dp từ đáy thanh tới mép nội dung đầu, giống nhau ở cả hai cấu hình):

  | Màn | Trước | Sau |
  |---|---|---|
  | Gợi ý | 8 | 27 |
  | Ví | 8 | 24 |
  | Lịch sử đọc | 8 | 24 |
  | Tài khoản | 8 | 24 |
  | Tất cả sách | 8 | 24 |

  Không đổi: Danh mục 27, Đang mượn 20, Đặt trước 24, Thiết bị 24, Dữ liệu của tôi 27, Đổi mật khẩu 24. Màn đổi mật khẩu lần đầu: chip từ 0 thành dưới thanh trạng thái + 16 dp.
- **Bộ chụp `UiAuditTest`:**
  - Thêm Ví và ba trang con của Tài khoản.
  - Bấm menu bằng thao tác của hàng menu và chờ hàng hiện ra. Trước đó tour hỏng ở bước bấm menu ("Failed to inject touch input"), kể cả trước thay đổi này.
- **AI:** người dùng phát hiện lệch, rồi chỉ ra màn "Đặt mật khẩu của riêng bạn" mà lần quét đầu bỏ sót (lần đó chỉ đo các màn bộ chụp ghé qua). Claude Opus 5.5 kiểm kê lại toàn bộ và sửa.
- **Kiểm thử:** Android 284/284, build debug thành công. Tour chạy trọn ở cả hai cấu hình.

## 2026-12-16 16:40 · Trang sách nhớ các bản đang giữ khi mở lại

- **Vấn đề:** giữ 2 bản từ kệ rồi mở lại trang sách, nút quay về "Giữ để đến lấy". Số bản đang giữ (`heldHere`) chỉ được tăng trong bộ nhớ của trang sau khi bấm, không bao giờ hỏi server, nên trang tạo lại thì về 0. Đặt trước xếp hàng cũng mất trạng thái như vậy.
- **Thay đổi:**
  - `Repository.signedIn`: đã đăng nhập (`SessionState.Active`).
  - `TitleViewModel.mine()`: sau khi tải trang sách, thành viên đã đăng nhập hỏi `GET /api/me/reservations`, lọc theo đầu sách, rồi đặt `heldHere` (số lượt giữ từ kệ READY), `holdUntil` (hạn muộn nhất) và `reserved` (có lượt xếp hàng). Khách không hỏi. Lỗi mạng thì giữ nguyên nút, server vẫn chặn những gì không được phép.
  - `ShelfHoldTest` thêm 3 test: mở lại trang khi đã giữ 2 bản, khi đang xếp hàng, và khách không gọi API.
- **Đo:** thêm 1 request mỗi lần trang sách hỏi lại server (không quá 1 lần mỗi 15 giây mỗi sách, như trước), chỉ với thành viên đã đăng nhập, ở bucket của route thành viên, không phải bucket danh mục.
- **AI:** người dùng phát hiện lỗi trên máy thật (bản 0.1.100). Claude Opus 5.5 tìm nguyên nhân và sửa.
- **Kiểm tra:** Android 290/290 test, `assembleDebug` qua.

## 2026-12-16 17:05 · Sách quá hạn chặn mượn thêm, hiện tiền phạt tạm tính

- **Vấn đề:** tiền phạt chỉ được ghi lúc trả sách, nên người đang giữ sách quá hạn (ví dụ duc.vo: 2 cuốn, quá hạn 16 và 6 ngày) không có khoản phạt nào và vẫn mượn thêm được. Các app cũng không cho biết sẽ bị phạt bao nhiêu.
- **Thay đổi:**
  - `SPEC.md` §6.2 và `server/API.md`: lỗi mới `OVERDUE_LOAN` (409), `Loan` thêm `overdueDays` và `fineDueVnd` (số tạm tính, tiền phạt vẫn ghi lúc trả).
  - Server: `LoanService.checkout` từ chối khi thành viên có khoản mượn quá hạn chưa trả (sau `UNPAID_FINE`, trước giới hạn 5 cuốn), áp dụng cho cả tự mượn, quầy và kiosk. `LoanService.overdueDays` dùng chung cho tiền phạt lúc trả và số tạm tính trong `LoanViews`, nên hai số luôn khớp.
  - Android: thẻ khoản mượn quá hạn hiện "Quá hạn N ngày · phạt tạm tính X"; mượn bị chặn thì có nút "Xem khoản mượn".
  - Web (Lưu thông, trang thành viên) và desktop (Lưu thông, Thành viên, Hồ sơ, kiosk): cột hạn trả thêm số ngày quá hạn và tiền phạt tạm tính; thông báo cho `OVERDUE_LOAN`. Desktop chế độ giả lập (`FakeLibraryApi`) cũng áp dụng luật mới.
  - `deploy/test-data/README.md`: bước 7 của cuong.le giờ ra `OVERDUE_LOAN`, thêm bước 8b cho giới hạn 5 cuốn.
- **AI:** người dùng hỏi vì sao duc.vo quá hạn mà không bị phạt và chọn hai cách sửa. Claude Opus 5.5 làm cả hai.
- **Kiểm thử:** server 372/372 (test mới `anOverdueBookBlocksNewLoansAndShowsItsFineSoFar`), desktop 252 qua và 1 bỏ qua, card 23/23, web typecheck và 38/38, Android 291 (1 lỗi ở `ForgotPasswordViewModelTest` do hết 5 giây chờ khi máy chạy song song bản build server; chạy riêng thì qua).

## 2026-12-16 17:11 · Đưa các bài thuyết trình cũ vào `optimization/archive/`

- **Vấn đề:** slide HTML của nghiên cứu và kịch bản 25 phút nằm cạnh tài liệu đang dùng nên dễ bị nhầm là bài trình bày hiện tại.
- **Thay đổi:** chuyển `presentation.html`, `presentation-script.md`, `slides-outline.md`, `Script-ThuyetTrinh.*` và `build-script-docx.py` vào `optimization/archive/`; sửa các liên kết và hai script đọc chúng. Bài đang dùng là `security/presentation/`. Không đổi nội dung slide hay số liệu.
- **AI:** người dùng yêu cầu, Claude Opus 5.5 thực hiện.
- **Kiểm tra:** `check_deck_proof.py` 956 dòng, 0 lỗi; `build_playbook_html.py --check` khớp; 19 ảnh và video của slide vẫn mở được.

## 2026-12-16 17:16 · Sửa mục 2026-12-16 17:11

- **Sai:** mục đó ghi bài đang dùng là `security/presentation/`. Đó là bài của môn bảo mật, không phải bài tối ưu hiện tại. Bài tối ưu hiện tại chưa tìm thấy trong repo.
- **Thay đổi:** sửa `optimization/README.md` và `optimization/archive/README.md`.
- **AI:** người dùng phát hiện, Claude Opus 5.5 sửa.

## 2026-12-16 17:35 · Bài thuyết trình tối ưu mới: slide và kịch bản

- **Vấn đề:** repo không có bài thuyết trình tối ưu đang dùng. Bài cũ nói về nghiên cứu mã do AI viết, không nói về các kỹ thuật tối ưu của app.
- **Thay đổi:** thêm `optimization/presentation/`: 23 slide chính (khoảng 21 phút), 4 slide dự phòng, kịch bản nói kèm nguồn và 8 câu hỏi đáp. `ky-thuat.tsv` liệt kê 34 kỹ thuật kèm file và trạng thái (6 đo có lợi, 2 đo không khác, 3 đo chi phí, 10 có kiểm thử, 13 chưa đo). `build.py` dừng nếu một file trong bảng không tồn tại.
- **Đo mới, ngày 2026-12-16:**
  - APK release chưa ký tại `09987db`: 13.165.244 byte khi tắt R8 và tắt bỏ tài nguyên thừa, 3.391.014 byte khi bật (−74%).
  - `/api/catalog` trên server demo (73 đầu sách): 20.205 byte không nén, 5.599 byte gzip, 0 byte phần thân khi trả 304.
  - SQLite trên laptop, 100 nghìn sách, 300 truy vấn, 3 lần chạy (`fts_vs_scan.py`): p95 của `LIKE` 32,1–34,4 ms, của FTS4 0,75–0,77 ms. Chỉ so hai cách với nhau, không phải số của điện thoại.
- **AI:** người dùng yêu cầu bài mới bao quát mọi kỹ thuật tối ưu của app. Claude Opus 5.5 rà mã, đo, viết kịch bản và dựng slide.
- **Kiểm tra:** file PowerPoint qua kiểm tra cấu trúc; đã xem từng slide dựng bằng LibreOffice, chưa mở bằng PowerPoint. Chưa tập nói thử.
- **Ghi chú cho báo cáo:** vẫn chưa có số trên máy giá rẻ, với ảnh bìa thật, và cho thao tác chạm để mượn.

## 2026-12-16 22:35 · riseIn: không đọc tiến độ animation trong composition

- **Vấn đề:** `Modifier.riseIn` (`ui/theme/MotionModifiers.kt`) viết `if (progress.value == 1f && !active)`. Vế trái đọc `progress.value` ở composition trước khi xét `!active`, nên trong lúc 8 hàng đầu trượt lên, mỗi khung của animation bắt hàng đó compose lại.
- **Thay đổi:** đổi thứ tự thành `!active && progress.value == 1f`. Khi hàng đang trượt, `progress.value` chỉ còn được đọc trong khối `graphicsLayer {}` (phase vẽ). Thêm `androidTest/.../ui/RiseInRecompositionTest.kt` đếm số lần compose của một hàng khi đồng hồ Compose đi từng khung qua 1 s. Lấy từ commit `0e1f88c0` của nhánh `opt/report-fixes` (2026-12-12), ghép lên main.
- **Đo trước → sau:** số lần compose của một hàng trong 63 khung trượt lên: **21 → 1** (`RiseInRecompositionTest`, emulator `lowend36ui` Android 16, tier FULL, đo ngày 2026-12-12 trên nhánh cũ). Thời gian khung chưa đo lại.
- **AI:** Gemini 4 Neon chỉ ra dòng lỗi; Claude Opus 5.5 kiểm, viết test, sửa và ghép lên main; người dùng duyệt.
- **Kiểm thử:** xem mục cuối của đợt ghép này.
- **Ghi chú cho báo cáo:** lỗi chỉ ảnh hưởng 8 hàng đầu của lần tải đầu, trong khoảng 0,9 s.

## 2026-12-16 22:40 · Ảnh bìa lỗi chỉ bị chặn có thời hạn, có giới hạn số mục

- **Vấn đề:** `failedCovers` (`ui/CatalogScreens.kt`) là một tập tĩnh không giới hạn, sống suốt tiến trình. Mạng rớt 2 giây thì ảnh đó không được tải lại cho tới khi mở lại app, và tập không có trần.
- **Thay đổi:** lớp mới `ui/FailedCovers.kt`: địa chỉ lỗi bị chặn 60 s (đồng hồ đơn điệu `elapsedRealtime`), giữ tối đa 256 địa chỉ, bỏ cái cũ nhất trước, truy cập có `synchronized`. `Cover` dùng `isHeldBack`/`failed`. Lấy từ commit `aa530fff` của nhánh `opt/report-fixes`, ghép lên main (giữ nguyên phần theo redirect của main).
- **Đo trước → sau:** số mục tối đa của tập: không giới hạn → 256 chuỗi URL. Chưa đo thời gian hay RAM: mục tiêu là đúng hành vi và có trần.
- **AI:** Gemini chỉ ra tập không giới hạn; Claude Opus 5.5 viết và ghép lên main; người dùng duyệt.
- **Kiểm thử:** `FailedCoversTest` (3 test: hết hạn, chưa từng lỗi, trần và thứ tự bỏ). Kết quả chạy ở mục cuối của đợt ghép này.
- **Ghi chú cho báo cáo:** 60 s và 256 chọn theo lý lẽ (một phút đủ để mạng trở lại, 256 hơn số bìa một lần cuộn), chưa tinh chỉnh bằng số đo. Cái giá: khi máy chủ ảnh hỏng, mỗi bìa được thử lại tối đa một lần mỗi phút.

## 2026-12-16 22:45 · Xóa cache ảnh bìa khi session kết thúc

- **Vấn đề:** Coil giữ ảnh bìa trong cache RAM và cache đĩa (mặc định 2% dung lượng trống, 10–250 MB, không mã hóa) sau khi thành viên đăng xuất. Màn Lịch sử đọc và Đang mượn hiện bìa, nên cache đĩa để lại dấu vết những sách người đó đã đọc trên máy.
- **Thay đổi:** lớp mới `session/SignedOutCleanup.kt` chạy một việc dọn mỗi khi một session đã đăng nhập kết thúc (thành viên đăng xuất, server thu hồi, hết thời gian chờ, khóa sinh trắc mất hiệu lực), kể cả session thấy đã hết hạn lúc mở app; mở app chưa từng đăng nhập thì không dọn. `ShelfTapApp` gắn nó với `session.state` và xóa `memoryCache` cùng `diskCache` của `SingletonImageLoader` (đĩa trên `Dispatchers.IO`). Lấy từ commit `9043e9ac` của nhánh `opt/report-fixes`, ghép lên main cạnh lịch đồng bộ danh mục offline và tự cập nhật. Cơ sở dữ liệu danh mục offline (dữ liệu công khai) không bị xóa.
- **Đo trước → sau:** cache ảnh sau khi đăng xuất: còn nguyên → rỗng. Chưa đo thời gian xóa; cái giá là phải tải lại bìa ở lần đăng nhập sau.
- **AI:** Claude Opus 5.5 đề xuất trong đợt audit báo cáo, viết và ghép lên main; người dùng duyệt.
- **Kiểm thử:** `SignedOutCleanupTest` (6 test). Kết quả chạy ở mục cuối của đợt ghép này.
- **Ghi chú cho báo cáo:** bìa sách là dữ liệu công khai; điều cần giấu là việc một người đã mở những bìa nào. Tắt lịch sử đọc mà không đăng xuất thì chưa dọn.

## 2026-12-16 23:05 · Benchmark tìm kiếm danh mục trên server, số trước khi có index

- **Vấn đề:** `GET /api/titles?q=` lọc bằng `shelftap_fold(...) like '%q%'` (bỏ dấu, V13) trên bốn trường, cộng `count(*)` và `order by title offset`, trên cả bảng sách. Không có index nào phục vụ bộ lọc hay thứ tự trang, và chưa có số đo phía server.
- **Thay đổi:** `Catalog` tách câu SQL ra `countSql`, `pageSql`, `likePattern` và để `fold` công khai (cùng câu lệnh, không đổi hành vi), để benchmark chạy `EXPLAIN ANALYZE` đúng câu đó. Thêm `server/src/test/java/shelftap/server/SearchCostBenchmark.java` (chỉ chạy khi `SHELFTAP_BENCH=1`): nạp 100.000 sách bằng `generate_series`, mỗi truy vấn 5 lượt khởi động + 30 lượt đo qua `Catalog.search`, ghi kế hoạch thực thi và kích thước index vào `build/search-cost/search.txt`. Dựa trên commit `df78704f` của nhánh `opt/report-fixes`, viết lại cho phần bỏ dấu của main.
- **Đo (trước; trung vị / p95 của 30 lần, ms; PostgreSQL 17 Testcontainers, i5-11400H, Windows 11):** `""` (trang đầu) 41,5 / 65,3; `"a"` (100.000 kết quả sau bỏ dấu) 903 / 999; `"ab"` (0) 1.776 / 1.860; `"nam"` (20.000) 1.741 / 1.889; `"nam cao"` (100) 1.741 / 1.968; một ISBN 1.725 / 1.792; `"khoa học"` (20.000) 1.713 / 1.821; `"tác giả 4242"` (20) 1.702 / 1.872. Kế hoạch: Seq Scan cả bảng, mỗi dòng tính `shelftap_fold` cho bốn trường. Bảng 18 MB, index 8,1 MB (khóa chính, ISBN, `updated_at`).
- **AI:** Claude Opus 5.5 viết benchmark; dữ liệu là sách giả sinh tự động, không phải danh mục thật.
- **Kiểm thử:** `CatalogTest` đạt; benchmark chạy 1 lượt.
- **Ghi chú cho báo cáo:** đo qua `Catalog`, không có HTTP. So với số ngày 2026-12-12 trước khi có bỏ dấu (`ILIKE`, khoảng 200–250 ms), bỏ dấu ở mỗi dòng làm tìm kiếm có từ khóa chậm khoảng 7 lần (khoảng 1,7 s).

## 2026-12-16 23:20 · Index trigram cho tìm kiếm danh mục (V16)

- **Vấn đề:** như mục trước: mọi tìm kiếm có từ khóa đọc cả bảng và bỏ dấu từng dòng (khoảng 1,7 s trên 100.000 sách); trang đầu không có từ khóa phải sắp xếp cả bảng.
- **Thay đổi:** migration `V16__search_index.sql`: bật `pg_trgm` (extension tin cậy từ PostgreSQL 13, Flyway tạo bằng owner), hàm `shelftap_join(text[])` khai báo `IMMUTABLE` bọc `array_to_string`, 4 index GIN `gin_trgm_ops` trên đúng biểu thức tìm: `shelftap_fold(title)`, `shelftap_fold(isbn)`, `shelftap_fold(shelftap_join(authors))`, `shelftap_fold(shelftap_join(subjects))`, và index B-tree `(title, id)` cho thứ tự trang. `Catalog` viết bộ lọc đúng các biểu thức đó (ngữ nghĩa giữ nguyên: OR của bốn trường, bỏ dấu); tìm rỗng thì không có `where`. Từ khóa dưới 3 ký tự không có trigram nào, nên bộ lọc và `order by` viết ở dạng không khớp index (`|| ''`, `array_to_string`), tức chạy như trước. API không đổi. Dựa trên commit `73ca5346` của nhánh `opt/report-fixes` (bản đó là `V8__search_index.sql` trên `title`, chưa có bỏ dấu), viết lại cho main.
- **Đo trước → sau (trung vị / p95 của 30 lần, ms; cùng máy, cùng bộ truy vấn, mỗi bản 1 lượt chạy):**

  | Truy vấn | Kết quả | Trước | Sau |
  |---|---|---|---|
  | `""` (trang đầu) | 100.000 | 41,5 / 65,3 | 7,5 / 8,1 |
  | `"a"` | 100.000 | 903 / 999 | 971 / 1.063 |
  | `"ab"` | 0 | 1.776 / 1.860 | 1.755 / 1.880 |
  | `"nam"` | 20.000 | 1.741 / 1.889 | 252 / 270 |
  | `"nam cao"` | 100 | 1.741 / 1.968 | 3,8 / 4,5 |
  | một ISBN | 1 | 1.725 / 1.792 | 7,1 / 8,2 |
  | `"khoa học"` | 20.000 | 1.713 / 1.821 | 221 / 232 |
  | `"tác giả 4242"` | 20 | 1.702 / 1.872 | 11,3 / 12,9 |

  Kích thước index của bảng `title`: 8,1 MB → 47 MB (bảng 18 MB); riêng `title_order_ix` 12 MB, mỗi index trigram 5,7–9,3 MB.
- **AI:** Claude Opus 5.5 đề xuất (đợt audit báo cáo) và viết lại cho phần bỏ dấu; người dùng duyệt đưa lên main.
- **Kiểm thử:** `CatalogTest` thêm `aShortSearchMatchesLikeALongOneAndKeepsWildcardsLiteral` (6 test đạt, gồm bỏ dấu tiếng Việt và đ/Đ); `AppDbRoleTest` đạt (server chạy bằng role chỉ sửa dòng vẫn tìm được qua index). Toàn bộ `:server:test` ở mục cuối của đợt ghép này.
- **Ghi chú cho báo cáo:** từ khóa 1–2 ký tự vẫn đọc cả bảng (0,9–1,8 s). Từ khóa phổ biến (20.000 kết quả) còn 220–250 ms vì `count(*)` phải kiểm lại từng dòng khớp. Thêm sách thì ghi thêm vào 5 index. Server demo chỉ có khoảng 73 đầu sách nên migration chạy tức thì.

## 2026-12-16 23:35 · Benchmark chi phí bảo mật trên main

- **Vấn đề:** số chi phí của các biện pháp bảo mật (kiểm thu hồi phiên mỗi request, khóa dòng khi nhiều quầy tranh một đầu sách) trong báo cáo đo trên nhánh `opt/report-fixes`; main không có lớp đo nên không lặp lại được.
- **Thay đổi:** thêm `server/src/test/java/shelftap/server/SecurityCostBenchmark.java` (lấy nguyên từ commit `b356edbc`; chỉ chạy khi `SHELFTAP_BENCH=1`). Không sửa mã server.
- **Đo (1 lượt trên mã của main; MockMvc + PostgreSQL 17 Testcontainers; i5-11400H, Windows 11):**
  - `GET /api/me/loans`, 1000 lần: đủ hai bộ lọc trung vị 3,14 ms, bỏ `SessionRevokedFilter` 2,34 ms → bộ lọc thêm khoảng 0,8 ms mỗi request; riêng câu tra cứu 0,36 ms. Bỏ `UserRateLimitFilter`: 2,77 ms.
  - Trả sách cùng đầu sách khi N người đang chờ (có khóa dòng): trung vị mỗi lần gọi 18,8 ms (N = 10) và 25,4 ms (N = 20), so với 5,4 và 8,8 ms khi không có ai chờ.
  - Mượn cùng một tag, N = 10: trung vị 30,7 ms mỗi lần gọi, đúng 1 người thắng mỗi vòng.
- **AI:** Claude Opus 5.5 ghép và chạy; người dùng duyệt.
- **Kiểm thử:** 3 test của benchmark đạt khi bật; khi không bật, Gradle bỏ qua.
- **Ghi chú cho báo cáo:** một lượt, nên chỉ dùng để so các chế độ với nhau. Số 5 lượt ngày 2026-12-12 (bộ lọc +0,57 ms, khóa dòng 1,8–2,7×) đo trên nhánh cũ; muốn so có khóa với không khóa phải sửa tạm `ReservationRepository` như lần đó. Tệp thô lưu ngoài git.

## 2026-12-16 23:55 · Kiểm thử đợt ghép các sửa của báo cáo lên main

- **Vấn đề:** năm thay đổi ở các mục từ 22:35 đến 23:35 được làm ngày 2026-12-12 trên nhánh `opt/report-fixes`, gốc 2026-12-08. Main đã đổi nhiều từ đó (tìm offline, bỏ dấu V13, bảo mật SEC-105..120), nên phải kiểm lại trên mã của main.
- **Thay đổi:** không sửa mã; chỉ ghi kết quả kiểm thử.
- **Đo trước → sau:** `RiseInRecompositionTest` trên emulator `lowend36ui` (Android 16), chạy trên mã của main: bỏ sửa `riseIn` thì test đỏ với "composed 21 times while it rose", có sửa thì xanh. Vậy **21 → 1** đúng trên main.
- **AI:** Claude Opus 5.5 chạy; người dùng duyệt đưa lên main.
- **Kiểm thử:** `./gradlew test`: card 23, server 377 (4 benchmark bỏ qua khi không bật `SHELFTAP_BENCH`), desktop 252 (1 bỏ qua), không lỗi. Android `assembleDebug testDebugUnitTest`: 300 test đạt, `compileDebugAndroidTestKotlin` đạt. Lần chạy đầu, `ForgotPasswordViewModelTest` quá thời gian chờ 5 s khi máy đang chạy song song test server, chạy lại thì đạt (test có sẵn của main, không liên quan đợt này).
- **Ghi chú cho báo cáo:** các số "sau" của `riseIn`, `failedCovers`, cache ảnh, index tìm kiếm và chi phí bảo mật trong báo cáo nay khớp với mã trên main.

## 2026-12-22 15:42 · Xóa bài thuyết trình tối ưu cũ, dùng bộ trong `bao-cao/`

- **Vấn đề:** sau khi gộp nhánh `demo` có hai bài thuyết trình tối ưu: 27 slide trong `presentation/` và 40 slide trong `bao-cao/`.
- **Thay đổi:** xóa slide, kịch bản, `build.py` và `ky-thuat.tsv` trong `optimization/presentation/` (còn trong lịch sử git, commit 1d9df6f). Giữ `fts_vs_scan.py` ở chỗ cũ vì báo cáo và `demo-shelftap.ps1` dùng đường dẫn này. Sửa liên kết trong `README.md` và `archive/README.md`.
- **Đo trước → sau:** không áp dụng: chỉ xóa tài liệu.
- **AI:** Claude Code (Opus 5.6), theo yêu cầu của người dùng.
- **Kiểm thử:** không còn liên kết nào trỏ tới file đã xóa, ngoài các mục nhật ký cũ.

## 2026-12-22 16:05 · Đưa script demo cũ vào `archive/demo/`

- **Vấn đề:** nhóm không dùng script `demo-shelftap.ps1` để demo nữa, sẽ làm demo khác bám theo slide.
- **Thay đổi:** chuyển `demo-shelftap.ps1`, `demo.env.example` và `HUONG-DAN-CHAY-DEMO.md` vào `optimization/archive/demo/`. Script cần nằm ở thư mục gốc repo nên không chạy được từ chỗ mới; muốn chạy lại thì lấy commit 1d9df6f. Giữ nguyên code đo trong `android/` và `fts_vs_scan.py` vì báo cáo dùng số từ đó. Sửa `README.md`, `archive/README.md` và chú thích trong `.gitignore`.
- **Đo trước → sau:** không áp dụng: chỉ chuyển file.
- **AI:** Claude Code (Opus 5.6), theo yêu cầu của người dùng.
- **Kiểm thử:** không còn file nào ngoài `archive/` và nhật ký trỏ tới script.

## 2026-12-23 11:55 · Thêm 12 demo chạy trên cửa sổ lệnh cho bài thuyết trình

- **Vấn đề:** demo cũ đã chuyển vào `archive/`, bài thuyết trình chưa có demo nào bám theo 12 kỹ thuật trong slide và cho thấy bên trong hệ thống làm gì.
- **Thay đổi:** thêm `optimization/demo/`: `lab.py` để chạy, `labkit.py` dùng chung, `demos/` gồm A1–A3, B1–B2, C1, D1–D3, E1–E3, một app Android riêng trong `android/`, và `evidence/` là bản ghi đầy đủ của từng demo. Demo không dùng mã hay dữ liệu của ShelfTap. Không sửa mã của app và server.
- **Đo trước → sau:** lấy từ `evidence/`, máy ảo Android 14 và máy tính i7-11800H, Linux:
  - A2: 50 khung hình cuộn, hàm @Composable chạy lại 50 → 0 lần.
  - B1: ảnh 4288 × 2848, mỗi Bitmap 48.848.896 → 3.053.056 byte. B2: sau 300 lần thêm, 300 → 32 mục.
  - C1: .dex 23.721.916 → 1.721.108 byte. Baseline Profile: 12 lần mở mỗi trạng thái, trung vị 354 và 365 ms, nằm trong độ dao động nên chưa kết luận được là nhanh hơn.
  - D1: SQLite, 100.000 sản phẩm, trung vị LIKE → FTS4: "áo đen" 19,869 → 4,827 ms, từ hiếm 8,867 → 0,073 ms.
  - D2: gõ 7 phím, 7 → 1 truy vấn. D3: 33.475 byte khi gửi đủ, 4.229 khi nén, 190 khi trả 304.
  - E2: 4 request cùng gặp 401, 4 → 1 lần refresh, 0/4 → 4/4 thành công. E3: tồn kho -1 và 2 đơn → 0 và 1 đơn.
- **AI:** Claude Code (Opus 5.6 và Opus 5.5; Opus 5.5 viết B1, B2, D2, E1, E2), theo yêu cầu của người dùng.
- **Kiểm thử:** gỡ app khỏi máy ảo rồi chạy `python3 lab.py all --save`: 12/12 demo đạt. Bản `--short` của cả 12 demo cũng thoát với mã 0.
- **Ghi chú cho báo cáo:** chưa thử trên Windows và điện thoại thật. Thời gian là của máy ảo hoặc máy tính, không so trực tiếp với số đo của ShelfTap. Keystore trên máy ảo chỉ ở mức phần mềm. Các chỗ demo khác với slide được liệt kê trong `optimization/demo/README.md`.

## 2026-12-24 16:46 · Demo B2: giới hạn cache tính theo máy thay cho số 8 MB

- **Vấn đề:** demo B2 đặt giới hạn cache là `8 * 1024 * 1024`, một số chọn tay, không giải thích được khi bị hỏi.
- **Thay đổi:** `BoundedCache.kt` tính giới hạn theo công thức của Android Developers (`topic/performance/memory/bitmaps`): số nhỏ hơn giữa 2 × rộng × cao cửa sổ × 4 byte và 20% `memoryClass` (12% khi `isLowRamDevice`), rồi ghi log các số đầu vào. `b2.py` in từng bước tính và thêm một kiểm tra tính lại bằng Python. `README.md` của demo sửa hàng B2 và thêm câu trả lời về con số này. Không sửa mã của app và server.
- **Đo trước → sau:** máy ảo Android 14, cửa sổ 720 × 1280, `memoryClass` 192: min(7.372.800, 40.265.318), nên giới hạn 8.388.608 → 7.372.800 byte. Sau 300 lần thêm, cache giữ 32 → 28 mục, mỗi mục 262.144 byte.
- **AI:** Claude Code (Opus 5.6), theo yêu cầu của người dùng.
- **Kiểm thử:** `python3 lab.py b2 --save` và `python3 lab.py b2 --short`: 7/7 kiểm tra đạt, mã thoát 0.
- **Ghi chú cho báo cáo:** 30 MB ở slide 18 chỉ là ví dụ. Demo chưa làm hệ số theo trạng thái app của công thức gốc. Nhánh cho Android 10 (chưa có `currentWindowMetrics`) chưa chạy thử.
