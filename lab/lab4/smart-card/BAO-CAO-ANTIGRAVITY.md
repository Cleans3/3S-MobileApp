# Báo cáo thực hiện – Góp ý giảng viên lần 1 (nhánh `smartcard-lan4-gop-y`)

Ngày: 07/12/2026  
Nhánh: `smartcard-lan4-gop-y` (tạo từ `smartcard-lan3-kiosk-vi` tại `1be9420`, chưa push git).

## 1. Danh sách commit

| Phần | Commit | Message |
|---|---|---|
| Phần 0 | `0b75d1c` | `Desk: edit member record (PUT /api/members/{id})` |
| Phần 1 | `ba02cb9` | `Card: active lock/unlock (SET LOCK, card-spec v2)` |
| Phần 2 | `55090b4` | `Card & desktop: fixed zero IV and zero padding (card-spec v2)` |
| Phần 3 | `942ce24` | `Desktop: active card lock/unlock UI, remote card status actions, kiosk locked message` |
| Phần 4 | `cffed92` | `Desktop: flat modern UI redesign without gradients, sidebar nav, status chips, screenshots` |
| Phần 5 | *(commit hiện tại)* | `Docs: lab4 README, kich-ban-demo-bao-cao v2, security README, and report` |

## 2. File thay đổi theo từng phần

- **Phần 0 (`0b75d1c`):** commit nguyên trạng các file sửa thông tin thành viên đang có sẵn (`FakeLibraryApi.java`, `HttpLibraryApi.java`, `LibraryApi.java`, `MemberUpdate.java`, `MemberEditDialog.java`, `MembersController.java`, `members.fxml`, `server/API.md`, `MemberController.java`, `MemberService.java`, `SecurityConfig.java`). Không commit các file chưa theo dõi ngoài phạm vi (`optimization/report/`, `smart-card/antigravity-prompt-*.md`).
- **Phần 1 (`ba02cb9`):**
  - `smart-card/card-spec.md` (nâng lên `v2, 2026-12-07`, thêm `SET LOCK`, cờ `locked`, bit `b4`, mục *Thay đổi so với v1*)
  - `card/src/main/java/shelftap/card/LibraryCardApplet.java`
  - `card/src/test/java/shelftap/card/LibraryCardAppletTest.java` (+6 test jCardSim)
- **Phần 2 (`55090b4`):**
  - `smart-card/card-spec.md`, `security/README.md`
  - `card/src/main/java/shelftap/card/LibraryCardApplet.java`
  - `card/src/test/java/shelftap/card/SimCard.java`, `LibraryCardAppletTest.java` (+`profileCiphertextIsDeterministic`)
  - `desktop/src/main/java/shelftap/desktop/card/Padding.java`, `ProfileTlv.java`
  - `desktop/src/test/java/shelftap/desktop/card/PaddingTest.java` (mới), `ProfileTlvTest.java`, `ApduTest.java`, `CardServiceContract.java`
- **Phần 3 (`942ce24`):**
  - `desktop/src/main/java/shelftap/desktop/card/`: `Apdu.java`, `CardService.java`, `ApduCardService.java`, `FakeCardService.java`, `CardStatus.java`
  - `desktop/src/main/java/shelftap/desktop/ui/flow/CardFlows.java`
  - `desktop/src/main/java/shelftap/desktop/ui/`: `UnlockController.java`, `MembersController.java`, `KioskHomeController.java`, `Ui.java`
  - `desktop/src/main/resources/shelftap/desktop/ui/`: `unlock.fxml`, `members.fxml`, `main.fxml`
  - `desktop/src/test/java/shelftap/desktop/card/CardServiceContract.java`, `desktop/src/test/java/shelftap/desktop/ui/flow/CardFlowsTest.java`
