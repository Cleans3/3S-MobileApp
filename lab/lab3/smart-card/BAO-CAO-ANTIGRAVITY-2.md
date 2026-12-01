# Báo cáo Antigravity 2 — Nhánh `smartcard-lan3-kiosk-vi` (Kiosk kiểu ATM, ví, phí thường niên)

- **Ngày:** 02/12/2026
- **Nhánh:** `smartcard-lan3-kiosk-vi` (tạo từ `smartcard-lan3-luu-thong`)
- **Prompt:** `smart-card/antigravity-prompt-kiosk-vi.md`

## 1. Ai làm gì

Antigravity bị ngắt sau **Phần 0 và Phần 1** và một phần của **Phần 2**. Phần còn lại được Claude hoàn thành: Sonnet viết code (server, desktop, test) và tài liệu, Opus review. Báo cáo này do Claude viết lại cho khớp với những gì thực sự có trong nhánh, không phải do Antigravity tự báo cáo.

## 2. Danh sách commit (`smartcard-lan3-luu-thong..HEAD`)

| # | Hash | Thông điệp commit |
|---|---|---|
| 1 | `bdc6ad1` | `Cleanup: clarify amr=card server trust boundary and add report for smartcard-lan3-luu-thong` |
| 2 | `d527ab9` | `Spec & API contract: server wallet, annual fee, simulated QR top-up, ATM kiosk, and card blocked route` |
| 3 | `a0479b8` | `Server: wallet ledger, annual fee, simulated QR top-up, pay fines from balance, kiosk card/blocked, and tests` |
| 4 | `96ce92d` | `Server dev profile: allow V2 to apply after the V100 dev catalog (flyway out-of-order)` |
| 5 | `0250d80` | `Desktop: ATM-style kiosk home with card presence, member screen with wallet, QR top-up (simulated), pay fines from balance, kiosk blocked report via member session, librarian wallet pane, SimBar, and tests` |

Phần tài liệu và lab (Phần 5) chưa commit tại thời điểm viết báo cáo.

## 3. File đã đổi theo từng phần

- **Phần 0 (dọn dẹp, `bdc6ad1`):** làm rõ ranh giới tin cậy của `amr=card` (server chỉ xác minh được việc sở hữu thẻ qua C7, PIN do kiosk kiểm tra cục bộ) trong `server/API.md` và `security/README.md`; thêm `lab/lab3/smart-card/BAO-CAO-ANTIGRAVITY.md`.
- **Phần 1 (hợp đồng, `d527ab9`):** `SPEC.md` (§8 ví, phí thường niên, kiosk ATM), `server/API.md` (`GET /api/me/wallet`, `/api/me/topups`, `pay-from-balance`, `POST /api/me/card/blocked`, ví của thủ thư, endpoint dev, mã lỗi `MEMBERSHIP_FEE_DUE` và `INSUFFICIENT_BALANCE`, chính sách phí).
- **Phần 2 (server, `a0479b8`, `96ce92d`):**
  - Migration `V2__wallet.sql` (`member.balance_vnd`, `member.fee_paid_until`, `wallet_tx` chỉ thêm dòng, `topup`).
  - Gói `server/.../wallet/`: `WalletService`, `FeeService`, `TopupService`, `WalletController`, `DevTopupController`, `WalletTx`, `Topup` và repository.
  - Sửa: `FineService` (trả phạt bằng số dư), `LoanService` (chặn mượn khi phí quá hạn), `MeController` (ví, nạp QR, `card/blocked`), `CardService` (báo thẻ khóa từ phiên, kiểm tra phí sau `auth`), `RefreshTokenRepository`, `PasswordChangeGateFilter`, `SecurityConfig`, `DevSeed`, `Member`, `MemberRepository`, `ShelfTapProperties`, `ErrorCode`, `application.yml` (`shelftap.fees.annual`), `application-dev.yml` (`flyway.out-of-order`).
  - Test mới: `WalletUnitTest`, `CardBlockedUnitTest`, `FineAndFeeCheckoutUnitTest`, `WalletFlowTest` (Testcontainers); sửa `FineServiceUnitTest`, `PasswordChangeGateFilterUnitTest`, `IntegrationTest`, `StaffMemberTest`.
