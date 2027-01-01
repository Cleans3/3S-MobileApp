# Báo cáo Antigravity — Nhánh `smartcard-lan3-luu-thong` (Lưu thông Kiosk & Quầy thủ thư)

- **Ngày:** 02/12/2026
- **Nhánh:** `smartcard-lan3-luu-thong` (tạo từ `smartcard-lan1`)

## 1. Danh sách commit (`smartcard-lan1..smartcard-lan3-luu-thong`)

| # | Hash | Thông điệp commit |
|---|---|---|
| 1 | `475a6f4` | `API contract: desk circulation, member returns, fines, and amr=card exception` |
| 2 | `851bcdb` | `Server: desk circulation, member returns, fine payment, amr=card exception, and tests` |
| 3 | `26957fe` | `Desktop API: circulation methods, DTOs, MemberSession (HTTP + fake), and tests` |
| 4 | `69a1c75` | `Desktop tag reader: TagReader, SimulatedTagReader with dev sample tags, PcscTagReader, and tests` |
| 5 | `79c33bf` | `Desktop UI: kiosk C7 + circulation flow, desk loans/fines/returns, and tests` |
| 6 | `2f2afb0` | `Docs: update mo-ta-bai-toan, security/README, CLAUDE.md, and add lab3 README` |

## 2. File đã đổi / thêm mới

- **Hợp đồng & Tài liệu:**
  - `server/API.md`
  - `smart-card/mo-ta-bai-toan.md`
  - `security/README.md`
  - `CLAUDE.md`
  - `lab/lab3/smart-card/README.md` (mới)
- **Server (`server/`):**
  - `server/src/main/java/shelftap/server/web/ErrorCode.java` (thêm `CONFLICT`)
  - `server/src/main/java/shelftap/server/audit/AuditService.java` (thêm `logOrSystem`)
  - `server/src/main/java/shelftap/server/loan/FineRepository.java` (`lockById`, `findByLoanId`)
  - `server/src/main/java/shelftap/server/loan/FineService.java` (mới, `pay`)
  - `server/src/main/java/shelftap/server/loan/LoanService.java` (`returnByTag` gọi lại `checkIn`)
  - `server/src/main/java/shelftap/server/loan/LoanViews.java` (`FineDto`, `ReturnResultDto`)
  - `server/src/main/java/shelftap/server/loan/DeskController.java` (mới: `/api/desk/loans`, `/api/desk/returns`, `/api/fines/{fineId}/pay`)
  - `server/src/main/java/shelftap/server/member/MemberService.java` (`auditView`)
  - `server/src/main/java/shelftap/server/member/MemberController.java` (`GET /api/members/{memberId}/loans`, `GET /api/members/{memberId}/fines`)
  - `server/src/main/java/shelftap/server/member/MeController.java` (`POST /api/me/returns`)
  - `server/src/main/java/shelftap/server/security/SecurityConfig.java`
  - `server/src/main/java/shelftap/server/security/PasswordChangeGateFilter.java`
  - Tests mới: `DeskCirculationTest.java`, `FineServiceUnitTest.java`, `LoanServiceReturnUnitTest.java`, `PasswordChangeGateFilterUnitTest.java`
- **Desktop (`desktop/`):**
  - `api/`: `Loan.java`, `Fine.java`, `ReturnResult.java`, `Me.java`, `MemberSession.java`, `HttpMemberSession.java`, `FakeMemberSession.java` (mới); cập nhật `ApiException.java`, `LibraryApi.java`, `HttpLibraryApi.java`, `FakeLibraryApi.java`, `LibraryApis.java`; tests mới `HttpMemberSessionTest.java`, `FakeMemberSessionTest.java`
  - `tag/`: `TagReader.java`, `SimulatedTagReader.java`, `PcscTagReader.java`, `TagReaders.java`, `sample-tags.txt`, `TagReadersTest.java` (mới)
  - `ui/`: `CirculationController.java`, `circulation.fxml` (mới); cập nhật `App.java`, `AppContext.java`, `MainController.java`, `KioskSessionController.java`, `kiosk-session.fxml`, `ProfileController.java`, `profile.fxml`, `MembersController.java`, `members.fxml`, `Ui.java`, `app.css`, `main.fxml`, `CardFlows.java`, `CardFlowsTest.java`
- **Không chạm tới:** `card/` và `smart-card/card-spec.md` giữ nguyên 100%.

## 3. Test đã có và kết quả chạy

Lệnh đã chạy:
```powershell
.\gradlew.bat :card:test :desktop:test :server:compileTestJava :server:test --tests '*UnitTest' --rerun-tasks
```
Kết quả:
- `BUILD SUCCESSFUL in 44s` (`13 actionable tasks: 13 executed`)
- `card`: 17 tests, 0 failures, 0 errors, 0 skipped (1 suite)
- `desktop`: 128 tests, 0 failures, 0 errors, 0 skipped (13 suites, gồm `FxmlLoadTest`, `CardFlowsTest`, `HttpMemberSessionTest`, `FakeMemberSessionTest`, `TagReadersTest`)
- `server`: 13 unit tests, 0 failures, 0 errors, 0 skipped (4 suites: `MemberServiceUnitTest`, `FineServiceUnitTest`, `LoanServiceReturnUnitTest`, `PasswordChangeGateFilterUnitTest`); `DeskCirculationTest` (Testcontainers) biên dịch thành công trong `:server:compileTestJava`.

## 4. Việc chưa làm / chưa chạy được ở lần đó

- **Test Testcontainers (`DeskCirculationTest` và toàn bộ `:server:test` tích hợp):** chưa chạy vì máy không có Docker (đã xác nhận biên dịch sạch).
- **Chạy thử trực tiếp với server dev + PostgreSQL 5432:** bị dừng giữa chừng do mật khẩu role `shelftap` trên PostgreSQL cổng 5432 chưa khớp `server/.env` (đã chuyển sang làm tiếp trên nhánh `smartcard-lan3-kiosk-vi`).
- **Đầu đọc thẻ/tag thật (`SHELFTAP_CARD=pcsc`, `SHELFTAP_TAG=pcsc`):** mới biên dịch được và có unit test định dạng UID, chưa kiểm thử trên phần cứng thật.
- **Một điểm diễn đạt sai trong `server/API.md` về ngoại lệ `amr=card`** (viết nhầm là server biết phiên thẻ đã kiểm tra PIN): đã được sửa ở commit Phần 0 của nhánh `smartcard-lan3-kiosk-vi`.
