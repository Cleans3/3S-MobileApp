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