- **Phần 3 và 4 (desktop, `0250d80`):**
  - API: `Wallet`, `WalletTx`, `Topup`, `MemberSession` và các lớp HTTP/Fake tương ứng, `FakeLibraryApi` (dữ liệu demo ví).
  - Thẻ: `CardService`, `FakeCardService`, `JcardsimCardService`, `SmartcardioCardService`, `SimulatedCard`, `CardException` (phát hiện thẻ có mặt).
  - Giao diện: `KioskHomeController` + `kiosk-home.fxml` (màn chờ), `KioskMemberController` + `kiosk-member.fxml` (màn thành viên, thay `KioskSessionController` và `kiosk-session.fxml` đã xóa), `TopupDialog`, `QrImage`, `SimBarController` + `simbar.fxml`, `WalletPaneController` + `wallet-pane.fxml`, `AppContext`, `MainController`/`main.fxml` (bỏ tab Kiosk), `MembersController`, `CirculationController`, `App` (`SHELFTAP_MODE`), `Ui`, `CardFlows`, `app.css`.
  - Test: `AppModeTest`, `KioskFlowTest`, `QrImageTest`, `UiTest`, `FxmlLoadTest`, `FakeMemberSessionTest`, `HttpMemberSessionTest`, `CardServiceContract`, `CardFlowsTest`, `JcardsimCardServiceTest`.
- **Phần 5 (tài liệu):** `smart-card/mo-ta-bai-toan.md`, `security/README.md`, `lab/lab3/smart-card/README.md` (mục 5), `CLAUDE.md`, và file báo cáo này.
- **Không chạm tới:** `card/` (APDU không đổi) và `smart-card/card-spec.md`.

## 4. Test và kết quả

| Module | Kết quả |
|---|---|
| `card` | 17 test, tất cả đạt |
| `desktop` | 160 test, tất cả đạt |
| `server` (unit test, `*UnitTest`) | 29 test, tất cả đạt |

Các test Testcontainers (`WalletFlowTest`, `DeskCirculationTest`, `IntegrationTest` và các test tích hợp khác) **biên dịch được nhưng chưa chạy** vì máy không có Docker.

## 5. Vấn đề đã gặp: Flyway V2 và V100

Profile `dev` nạp thêm `db/dev/V100__dev_catalog.sql`. Trên CSDL dev đã có `V100`, migration mới `V2__wallet.sql` có số thấp hơn nên Flyway từ chối áp ("detected resolved migration not applied"). Cách sửa (`96ce92d`): bật `spring.flyway.out-of-order: true` trong `application-dev.yml`. Chỉ profile `dev` bị ảnh hưởng; môi trường thật không có `V100` nên chạy theo thứ tự bình thường. Cách khác (đổi số `V100` hoặc xóa CSDL dev) bị loại vì làm mất dữ liệu demo đang có.

## 6. Điểm lệch so với prompt và hạn chế đã biết

- `/api/dev/**` ngoài profile `dev` trả **401** (bị `denyAll` chặn trước khi tới controller), không phải 404 như `server/API.md` ghi. Hành vi an toàn (endpoint không dùng được), chỉ lệch mã trả về.
- Thành viên `STAFF` có phí 0 nên **không bao giờ bị chặn** vì phí; phí quá hạn chỉ làm dời ngày.
- **Hết phiên 60 giây** và **hộp thoại xác nhận trả phạt** (`Alert`) chưa có test tự động; cần thử bằng tay (`lab/lab3/smart-card/README.md` mục 5, bước 6 và 8).
- Chuỗi QR là chuỗi giả lập (`SHELFTAP-TOPUP|<mã>|<số tiền>`), **không phải VietQR**. Bản thật cần webhook ký HMAC của cổng thanh toán.
- Chưa chạy demo đầy đủ với server dev và PostgreSQL thật; mới chạy bằng `SHELFTAP_API=fake` và test tự động. Lệnh `psql` kiểm tra sổ (tổng `wallet_tx.amount_vnd` = `member.balance_vnd`) và `audit_log` được ghi trong README lab nhưng chưa chạy.
- Đầu đọc PC/SC thật chưa thử với phần cứng.

## Kết quả review của Opus

Opus review toàn bộ phần server và desktop, rồi sửa trực tiếp các lỗi sau (commit `12d1334`).