- **Phần 4 (`cffed92`):**
  - `desktop/src/main/resources/shelftap/desktop/ui/app.css` và toàn bộ 11 file `.fxml` (`main.fxml`, `login.fxml`, `kiosk-home.fxml`, `kiosk-member.fxml`, `kiosk-change-pin.fxml`, `members.fxml`, `issue.fxml`, `profile.fxml`, `circulation.fxml`, `wallet-pane.fxml`, `simbar.fxml`)
  - `desktop/src/main/java/shelftap/desktop/ui/`: `MainController.java` (điều hướng bên trái), `MembersController.java` (chip trạng thái), `TopupDialog.java`, `Ui.java` (gắn `app.css` vào hộp thoại `Alert`, xóa class `msg-ok`/`msg-error` khi rỗng)
  - `desktop/src/test/java/shelftap/desktop/ui/NoGradientStyleTest.java` (mới)
  - `lab/lab4/smart-card/screenshots/`: 6 ảnh PNG (`kiosk-home.png`, `kiosk-member.png`, `login.png`, `desk-members.png`, `desk-unlock.png`, `desk-circulation.png`)
- **Phần 5:**
  - `lab/lab4/smart-card/README.md`, `lab/lab4/smart-card/BAO-CAO-ANTIGRAVITY.md`
  - `smart-card/kich-ban-demo-bao-cao.md` (cập nhật IV cố định, mở khóa không đổi PIN, số dòng mục G)
  - `security/README.md` (cập nhật dòng `SET LOCK` và kiểm toán `CARD_STATUS`)

## 3. Lệnh APDU mới, SW, và thay đổi layout bộ nhớ thẻ

- **Lệnh mới `SET LOCK` (`80 2A P1 00`, không có data):**
  - Yêu cầu `adminOk` (C4), nếu chưa có → `6982`.
  - Bị chặn qua NFC (`6986`).
  - `P1` khác `00`/`01` hoặc `P2 != 00` → `6B00`; có data (`Lc > 0`) → `6700`.
  - `P1 = 01` (khóa): đặt `locked = 1` (liên tục), gọi `pin.reset()` (xóa phiên PIN, giữ `dataKey` vì còn `adminOk`).
  - `P1 = 00` (mở khóa): trong một `JCSystem` transaction đặt `locked = 0` và gọi `pin.resetAndUnblock()` (đưa số lần thử về 3, **giữ nguyên PIN cũ**).
- **Trạng thái và `GET STATUS` (`80 50 00 00`):**
  - Thêm biến liên tục `private byte locked` (1 byte, khởi tạo `0` khi `ISSUE`).
  - `state` (byte 8) trả `02` (`BLOCKED`) khi `locked == 1` HOẶC `triesLeft == 0`.
  - `flags` (byte 10) thêm bit `b4` (`0x10`) = `locked` (`b4 = 1`: thủ thư khóa; `b4 = 0` mà `state = 02`: khóa do sai PIN 3 lần).
  - Khi `locked == 1`, `VERIFY PIN` và `CHANGE PIN` trả `6983` ngay mà không trừ lượt thử.
- **Thay đổi layout bộ nhớ mã hóa (Phần 2):**
  - Thêm hằng `static final byte[] ZERO_IV` (16 byte `0x00`).
  - Mảng `profile` rút từ `BLOCK + PROFILE_MAX` (208 byte) xuống `PROFILE_MAX` (192 byte, chỉ lưu bản mã, bỏ 16 byte IV).
  - Bỏ hẳn mảng `photoIv` (16 byte). Tổng tiết kiệm 32 byte EEPROM.
  - Phía desktop đổi đệm từ ISO 7816-4 (`80 00…`) sang đệm toàn `0x00` đến bội số 16 byte (bội số 16 giữ nguyên); `ProfileTlv.decode` dừng ở tag `0x00`.

## 4. Kết quả kiểm thử

Lệnh chạy cuối:
```powershell
.\gradlew.bat :card:test :desktop:test :server:compileJava :server:compileTestJava --rerun-tasks --console=plain
```
Kết quả: **BUILD SUCCESSFUL in 1m 3s**.

- **`:card:test`**: **24 tests, 0 failures, 0 errors, 0 skipped** (1 suite: `LibraryCardAppletTest`, tăng từ 17 lên 24 test với 6 test `SET LOCK` và 1 test `profileCiphertextIsDeterministic`).
- **`:desktop:test`**: **173 tests, 0 failures, 0 errors, 0 skipped** (19 suites, gồm `PaddingTest`, `NoGradientStyleTest`, `FxmlLoadTest`, `CardServiceContract` trên cả `FakeCardService` và `JcardsimCardService`, và `CardFlowsTest`).
- **`:server:compileJava :server:compileTestJava`**: biên dịch sạch, không lỗi (chỉ có 1 warning `deprecated API` có sẵn trong `compileTestJava`).
- **Kiểm tra không gradient:** `Get-ChildItem desktop\src\main\resources -Recurse -Include *.css,*.fxml | Select-String -Pattern "gradient|ladder"` → 0 kết quả; `NoGradientStyleTest` xanh.

