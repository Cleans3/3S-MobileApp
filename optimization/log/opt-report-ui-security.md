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

## 2026-12-08 13:20 · Merge origin/main (d68dd2a): ví, phí thường niên, kiosk ATM, quầy mượn trả

- **Vấn đề:** main có 19 commit mới (ví trên server, phí thường niên, nạp QR mô phỏng, kiosk ATM, quầy mượn trả, bản audit bảo mật `security/EVIDENCE.md`) trong khi nhánh này có 53 commit làm cứng bảo mật. Merge ra 23 xung đột trong 12 file, và hai bên cùng có migration `V2` (`V2__audit_scrub.sql` và `V2__wallet.sql`), Flyway sẽ không khởi động.
- **Thay đổi:**
  - Code server giữ cả hai bên: `MeController` (phiên, xuất/xoá dữ liệu cùng ví, nạp tiền, trả sách, báo thẻ bị khoá; `PUT /api/me/privacy` vẫn cần đăng nhập mật khẩu trong 15 phút), `MemberController` (khoá thành viên, phiên + khoản mượn, khoản phạt), `MemberService`, `LoanService` (thêm `LibraryCalendar`), `SecurityConfig` (route nhân viên của cả hai bên, bỏ dòng trùng), `ShelfTapProperties`.
  - `V2__wallet.sql` đổi thành `V7__wallet.sql`; tham chiếu trong `security/EVIDENCE.md`, `security/phan-tich-du-lieu-ma-hoa.md`, `security/presentation/co-che-chi-tiet.tsv`, `smart-card/mo-ta-bai-toan.md` đổi theo. Báo cáo lab3 giữ tên cũ vì là ghi chép lịch sử.
  - Hai lỗi chỉ lộ ra khi ghép: (1) `LoanService.checkout(memberId, tagId)` của nhánh này gọi sang overload có `@Transactional` qua `this`, nên quầy mượn của main bị 500 "No active transaction"; thêm `@Transactional` cho overload hai tham số. (2) Xoá tài khoản sẽ vỡ khoá ngoại vì `wallet_tx` chỉ thêm dòng và trỏ vào `member`; giờ từ chối (`ACCOUNT_HAS_OPEN_ITEMS`) khi ví còn số dư hoặc có dòng sổ cái, và xoá lệnh nạp chưa trả. `server/API.md` ghi theo.
  - Tài liệu: CLAUDE.md, SPEC.md, chú thích `Retention` lấy cách viết căn cứ pháp lý của main. `server/API.md` gộp mã lỗi, model, route của cả hai. `security/README.md` lấy bản audit của main, sửa ba dòng giới hạn đã lỗi thời (token bị từ chối ngay khi phiên bị thu hồi, giới hạn theo người gọi, mật khẩu 15 ký tự) và thêm mục "Merged after the audit" liệt kê cơ chế của nhánh này chưa có SEC id.
  - Ba unit test của main (`FineAndFeeCheckoutUnitTest`, `LibraryZoneCheckoutUnitTest`, `LoanServiceReturnUnitTest`) truyền thêm mock `Retention` và `JdbcClient`. Thêm test `DataRightsTest.erasureIsRefusedWhileTheWalletHasABalanceOrALedgerAndAnUnpaidTopupIsDeleted`.
- **Đo trước → sau:** không áp dụng (merge, không đổi đường chạy hiệu năng).
- **AI:** Claude Code gỡ xung đột, đổi số migration và sửa hai lỗi ghép sau khi người dùng chọn "gỡ xung đột". Prompt: yêu cầu của người dùng.
- **Kiểm thử:** `./gradlew :server:test` 198/198 qua (Testcontainers, Docker), `./gradlew :card:test :desktop:test` qua. Android chỉ đổi một dòng chú thích nên không build lại.
- **Ghi chú cho báo cáo:** CSDL dev nào đã chạy `V2__wallet` cũ phải tạo lại. File export dữ liệu chưa có sổ cái ví. Các cơ chế của nhánh này cần thêm dòng SEC trong `security/EVIDENCE.md`.

## 2026-12-08 14:10 · Export có sổ cái ví, SEC-84..SEC-99 trong EVIDENCE.md

- **Vấn đề:** sau merge với main còn hai việc: file export dữ liệu (`GET /api/me/export`) chưa có ví; các cơ chế bảo mật của nhánh này chưa có dòng SEC trong `security/EVIDENCE.md`.
- **Thay đổi:**
  - `DataRightsService.export` thêm `wallet { balanceVnd, feePaidUntil, transactions (cả sổ cái, cũ trước), topups }`; `server/API.md` ghi theo. `DataRightsTest.theExportHoldsEverythingKeptAboutTheMember` nạp 21 lần để chắc export không bị cắt ở 20 dòng như `GET /api/me/wallet`.
  - `security/EVIDENCE.md`: phụ lục cho nhánh merge sau audit, 16 dòng SEC-84..SEC-99 (13 VERIFIED, 1 PARTIAL, 2 IMPLEMENTED) với tên test thật và `path:line` tại bản merge; bảng giới hạn đã biết sửa các dòng merge đã đóng và thêm giới hạn mới. `security/README.md` thêm ba dòng chức năng, 16 dòng SEC, cập nhật bảng đếm và giới hạn.
- **Đo trước → sau:** không áp dụng (tính năng quyền riêng tư và tài liệu).
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng. AI chọn trạng thái từng dòng SEC theo quy tắc của EVIDENCE.md; con người chưa duyệt.
- **Kiểm thử:** `./gradlew :server:test --rerun` 198/198 qua; `cd android && ./gradlew testDebugUnitTest` 167/167 (kết quả up-to-date trên cùng mã nguồn).

