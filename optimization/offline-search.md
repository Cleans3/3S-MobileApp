# Tìm sách khi không có mạng

Ngày: 2026-12-15. Mục tiêu của môn: tìm offline trong 100k sách dưới 50 ms (`CLAUDE.md`). Ý tưởng ban đầu: `backend-catalog-api-note.md`.

## Cách làm

- **Server:** `GET /api/catalog` (hợp đồng ở `server/API.md`, mục "Catalog snapshot"). Trả danh mục theo khối tối đa 5000 cuốn, xếp theo id, kèm `next` để lấy khối sau. `ETag` là phiên bản danh mục, tính từ số đầu sách và `updated_at` lớn nhất (migration `V8__catalog_version.sql`, có trigger). Server trả 304 không kèm thân khi app đã có bản mới nhất, và nén gzip khi app nhận. Bản sao không có số bản còn, vì số này đổi liên tục. Endpoint công khai như `GET /api/titles`.
- **App, kho trên máy:** `android/.../catalog/OfflineCatalog.kt`. Một file SQLite gồm bảng `book` và một bảng FTS4 contentless (`prefix="2,3"`) trên chữ đã chuẩn hóa. Android có FTS4 nhưng không có FTS5. `Fold` là quy tắc chuẩn hóa chung cho sách và cho chữ người dùng gõ: bỏ dấu, `đ` thành `d`, chữ thường, chỉ giữ a-z và 0-9. Mỗi từ khớp theo đầu từ và mọi từ phải khớp. Sách có đủ các từ trong tên đứng trước. ISBN gõ có gạch vẫn tìm được.
- **Đồng bộ:** `CatalogSync` và `CatalogSyncWorker` (WorkManager).
  - Mỗi lần mở app có một lượt kiểm tra trên mọi mạng. Lượt này chỉ tốn một 304 khi danh mục không đổi.
  - Mỗi ngày có một lượt trên mạng không tính phí, khi pin không yếu.
  - Dữ liệu được ghi vào bảng tạm, rồi đổi tên trong một transaction. Nhờ vậy lúc nào app cũng tìm trên một danh mục trọn vẹn.
  - Nếu danh mục đổi giữa chừng (phiên bản của một khối khác khối đầu), app tải lại từ đầu.
- **Giao diện:**
  - Khi không kết nối được máy chủ, Danh mục lấy kết quả từ bản trên máy. Màn hình ghi rõ "Không có mạng: kết quả từ danh mục đã lưu trên máy", và trạng thái từng sách là "Chưa rõ còn bản".
  - Màn "Không kết nối được thư viện" có nút "Tìm sách khi không có mạng", mở Danh mục ở chế độ khách.

## Đo

| | |
|---|---|
| Thiết bị | Emulator `test34`: Android 14, x86_64, 2 GB RAM, chạy trên máy tính. **Không phải máy giá rẻ.** |
| Bản | debug, `connectedDebugAndroidTest` |
| Bài đo | `OfflineSearchBenchmark`: 100.000 đầu sách tiếng Việt tạo ngẫu nhiên (seed 42), nạp theo khối 5000 như khi đồng bộ |
| Truy vấn | 300 truy vấn được đo, chạy sau 30 truy vấn khởi động: 40% hai từ đầu của tên sách đang gõ dở, 20% một từ trọn, 15% hai chữ cái, 15% họ và tên tác giả, 10% 6 đến 9 số đầu của ISBN |
| Số lần chạy | 1 |

| Chỉ số | Kết quả |
|---|---|
| p50 | 3,88 ms |
| **p95** | **5,02 ms** (mục tiêu < 50 ms) |
| max | 8,24 ms |
| Trung bình | 3,78 ms |
| Truy vấn không có kết quả | 0 / 300 |
| Nạp 100k sách | 33,9 s |
| Dung lượng file DB | 26,0 MB |

Chạy lại: `cd android && ./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=shelftap.android.catalog.OfflineSearchBenchmark`, rồi `adb logcat -d -s OfflineSearchBench:I`. Bài đo sẽ báo lỗi nếu p95 từ 50 ms trở lên.

## Giới hạn, việc còn lại

- Chưa đo trên máy giá rẻ thật. Emulator x86 trên máy tính nhanh hơn. Số trên chỉ cho biết cách làm đủ nhanh với cỡ dữ liệu này, chưa phải kết quả cuối cho báo cáo.
- Nạp 100k sách mất 34 s trên bản debug. Việc này chạy nền nên không chặn giao diện, nhưng chưa đo trên bản `measure`.
- Chưa đo dung lượng tải nén của 100k sách. Lượt kiểm tra lúc mở app chạy cả trên mạng di động, nên lần tải đầu có thể dùng dữ liệu di động.
- Cách xếp hạng còn đơn giản: mỗi truy vấn dừng ở 50 kết quả theo thứ tự chỉ mục, sau đó mới sắp xếp. Nếu truy vấn một từ quá rộng cần xếp tốt hơn, có thể nâng cấp bằng `matchinfo`.
- Mở trang chi tiết của một cuốn sách vẫn cần mạng.
- Thiết kế riêng `ui-ux-mockup/MidOfflineSearch.dc.html` chưa được làm theo. App dùng lại màn Danh mục.
- Chưa có `since` (chỉ tải phần đổi). Mỗi khi danh mục đổi, app tải lại toàn bộ. Nên thêm khi có chức năng sửa danh mục.
