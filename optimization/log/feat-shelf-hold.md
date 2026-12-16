# Nhật ký: feat/shelf-hold

- **Tách từ:** origin/main tại 9b0c8a11
- **Mục đích:** cho thành viên giữ sách đang trên kệ để đến lấy (luật chừa bản), thay luật "còn bản trên kệ thì không đặt trước"
- **Môn:** security

## 2026-12-16 15:35 · Giữ sách từ kệ: còn từ 2 bản thì giữ 1 bản 48 giờ, luôn chừa 1 bản

- **Vấn đề:** từ commit `51c73121`, đầu sách còn bản trên kệ thì không đặt trước được (`409 COPY_AVAILABLE`), nên với dữ liệu demo (67/73 đầu sách còn bản trên kệ) thành viên gần như không giữ được sách online. Người dùng hỏi vì sao nút đặt trước bị tắt, rồi chọn luật chừa bản.
- **Thay đổi:**
  - Hợp đồng trước: `SPEC.md` §5, §6.1, §6.3 mới, §9 (quyết định 2026-12-16); `server/API.md` (luật `POST /api/reservations` theo số bản trên kệ, mã lỗi mới `HOLD_LIMIT_REACHED`, `Reservation.fromShelf`/`holdUntil`, `HoldRow.fromShelf`, cấu hình `shelftap.loan.*`).
  - Server: migration `V10__shelf_hold.sql` (cột `reservation.from_shelf`, chỉ mục duy nhất chỉ còn cho lượt xếp hàng); `ReservationService.reserve` khóa các bản trống rồi đọc lại (0 bản: xếp hàng; 1 bản: `COPY_AVAILABLE`; từ 2 bản: giữ ngay, `READY`, cần đã xác minh danh tính, tối đa 5 lượt giữ mỗi người và 2 bản mỗi đầu sách); `expireHolds` dùng hạn 48 giờ cho lượt giữ từ kệ, 3 ngày cho lượt xếp hàng; lượt giữ từ kệ không chặn người khác gia hạn; bản đang giữ bị rút khỏi kho thì lượt giữ thành lượt xếp hàng. `LoanViews` trả `fromShelf` và `holdUntil`.
  - Android: nút trên trang sách theo số bản trên kệ ("Đặt trước" / "Còn 1 bản trên kệ · mượn ngay" / "Giữ để đến lấy" / "Giữ thêm 1 bản" / "Đã giữ · lấy trước …"), báo hạn lấy sau khi giữ và hỏi lại số bản; màn Đặt trước hiện hạn nhận; chuỗi tiếng Việt và tiếng Anh.
  - Desktop và web của thủ thư: kệ giữ chỗ ghi "lấy từ kệ" cho lượt giữ từ kệ và hiện giờ hết hạn.
  - `security/README.md`: dòng Reservations ghi giới hạn chống giữ sách hàng loạt.
- **Đo trước → sau:** chưa đo: thay đổi luật nghiệp vụ, không phải tối ưu hiệu năng. Dữ liệu demo trên VPS lúc 16/12: 5/73 đầu sách đặt trước được trước thay đổi; sau thay đổi 67 đầu sách còn từ 2 bản sẽ giữ được.
- **AI:** Claude Code (Opus 5.5) đề xuất hai cách (chia kệ/kho hoặc chừa bản) và khuyên chừa bản; người dùng chọn chừa bản, hạn lấy 48 giờ, tối đa 5 cuốn khác nhau và 2 bản cùng một đầu sách. AI viết hợp đồng, code và test.
- **Kiểm thử:** `cd android && gradlew assembleDebug testDebugUnitTest`: 287 test qua (3 test mới ở `ShelfHoldTest.kt`). `gradlew :server:compileTestJava :desktop:compileTestJava` qua. Chưa chạy: `:server:test` (cần Docker; máy chưa bật Docker Desktop) gồm 10 test mới ở `ShelfHoldTest.java`; `:desktop:test` (tiến trình test JVM bị sandbox của phiên chặn kết nối loopback); web `typecheck`/`test` (chưa cài `node_modules`).
- **Ghi chú cho báo cáo:** lượt giữ từ kệ bắt thủ thư đi lấy sách từ kệ mở sang kệ giữ chỗ; chưa có thu phí giữ chỗ hay khóa quyền giữ khi bỏ lỡ nhiều lần. App chỉ biết các lượt giữ làm trên trang đang mở; mở lại trang thì nút trở về "Giữ để đến lấy" và server quyết định giới hạn.
