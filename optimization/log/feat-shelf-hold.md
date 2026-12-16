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

## 2026-12-16 15:37 · Đổi lượt giữ khi người khác lấy đúng bản đang giữ từ kệ

- **Vấn đề:** bản được giữ từ kệ vẫn nằm trên kệ mở cho tới khi thủ thư lấy xuống. Nếu một thành viên khác đến tận nơi và chạm tag đúng bản đó, server từ chối (`RESERVED_BY_OTHER`) dù đầu sách còn bản trống khác. Yêu cầu của người dùng, chuyển từ một phiên phụ.
- **Thay đổi:** `SPEC.md` §6.3 (luật đổi lượt giữ), `server/API.md` (`RESERVED_BY_OTHER`, `POST /api/loans`, `POST /api/desk/loans`, đoạn "Reservations follow the copies"). `ReservationService.swapShelfHold`: đọc trước lượt giữ (không khóa), nếu là lượt giữ từ kệ của người khác thì khóa các bản trống rồi đọc lại, khóa lượt giữ, chuyển `held_copy_id` sang bản trống đầu tiên và giữ nguyên `ready_at` (hạn 48 giờ không đổi), ghi audit `RESERVE_SWAP`. `LoanService.checkout` gọi nó trước khi xét `RESERVED_BY_OTHER`, nên áp dụng cho cả mượn tự phục vụ lẫn mượn ở quầy. Thứ tự khóa giữ nguyên: thành viên, bản sách, lượt giữ. Lượt giữ kiểu xếp hàng không bao giờ bị đổi; không còn bản trống thì vẫn từ chối như cũ.
- **Đo trước → sau:** chưa đo: thay đổi luật nghiệp vụ.
- **AI:** Claude Code (Opus 5.5). Luật do người dùng đặt (qua phiên phụ); AI viết hợp đồng, code và 5 test mới trong `ShelfHoldTest.java`: đổi thành công (hạn không đổi, người giữ nhận được bản mới), hết bản trống thì từ chối, lượt giữ xếp hàng không đổi, mượn ở quầy cũng đổi, hai người cùng tranh bản trống cuối thì chỉ một người được.
- **Kiểm thử:** `gradlew :server:compileTestJava` qua. Chưa chạy `:server:test` (cần Docker Desktop).
- **Ghi chú cho báo cáo:** danh sách kệ giữ chỗ tự hiện mã vạch mới, nên thủ thư đi lấy đúng bản; app thành viên không cần đổi.

## 2026-12-16 15:45 · Sửa mục 2026-12-16 15:35: migration là V15, không phải V10

- **Vấn đề:** mục 15:35 ghi migration `V10__shelf_hold.sql`, nhưng số 10 đã có migration Java `V10__encrypt_cccd` và repo đã tới `V14`; Flyway từ chối khởi động ("Found more than one migration with version 10"), 323/371 test server fail vì không dựng được context.
- **Thay đổi:** đổi tên thành `V15__shelf_hold.sql` (nội dung không đổi). Sửa hai test trong `ShelfHoldTest.java`: số bản còn trên kệ sau khi đổi lượt giữ là 1 (3 bản: 1 cho mượn, 1 đang giữ), và đăng nhập lại sau khi tua đồng hồ 47 giờ (access token chỉ sống 15 phút).
- **Đo trước → sau:** chưa đo.
- **AI:** Claude Code (Opus 5.5) đọc sai danh sách migration (sắp theo chữ, V10–V14 đứng trước V1) khi chọn số; tự phát hiện khi chạy test.
- **Kiểm thử:** `gradlew :server:test` lượt đầu sau khi đổi tên: 371 test, 2 fail (hai test trên). Sau khi sửa: `:server:test --tests ShelfHoldTest` 15/15 qua, `:desktop:test` 251 qua (1 bỏ qua).
- **Ghi chú cho báo cáo:** không có.