1. **Nghiêm trọng: trả phạt khi số dư không đủ gây lỗi 500 thay vì 409 `INSUFFICIENT_BALANCE`, và dòng audit bị mất.**
   - `WalletService.debit` dùng `@Transactional` thường, nên khi ném lỗi nó đánh dấu cả transaction của hàm gọi là chỉ được rollback.
   - Đã sửa bằng `noRollbackFor = ApiException.class`. Có test chạy qua proxy transaction thật.
2. **Nghiêm trọng: job trừ phí hằng đêm không trừ được ai.** Job tự gọi hàm của chính nó nên không có transaction, và việc khóa dòng ném lỗi với từng thành viên. Job đã tách ra bean riêng `AnnualFeeJob`.
3. **Mất cập nhật số dư khi đăng nhập bằng thẻ.** Đã sửa: trừ phí (có khóa dòng) trước, đọc thành viên sau.
4. **Các cập nhật khác ghi đè số dư cũ** (đổi mật khẩu, bật/tắt lịch sử). Đã thêm `@DynamicUpdate` cho `Member`.
5. **Nạp QR có thể thành `PAID` mà tiền chưa được cộng.** Đã đổi thứ tự: cộng tiền trước, đánh dấu `PAID` sau.
6. **Hộp thoại ở kiosk (lịch sử giao dịch, xác nhận trả phạt) còn lại sau khi phiên kết thúc và làm dừng đồng hồ 60 giây.** Đã sửa: hộp thoại đóng cùng phiên.
7. **Bản fake chặn nhầm thành viên STAFF** (phí 0 đ). Đã sửa cho khớp với server.

Khi demo trên server thật, Claude tìm thêm một lỗi (commit `90079b3`): "hôm nay" của phí thường niên được tính theo giờ UTC. Hậu quả: từ 0h đến 7h sáng giờ Việt Nam, phí đến hạn hôm qua chưa bị trừ và việc mượn sách chưa bị chặn. Đã sửa:
- thêm `shelftap.library-zone`, mặc định `Asia/Ho_Chi_Minh`
- thêm `LibraryCalendar`
- job hằng đêm chạy lúc 00:05 giờ thư viện

**Còn lại, chưa sửa:**
- Hộp thoại nạp QR tạm dừng đồng hồ 60 giây trong suốt thời gian mở, kể cả khi mã QR đã hết hạn.
- Trigger chỉ-thêm-dòng của `wallet_tx` chặn UPDATE và DELETE nhưng không chặn TRUNCATE.
- Thứ tự lịch sử giao dịch có thể sai khi hai giao dịch rơi vào cùng một giây, vì đồng hồ server làm tròn theo giây. Ví dụ: nạp tiền rồi tự trừ phí ngay.
- Bước C7 cấp token trước khi kiểm tra PIN. Đây là chủ ý thiết kế, đã ghi trong `API.md`.

**Demo trên server dev** (kịch bản không giao diện; thủ thư đã đăng xuất trước khi bắt đầu phiên kiosk):

| Bước | Kết quả |
|---|---|
| Xác thực thẻ C7, nhập PIN | Đúng; số dư 0 đ, phí đã đóng đến năm sau |
| Nạp QR 5.000 đ | 400 `VALIDATION_FAILED` (dưới mức tối thiểu) |
| Nạp QR 100.000 đ, xác nhận 2 lần | `PAID`, chỉ được cộng tiền một lần |
| Phí đến hạn, đăng nhập lại | Tự trừ 50.000 đ, hạn phí sang năm sau |
| Phí đến hạn, mượn sách | 409 `MEMBERSHIP_FEE_DUE` |
| Nạp 10.000 đ | Tự trừ phí, sau đó mượn được |
| Trả sách quá hạn | Phạt 6.000 đ |
| Trả phạt bằng số dư | Thành công; trả lần 2 bị 409 `CONFLICT` |
| Sai PIN 3 lần, không có thủ thư đăng nhập | Thẻ `BLOCKED` trên server, audit có actor MEMBER |
| Đối chiếu sổ giao dịch với số dư | Khớp: không thành viên nào lệch |

**Test cuối:** card 17, desktop 161, server unit 33 đều đạt. Các test Testcontainers biên dịch được nhưng chưa chạy vì không có Docker. Giao diện chưa được bấm thử bằng tay; luồng kiosk được kiểm tra bằng test JavaFX `KioskFlowTest`.
