# Nhật ký: demo

- **Tách từ:** main tại 62c49874 (commit dùng để đo cho Chương 3 báo cáo tối ưu)
- **Mục đích:** script demo và đo lại các phép đo Chương 3 trên emulator, cùng code đo đi kèm, để người khác clone về chạy lại được
- **Môn:** optimization

## 2026-12-19 22:15 · Script demo-shelftap.ps1, code đo Chương 3 và cấu hình máy demo.env

- **Vấn đề:** script demo và code đo Chương 3 chỉ có trên một máy; script ghi cứng địa chỉ server demo, thư mục APK và tên AVD của máy đó.
- **Thay đổi:**
  - `demo-shelftap.ps1`: menu demo giao diện, bảo mật, race test, chi phí bảo mật, và phần đo lại Chương 3 (`-Part ch3 -Measure <mã>`, `-Part ch3all` chạy hết theo thứ tự, `-LiveLog`). Chỉ chạy trên `emulator-*`, không bao giờ cài lên điện thoại thật. Code đo lấy từ commit `-Ref` (mặc định 62c49874) trong worktree tạm, server của commit đó chạy trên database riêng `shelftap_ch3`. Đo xong tự bật lại server dev và cài lại app bản demo (`-Part restore` làm việc này bằng tay). Chạy bằng Windows PowerShell 5.1 thì tự mở lại bằng PowerShell 7.
  - Giá trị riêng của máy chuyển ra `demo.env` (không commit, thêm vào `.gitignore`); mẫu ở `demo.env.example`: `SHELFTAP_DEMO_API_BASE`, `SHELFTAP_DEMO_APK_DIR`, `SHELFTAP_DEMO_AVD`, `SHELFTAP_DEMO_CH3_AVD`, `SHELFTAP_DEMO_OUT_DIR` và các thư mục video dự phòng. Thiếu địa chỉ server demo thì mục ETag ghi "BỎ QUA".
  - Code đo: `ReportMeasureTest.kt` (B1 giải mã ảnh, D2 debounce tìm kiếm), ảnh thử `onitsuka-4288.jpg` kèm `NOTICE.md` (CC BY-SA 3.0, Wikimedia Commons), `ShelfTapStartup.kt` (thời gian khởi động có và không có Baseline Profile), `src/measure/AndroidManifest.xml` (bản measure profileable cho Macrobenchmark).
- **Đo trước → sau:** chưa đo lại: commit này thêm công cụ đo, không đổi code app. Lượt chạy đủ 14 mục ngày 19/12 trên emulator `lowend36`: 12/16 dòng khớp, cùng xu hướng hoặc đạt mục tiêu; 2 dòng cần xem lại (PSS sau 200 lần vuốt, Baseline Profile trên emulator); 2 dòng chỉ ghi số để xem (race, cuộn danh mục).
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng.
- **Kiểm thử:** script không lỗi cú pháp trên PowerShell 7 và 5.1; mục ETag chạy với `demo.env` (KHỚP: 20.205 → 5.599 byte, 304 có thân 0 byte) và không có `demo.env` (BỎ QUA đúng như dự kiến).

## 2026-12-19 23:00 · Mặc định bỏ FLAG_SECURE ở mọi bản app script cài lên emulator

- **Vấn đề:** khi chia sẻ màn hình qua Teams, app bị đen trong các phần đo Chương 3, vì các bản `measure` và debug build từ commit đo vẫn giữ `FLAG_SECURE` như bản phát hành; demo giao diện cũng chỉ dùng bản bỏ cờ khi có `-StreamSafe`.
- **Thay đổi:** `demo-shelftap.ps1`:
  - Hàm `Remove-SecureFlagInTree`: trong worktree tạm, trước khi build bản debug hoặc `measure`, chuyển dòng `window.setFlags(... FLAG_SECURE ...)` thành chú thích và đổi `SecureFlagPolicy.SecureOn` thành `Inherit` ở các dialog và bottom sheet. Repo chính và bản phát hành không bị sửa. Bản release đo kích thước APK (C1) không bị đụng tới.
  - `-Part ui` mặc định cài bản demo bỏ cờ (`demo-stream.apk`), không còn cần `-StreamSafe`.
  - Cờ mới `-KeepSecureFlag` giữ `FLAG_SECURE` như bản phát hành. Đầu phần đo Chương 3 in ra bản đang đo có bỏ cờ hay không.
