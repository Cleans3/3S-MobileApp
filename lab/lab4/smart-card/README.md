07/12/2026 – Smart card: góp ý giảng viên lần 1

Tài liệu hướng dẫn chạy, demo 3 điểm giảng viên góp ý (khóa/mở khóa thẻ chủ động không bắt đổi PIN, bỏ chuỗi ngẫu nhiên trong IV/phần đệm, và giao diện desktop phẳng không gradient).

## 1. Lệnh chạy

- Kiểm thử thẻ và desktop + biên dịch server:
  ```powershell
  .\gradlew.bat :card:test :desktop:test
  .\gradlew.bat :server:compileJava :server:compileTestJava
  ```
- Chạy ứng dụng desktop không cần server (dữ liệu giả, thẻ ảo jCardSim):
  ```powershell
  # Màn chờ kiosk (mặc định)
  $env:SHELFTAP_API="fake"; $env:SHELFTAP_MODE="kiosk"; .\gradlew.bat :desktop:run
  # Màn đăng nhập thủ thư
  $env:SHELFTAP_API="fake"; $env:SHELFTAP_MODE="desk"; .\gradlew.bat :desktop:run
  ```
- Kiểm tra không có gradient / `ladder(` trong CSS và FXML:
  ```powershell
  Get-ChildItem desktop\src\main\resources -Recurse -Include *.css,*.fxml | Select-String -Pattern "gradient|ladder"
  ```
  (Không có kết quả; đồng thời có JUnit test `NoGradientStyleTest` tự động kiểm tra.)

## 2. Kịch bản demo khóa / mở khóa thẻ

### 2.1. Thẻ có mặt trên đầu đọc (chip + máy chủ)
1. Đăng nhập thủ thư → **Thành viên** → chọn thành viên → **Phát hành thẻ** (nhập PIN ví dụ `482913`).
2. Vào mục **Khóa / mở khóa thẻ** trên thanh điều hướng bên trái → bấm **Đọc lại thẻ**.
   - Khối trạng thái hiện: Mã thẻ, Chủ thẻ, Trạng thái máy chủ (`Đang dùng`), Trạng thái trên thẻ (`Hoạt động`), Số lần thử PIN (`3 / 3`).
3. Bấm **Khóa thẻ** → xác nhận.
   - Luồng chạy: C4 admin challenge-response → `SET LOCK 01` (`80 2A 01 00`) → `PUT /api/cards/{id}/status` (`BLOCKED`).
   - Trạng thái trên thẻ đổi thành `Thủ thư khóa` (bit `b4 = 1`), số lần thử vẫn là `3 / 3`.
4. Đăng xuất về màn chờ Kiosk → **Đặt thẻ vào**: kiosk hiện *"Thẻ đang bị khóa. Vui lòng gặp thủ thư."* và **không** hiện bàn phím PIN.
5. Đăng nhập thủ thư → **Khóa / mở khóa thẻ** → bấm **Mở khóa thẻ** → xác nhận (không hỏi PIN mới).
   - Luồng chạy: C4 admin auth → `SET LOCK 00` (`80 2A 00 00`, xóa `locked = 0` và `pin.resetAndUnblock()` trong một `JCSystem` transaction) → `PUT /api/cards/{id}/status` (`ACTIVE`).
6. Về Kiosk → **Đặt thẻ vào** → nhập **lại PIN cũ `482913`** → đăng nhập thành công, đọc đủ hồ sơ.
7. Thử sai PIN 3 lần → thẻ bị khóa (`Khóa do sai PIN`, `b4 = 0`, `0 / 3`) → thủ thư bấm **Mở khóa thẻ** (không đổi PIN) → PIN cũ `482913` dùng lại bình thường với `3 / 3` lượt thử.
8. Mục **Đặt lại PIN (khi quên PIN)** vẫn hoạt động riêng khi thành viên quên PIN cũ.

### 2.2. Thẻ vắng mặt (mất thẻ / thành viên không mang thẻ)
1. Thủ thư vào **Thành viên** → chọn thành viên → bảng **Thẻ đã phát hành**.
2. Trên thẻ `Đang dùng`, bấm **Khóa** → xác nhận (`PUT /api/cards/{id}/status` sang `BLOCKED`).
   - Nếu thẻ đó được đặt vào Kiosk, server từ chối ở bước xác thực thẻ C7 (`CARD_NOT_ACTIVE`), Kiosk báo *"Thẻ đang bị khóa. Vui lòng gặp thủ thư."* trước khi hỏi PIN.
3. Trên thẻ `Bị khóa`, bấm **Mở khóa** (`ACTIVE`) hoặc **Báo mất** (`LOST`). Thẻ `Báo mất` hoặc `Đã thu hồi` ẩn toàn bộ nút mở lại.

## 3. Cách chỉ IV cố định và đệm toàn `0x00` trong code

- `smart-card/card-spec.md` §2, §5.1, §6 và mục *"Thay đổi so với v1"*.
- `card/src/main/java/shelftap/card/LibraryCardApplet.java`:
  - `ZERO_IV` (dòng 67–69): mảng `static final` 16 byte `0x00`.
  - `profile = new byte[PROFILE_MAX]` (dòng 89): chỉ còn bản mã, bỏ 16 byte IV; bỏ hẳn mảng `photoIv`.
  - `readProfile` (dòng 385), `updateProfile` (dòng 395), `photoWrite` (dòng 429), `photoRead` (dòng 453): đều dùng `ZERO_IV` (ảnh ở offset > 0 vẫn nối CBC từ khối bản mã trước đó).
- `desktop/src/main/java/shelftap/desktop/card/Padding.java` & `ProfileTlv.java`: đệm toàn `0x00` đến bội số 16 byte (bội số 16 giữ nguyên), `ProfileTlv.decode` dừng ở tag `0x00`, ảnh JPEG kết thúc bằng `FF D9`.
- Test xác nhận: `LibraryCardAppletTest.profileCiphertextIsDeterministic` (đọc trực tiếp mảng `profile` trong EEPROM qua reflection, khẳng định ghi 2 lần ra cùng bản mã) và `PaddingTest` (độ dài 0, 15, 16, 17 và JPEG `FF D9`).

## 4. Ảnh chụp màn hình giao diện mới (phẳng, không gradient)

Lưu trong `lab/lab4/smart-card/screenshots/`:
- `kiosk-home.png` – Màn chờ Kiosk tự phục vụ (biểu tượng thẻ SVG phẳng, thẻ trắng trung tâm, thanh giả lập ở đáy).
- `kiosk-member.png` – Màn thành viên Kiosk (thẻ hồ sơ, 3 thẻ chỉ số Ví / Tiền phạt / Mượn-trả, bảng sách đang mượn và khoản phạt).
- `login.png` – Màn đăng nhập thủ thư.
- `desk-members.png` – Màn thủ thư (thanh điều hướng bên trái, danh sách & chi tiết thành viên, chip trạng thái, nút Khóa / Mở khóa / Báo mất trên bảng thẻ).
- `desk-unlock.png` – Màn **Khóa / mở khóa thẻ** (trạng thái thẻ trên đầu đọc, nút Khóa thẻ / Mở khóa thẻ không đổi PIN, khối Đặt lại PIN khi quên).
- `desk-circulation.png` – Màn **Mượn / trả** tại quầy.