### Các test cũ được cập nhật kỳ vọng (và lý do)
1. `ProfileTlvTest`:
   - `wireBytesMatchSpecSection6`: bỏ byte `0x80` vì phần đệm đổi sang toàn `0x00` (card-spec v2 §5.1).
   - `exactMultipleOf16StillGetsAPaddingBlock` → `exactMultipleOf16IsNotPaddedFurther`: theo thiết kế mới, dữ liệu đã là bội số 16 byte giữ nguyên 16 byte, không đệm thêm block mới.
   - `decodeRejectsBadPaddingAndLength` → `decodeRejectsBadLengthAndTruncatedTlv`: mảng 16 byte toàn `0x00` nay là hồ sơ rỗng hợp lệ (vẫn kiểm từ chối độ dài 0, 15, 208 và TLV cắt cụt).
2. `ApduTest.paddingRoundTrip`: đổi điều kiện `padded.length > n` thành `padded.length >= n && padded.length >= 16` vì độ dài 16 không thêm block đệm.
3. `CardServiceContract.multiChunkPhotoRoundTrips`: gán 2 byte cuối mảng ảnh ngẫu nhiên thành `FF D9` (đúng dấu kết thúc EOI của JPEG thật) để tránh trường hợp ngẫu nhiên 1/256 kết thúc bằng `0x00` bị `Padding.unpad` cắt mất, và đổi công thức kỳ vọng sang `((size + 15) / 16) * 16`.
4. Không có test nào bị xóa hay bỏ qua (`skipped = 0`).

## 5. Những gì CHƯA làm hoặc làm khác yêu cầu, và lý do

1. **Hiển thị "Chủ thẻ (từ server)" và "Trạng thái trên máy chủ" trong tab *Khóa / mở khóa thẻ* (`UnlockController`):**
   - Server chưa có endpoint `GET /api/cards/{cardId}` và Ràng buộc 4 yêu cầu không thêm endpoint mới nếu không thật cần; việc duyệt toàn bộ danh sách thành viên để gọi `GET /api/members/{id}` sẽ ghi tràn nhật ký `MEMBER_VIEW`.
   - Do đó `UnlockController` tra cứu chủ thẻ và trạng thái máy chủ dựa trên thành viên đang chọn ở tab **Thành viên** (`ctx.selectedMember()`). Nếu chưa chọn (hoặc chọn người khác), màn hình hiển thị hướng dẫn rõ để thủ thư chọn đúng chủ thẻ. Các nút **Khóa thẻ / Mở khóa thẻ / Đặt lại PIN** vẫn chạy bình thường với bất kỳ thẻ nào trên đầu đọc.
2. **Thông báo ở Kiosk khi thẻ bị `BLOCKED` vs `REVOKED`/`LOST` trên server:**
   - Server trả cùng mã lỗi `CARD_NOT_ACTIVE` cho cả `BLOCKED`, `LOST`, `REVOKED` (theo `API.md`, client không phân nhánh theo `detail`).
   - Để đáp ứng Phần 3c (*hiện "Thẻ đang bị khóa. Vui lòng gặp thủ thư."* khi bị từ chối vì `BLOCKED` trên server) mà không làm vỡ test cũ `CardFlowsTest.kioskAuthenticateCardRunsBeforePinAndRejectsRevokedCards` (kỳ vọng `CARD_INVALID_MESSAGE`), `KioskHomeController` ánh xạ `CARD_NOT_ACTIVE` sang `CardFlows.CARD_LOCKED_MESSAGE` (`"Thẻ đang bị khóa. Vui lòng gặp thủ thư."`), còn `CardFlows.authenticateCard` giữ nguyên `CARD_INVALID_MESSAGE` khi server trả lỗi.