- **Đo trước → sau:** chưa đo lại: `FLAG_SECURE` chỉ chặn chụp và ghi màn hình, không đổi đường vẽ khung hình của app.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng.
- **Kiểm thử:** chạy hàm trên mã của commit 62c49874: đổi 7 file (cửa sổ chính và 7 chỗ dialog/bottom sheet), chạy lần hai không đổi thêm; `:app:compileDebugKotlin` của mã đã sửa thành công; script không lỗi cú pháp trên PowerShell 7 và 5.1.

## 2026-12-19 23:30 · Thêm báo cáo Word, slide và hướng dẫn chạy script demo

- **Vấn đề:** người clone nhánh demo không có báo cáo và slide để đối chiếu số đo, cũng không có hướng dẫn chạy script.
- **Thay đổi:** thư mục mới `optimization/bao-cao/`:
  - `BaoCao-ToiUu-GiaoDien-BoNho-BaoMat.docx`: bản báo cáo ngày 18/12. Theo lựa chọn của người dùng, bìa đã bỏ mã sinh viên của 4 thành viên, giữ họ tên nhóm và giảng viên; phần còn lại giữ nguyên.
  - `SlideThuyetTrinh-ToiUu.pptx`: slide thuyết trình ngày 18/12, giữ nguyên.
  - `HUONG-DAN-CHAY-DEMO.md`: yêu cầu máy, cấu hình `demo.env`, các phần demo, bảng mã đo Chương 3, lưu ý khi chia sẻ màn hình và các lỗi hay gặp.
- **Đo trước → sau:** không áp dụng: chỉ thêm tài liệu.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng.
- **Kiểm thử:** mở bản Word đã sửa bằng Word: 73 trang, bìa hiển thị đúng, không còn mã sinh viên.

## 2026-12-21 14:20 · Xem trực tiếp khi demo tối ưu giao diện: trang theo dõi, biểu đồ khung hình, Layout Inspector

- **Vấn đề:** khi demo tối ưu giao diện, người xem chỉ thấy app chạy, không thấy con số khung hình hay bộ nhớ thay đổi theo thao tác.
- **Thay đổi:** `demo-shelftap.ps1`, bốn phần mới (có trong menu: `[L]`, `[B]`, `[O]`, `[I]`):
  - `-Part live`: trang `http://localhost:8130` cập nhật mỗi giây từ `dumpsys gfxinfo` và `dumpsys meminfo`: số khung hình/giây, tỷ lệ khung trễ, p50/p90/p95/p99 thời gian khung, PSS theo thời gian; nút đặt lại bộ đếm (`dumpsys gfxinfo reset`) và bảng số.
  - `-Part bars` / `-Part overdraw`: bật hoặc tắt cột thời gian khung hình (`debug.hwui.profile=visual_bars`) và tô màu vẽ chồng (`debug.hwui.overdraw=show`), rồi mở lại app.
  - `-Part inspector`: build bản debug từ HEAD (hoặc `-Ref`) trong worktree tạm, bỏ `FLAG_SECURE`, cho bản debug tin chứng chỉ server dev, cài lên emulator, bật server dev và mở Android Studio để dùng Layout Inspector (đếm recomposition) và Profiler.
  - `optimization/bao-cao/HUONG-DAN-CHAY-DEMO.md`: thêm mục 6 hướng dẫn ba cách xem trực tiếp.
- **Đo trước → sau:** không áp dụng: công cụ xem số, không đổi code app.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng.
- **Kiểm thử:** trên emulator `lowend36`: `bars` bật và tắt được, cột hiện đè lên app; `live` trả số đúng khi vuốt (ví dụ 50 khung/s, khung trễ 9,2%, p90 32 ms, PSS 34,9 MB) và trang hiển thị đủ ô số và hai biểu đồ; `inspector` build và cài bản debug (cờ `DEBUGGABLE`, không có `FLAG_SECURE`), server dev chạy ở cổng 8443, Android Studio mở; script không lỗi cú pháp trên PowerShell 7 và 5.1.