## 2026-12-08 14:40 · Bỏ liên kết tới tài liệu không có trong repo

- **Vấn đề:** `security/EVIDENCE.md` và `security/README.md` trỏ tới một tài liệu chỉ giữ trên máy, không có trong repo.
- **Thay đổi:** bỏ hai chỗ trỏ đó; nguồn tham khảo còn lại là `security/standards-check.md`.
- **Đo trước → sau:** không áp dụng, chỉ tài liệu.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng.
- **Kiểm thử:** `./gradlew :server:compileTestJava :desktop:compileJava` qua.

## 2026-12-08 15:20 · README công cụ quay UI chỉ còn các công cụ có trong repo

- **Vấn đề:** `optimization/ui-ux/tools/README.md` liệt kê hai script chỉ giữ trên máy và trỏ tới thư mục kết quả không có trong git.
- **Thay đổi:** bỏ hai dòng đó và lệnh chạy tương ứng; câu mở đầu nói clip và số đo nằm trên máy quay.
- **Đo trước → sau:** không áp dụng, chỉ tài liệu.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng.
- **Kiểm thử:** `git grep` không còn chỗ nào trỏ tới hai script.

## 2026-12-08 16:10 · Threat model bản nháp 2 sau khi gộp main

- **Vấn đề:** `security/threat-model.md` còn ở bản nháp 1 (2026-11-28): ghi app desktop chưa có, chưa có ví và kiosk, T5 còn nói access token sống thêm 15 phút, tài sản lịch sử đọc còn dẫn Nghị định 13/2023 đã hết hiệu lực.
- **Thay đổi:**
  - Bản nháp 2: thêm ranh giới B8 (xác nhận nạp tiền) và B9 (thư viện, CI), tài sản ví, kẻ tấn công A9 (người dùng kiosk kế tiếp) và A10 (chuỗi cung ứng).
  - Cập nhật T1, T4, T5, T7, T9, T16, T18, T19, T20, T26, T28, T29, T35, T36 theo SEC-84..SEC-99 và chức năng desktop; T5 chuyển sang Mitigated.
  - Thêm T37..T47: giới hạn phiên, lạm dụng xoá tài khoản, export, ví (thẻ giả, nạp chưa trả tiền, chi hai lần, sửa sổ cái, nạp tiền mặt giả), phiên bỏ quên ở kiosk, tạm ngưng thành viên, chuỗi cung ứng.
  - Mỗi biện pháp ghi mã SEC để tra trong `security/EVIDENCE.md`. Tổng 47 mối đe doạ: 20 Mitigated, 20 Partial, 3 Open, 4 Accepted. Danh sách việc tiếp theo viết lại, đứng đầu là nút báo mất thẻ và tạm ngưng thành viên trên desktop (API đã có).
  - `security/README.md` sửa số mối đe doạ.
- **Đo trước → sau:** không áp dụng, chỉ tài liệu.
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng. AI đối chiếu từng dòng với README, EVIDENCE.md và mã (desktop chưa có nút báo mất thẻ, workflow ghim action theo tag); con người chưa duyệt.
- **Kiểm thử:** đếm lại trạng thái bằng script (47 dòng, khớp bảng tổng); không đổi mã.

## 2026-12-08 17:30 · Gói thuyết trình bảo mật theo bản gộp, log kiểm thử sau khi gộp

- **Vấn đề:** `security/presentation/` còn ở mốc `main @ 6da6f4d`: chỉ có SEC-01..SEC-83, `build.py` không đọc được các dòng phụ lục SEC-84..SEC-99 (nhãn kiểm thử khác), slide và báo cáo tiến độ còn nói access token sống thêm 15 phút, chưa nhắc threat model; lần chạy kiểm thử sau khi gộp chưa có log trong repo.
- **Thay đổi:**
  - Chạy lại bốn bộ kiểm thử ở `ed509eb8` (`--rerun --no-build-cache`), log ở `security/evidence/test-runs/after-merge/` kèm README: card 17/17, server 198/198, desktop 162/162 (7 ca giao diện bị bỏ qua ở đợt kiểm tra nay chạy xanh vì máy có màn hình), Android unit 167/167. Tên thư mục người dùng trong đường dẫn cache được thay bằng `<user>`. `EVIDENCE.md` §Addendum trỏ tới các log này; trạng thái SEC không đánh giá lại.
  - `build.py`: đọc nhãn "green in the addendum run", trường `batch` (audit hoặc merge) cho macro N, hai lần chạy cho macro T và bảng kiểm thử. `diagrams.py`: dùng Arial khi không có DejaVu.
  - `co-che.tsv`, `co-che-chi-tiet.tsv`: 16 dòng tiếng Việt cho SEC-84..SEC-99.
  - Slide, kịch bản, báo cáo tiến độ, playbook: các slide 10, 12, 14, 16, 17, 18, 20, 21, 22 và D3, D4 cập nhật theo bản gộp; kế hoạch thành bảy việc (thêm nút báo mất thẻ và tạm ngưng thành viên trên desktop); hai câu hỏi dự kiến mới (threat model, xoá tài khoản khi còn tiền). Phần chính 19:40 thành 20:50.
  - Dựng lại `out/`; PDF xuất bằng Word và PowerPoint vì máy không có LibreOffice.
- **Đo trước → sau:** không áp dụng (tài liệu và log kiểm thử).
- **AI:** Claude Code (Opus 5.5), theo yêu cầu của người dùng. AI viết câu văn tiếng Việt cho các dòng SEC mới và lời nói; con người chưa duyệt.
- **Kiểm thử:** `build.py --strict` thoát 0, không cảnh báo thời lượng; xem ảnh slide 2, 10, 12, 18, 20, 22; quét tên người dùng và email trong log, docx, pptx, PDF: không có.
