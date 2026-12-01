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

(đang chờ)
