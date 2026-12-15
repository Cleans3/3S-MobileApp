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