3. **Chụp ảnh màn hình:**
   - 6 ảnh trong `lab/lab4/smart-card/screenshots/` được chụp bằng JavaFX `Scene.snapshot` với backend `FakeLibraryApi` + `FakeCardService` (ở độ phân giải thật của cửa sổ) thay vì chụp thủ công bằng chuột trên màn hình đang mở, nhằm đảm bảo reproducible và không cần tương tác tay.
4. **Không chạy Testcontainers của `:server:test`:** máy không có Docker (Ràng buộc 5); chỉ chạy `:server:compileJava :server:compileTestJava`.

## 6. Các chỗ còn nghi ngờ để Opus kiểm tra

1. **`RESET PIN` khi thẻ đang `locked == 1`:** trong `LibraryCardApplet.setPin` (dòng 279), tôi đặt `locked = 0` trong cùng `JCSystem` transaction với `pin.update` và `wrapPin`, vì `setPin` ngay sau đó gọi `pin.check(newPin)` để bật `pinOk` — nếu giữ `locked = 1` thì thẻ sẽ vừa `locked == 1` vừa `pinOk == true` (mâu thuẫn). Cần Opus xác nhận hành vi này khớp mong đợi khi thủ thư đặt lại PIN trên thẻ đang bị khóa.
2. **Cắt 0x00 cuối ở `Padding.unpad` cho ảnh:** an toàn tuyệt đối với JPEG hợp lệ (luôn kết thúc bằng `FF D9`), nhưng nếu sau này lưu định dạng nhị phân khác có thể kết thúc bằng byte `0x00` thì sẽ bị cắt mất byte cuối. Đã ghi rõ giả định JPEG `FF D9` trong `card-spec.md` §5.1.
3. **Kiểm tra trực quan ảnh chụp màn hình:** Opus nên xem qua 6 file PNG trong `lab/lab4/smart-card/screenshots/` để kiểm tra độ cân đối khoảng cách/cỡ chữ trên màn hình nhỏ (900x640), đặc biệt thanh sidebar 215px kết hợp với `SplitPane` trong `members.fxml` và `circulation.fxml`.
4. **JavaFX default Modena stylesheet:** `app.css` đã ghi đè màu phẳng cho toàn bộ control chính (`button`, `text-field`, `table-view`, `titled-pane`, `scroll-pane`, `dialog-pane`, `nav-button`), và không chứa `gradient`/`ladder(` ở bất kỳ file CSS/FXML nào của ứng dụng; tuy nhiên một vài control phụ chưa chạm tới (như `DatePicker` popup calendar hoặc `ScrollBar`) vẫn kế thừa một phần từ `modena.css` mặc định của JavaFX.

## 7. Opus duyệt và sửa (07/12/2026)

- Test khi nhận bàn giao: card 24, desktop 173, server unit 33, đều xanh. Applet đúng thiết kế: `SET LOCK` cần `adminOk`, mở khóa trong một transaction bằng `resetAndUnblock()` (giữ PIN cũ), khóa không trừ lượt thử, `ZERO_IV` dùng đúng cho hồ sơ và ảnh (kể cả nối CBC theo khối), không cấp phát ngoài constructor. `RESET PIN` trên thẻ đang khóa cũng mở khóa (mục 6.1): giữ nguyên, vì đó cũng là thao tác của thủ thư.
- Sửa mục 5.1: thêm `GET /api/cards/{cardId}` (API.md, `CardController`, `CardService.owner`, audit `CARD_VIEW`, chỉ LIBRARIAN/ADMIN). Tab **Khóa / mở khóa thẻ** tra chủ thẻ và trạng thái máy chủ theo mã thẻ trên đầu đọc, không phụ thuộc thành viên đang chọn ở tab khác.
- Sửa mục 5.2: kiosk nhận `CARD_NOT_ACTIVE` từ máy chủ (dùng chung cho BLOCKED, LOST, REVOKED) giờ báo "Thẻ đang bị khóa hoặc không còn hiệu lực. Vui lòng gặp thủ thư." thay vì nói chắc là "bị khóa". Thẻ bị khóa trên chip (GET STATUS) vẫn báo "Thẻ đang bị khóa".
- Sửa giao diện: tiêu đề `TitledPane` ("Đăng ký thành viên mới") bị class `.title` 22px của màn hình áp vào vì vùng tiêu đề của TitledPane cũng mang style class `title`; giới hạn lại 15px.
