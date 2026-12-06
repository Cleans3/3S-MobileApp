# Nhật ký: opt/report-ui-security

- **Tách từ:** opt/ui-ux tại f426080
- **Mục đích:** gom phần tối ưu giao diện và bảo mật vào một nhánh, cùng các sửa lỗi và tài liệu đi kèm
- **Môn:** optimization

## 2026-12-02 13:30 · Bỏ lời prompt khỏi nhật ký trong lịch sử nhánh; gộp origin/main

- **Vấn đề:** nhật ký các nhánh còn chép lời yêu cầu của người dùng (nguyên văn hoặc viết lại) trong trường Prompt của các commit cũ.
- **Thay đổi:**
  - Viết lại 46 commit chưa có trên remote nào của nhánh (`git filter-branch --index-filter`, chỉ đụng `optimization/log/*.md`): mọi trường "Prompt …: <nội dung>" thành "Prompt: yêu cầu của người dùng.", giữ phần AI quyết định gì và con người duyệt gì; bỏ một chỗ trích nguyên văn. 42 dòng đổi trong `claude-strange-herschel-81f9b0.md`, `opt-ui-ux.md`, `opt-report-ui-security.md`. Bản cũ giữ ở `refs/original-prompt-redact/`.
  - Các commit đã có trên origin/main không viết lại (đã đẩy lên GitHub), nên lịch sử ở đó vẫn còn lời cũ.
  - Gộp origin/main (`e7d83cf`: desktop JavaFX, C4 admin-response, tìm thành viên, checkpoint 1). Gỡ xung đột: `SecurityConfig` và `MemberController` lấy route của cả hai bên; `MemberService` nhận cả `CardRepository` và `SessionService`; `API.md` có cả `SessionItem` và `MemberSummary`/`MemberDetail`/`MemberCard`; `server/README.md` bỏ C4 khỏi danh sách chưa có route, giữ câu rate limit của nhánh này; `optimization/ui-ux/tools/README.md` giữ cả hai tài liệu; `opt-ui-ux.md` xếp hai mục 2026-11-28 của main trước các mục 2026-12-01 và rút trường Prompt của chúng như trên.
- **Đo trước → sau:** chưa đo: chỉ sửa nhật ký và gộp nhánh.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng. Người dùng chọn chỉ viết lại commit chưa đẩy.
- **Kiểm thử:** quét lại mọi blob nhật ký trong các commit chưa đẩy: 0 dòng còn trường Prompt khác "yêu cầu của người dùng"; `gradlew :server:compileJava :server:compileTestJava :desktop:compileJava`; `:server:test --tests '*UnitTest'`, `:desktop:test`, `:card:test` qua. Test server dùng Testcontainers chưa chạy (Docker không chạy trên máy lúc này).
- **Ghi chú cho báo cáo:** phần tài khoản nhân viên mới của main trong `API.md` còn ghi "Decree 13/2023"; căn cứ hiện hành là Luật 91/2025 và Nghị định 356/2025.

## 2026-12-02 17:15 · Sửa lỗi điều hướng từ Cài đặt sang Lịch sử đọc không quay lại được

- **Vấn đề:** từ màn Tài khoản / Cài đặt (`AccountScreen`) bấm "Lịch sử đọc" rồi chọn lại "Tài khoản" (qua menu ☰ hoặc dòng quản lý ở cuối `HistoryScreen`) không quay lại được trang Cài đặt mà luôn ở lại màn "Lịch sử đọc". Nguyên nhân: `"history"` là mục top-level trong `memberMenu` nhưng `AccountScreen` mở nó bằng `nav.navigate("history")` (đẩy chồng lên `"account"`), khiến `nav.goTo("account")` lưu rồi khôi phục lại chính stack `[account, history]`.
- **Thay đổi:** `android/app/src/main/kotlin/shelftap/android/ui/AppRoot.kt`:
  - `AccountScreen`: đổi `onHistory = { nav.navigate("history") }` thành `onHistory = { nav.goTo("history") }`.
  - `NavHostController.goTo(route)`: gọi `if (popBackStack(route, inclusive = false)) return` trước khi `navigate` có `saveState`/`restoreState`, để khi tab đích đang nằm dưới màn con thì quay về đúng gốc tab đó thay vì lưu cả màn con lên trên.
- **Đo trước → sau:** chưa đo hiệu năng: đây là bản sửa lỗi điều hướng, không đổi đường dẫn vẽ khung hình.
- **AI:** Antigravity (Gemini 4 Neon High). Prompt: yêu cầu của người dùng. AI phân tích stack `NavHost` và đề xuất sửa hai chỗ trong `AppRoot.kt`; người dùng duyệt.
- **Kiểm thử:** `cd android && ./gradlew testDebugUnitTest assembleDebug` qua (`BUILD SUCCESSFUL`).
- **Ghi chú cho báo cáo:** không ảnh hưởng số đo giao diện hay cơ chế bảo mật (`FLAG_SECURE` giữ nguyên trong mã nguồn; bản APK tắt `FLAG_SECURE` chỉ dựng tạm ngoài git để trình chiếu qua Microsoft Teams).

## 2026-12-06 15:55 · Giữ trạng thái tab khi chuyển về Danh mục

- **Vấn đề:** bản sửa ngày 2026-12-02 17:15 thêm `popBackStack(route, inclusive = false)` vào đầu `goTo`. `CATALOG` là start destination nên luôn nằm dưới cùng back stack: đang ở tab khác (Đang mượn, Tài khoản có màn Đổi mật khẩu…) mà chọn Danh mục thì tab đó bị gỡ ra không qua `saveState`, quay lại thì mất vị trí cuộn và màn con.
- **Thay đổi:** `android/app/src/main/kotlin/shelftap/android/ui/AppRoot.kt`, hàm `NavHostController.goTo`:
  - đang ở đúng route đích thì không làm gì;
  - chỉ `popBackStack` về route đích khi route đó không phải start destination (chọn lại tab đang mở có màn con thì về gốc tab);
  - còn lại `navigate` với `popUpTo(start) { saveState = true }`, `launchSingleTop`, `restoreState` như trước 2026-12-02.
  - Giữ `onHistory = { nav.goTo("history") }` của bản sửa trước.
- **Đo trước → sau:** chưa đo hiệu năng: bản sửa điều hướng, không đổi đường vẽ khung hình. Chưa thử trên emulator (cần server dev, Docker đang tắt).
- **AI:** Claude Code soạn đặc tả lỗi; mã hàm `goTo` do Antigravity (Gemini 4 Neon High) viết, Claude Code đọc lại và áp vào. Prompt: yêu cầu của người dùng.
- **Kiểm thử:** `cd android && ./gradlew testDebugUnitTest assembleDebug` qua (`BUILD SUCCESSFUL`). Chưa có test tự động cho điều hướng.

## 2026-12-06 16:20 · Thêm threat model bảo mật

- **Thay đổi:** thêm `security/threat-model.md` (bản nháp 1, 2026-11-28): tài sản, kẻ tấn công, 36 mối đe doạ kèm trạng thái và việc cần sửa tiếp. `security/README.md` thêm một dòng trỏ tới tệp này.
- **Đo trước → sau:** không áp dụng, chỉ tài liệu.
- **AI:** Claude Code. Tệp do một phiên trước soạn và để lại chưa commit; phiên này kiểm (không có tên thành viên, không có bí mật) rồi commit nguyên văn. Prompt: yêu cầu của người dùng.
- **Kiểm thử:** không áp dụng (chỉ tài liệu).

## 2026-12-06 16:21 · Thêm tài liệu demo của study

- **Thay đổi:** thêm `optimization/study/demo/CODE-MAP.md` (bản đồ mã để demo) và `optimization/study/demo/SECURITY-DEMO.md` (kịch bản demo bảo mật), soạn ngày 2026-11-28.
- **Đo trước → sau:** không áp dụng, chỉ tài liệu.
- **AI:** Claude Code. Tệp do một phiên trước soạn và để lại chưa commit; phiên này kiểm (không có tên thành viên, không có bí mật) rồi commit nguyên văn. Prompt: yêu cầu của người dùng.
- **Kiểm thử:** không áp dụng (chỉ tài liệu).

## 2026-12-06 16:22 · Thêm nguồn deck ShelfTap NFC

- **Thay đổi:** thêm `smart-card/deck/slides.js` và `cfg.json`, nguồn dựng deck giới thiệu ShelfTap NFC bằng skill `retro-it-slides` (`build.py` + `embed_fonts.py`). Bản dựng `deck-offline.html` và ảnh `grid.png` để ngoài git như các deck khác.
- **Đo trước → sau:** không áp dụng, chỉ nguồn slide.
- **AI:** Claude Code. Tệp do một phiên trước soạn và để lại chưa commit; phiên này kiểm (không có tên thành viên, không có bí mật) rồi commit nguyên văn. Prompt: yêu cầu của người dùng.
- **Kiểm thử:** không dựng lại deck trong phiên này.
