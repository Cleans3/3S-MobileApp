# Kiểm tra tiến độ lần 1, Thẻ thông minh (05/12/2026)

- **Ngày:** 05/12/2026 (hạn kiểm tra tiến độ lần 1)
- **Môn:** Thẻ thông minh (thư mục này, `smart-card/`)
- **Tài liệu kèm theo:** bản mô tả bài toán `smart-card/mo-ta-bai-toan.md` (bản Word: `smart-card/mo-ta-bai-toan.docx`), hợp đồng lệnh thẻ `smart-card/card-spec.md`, API `server/API.md`
- **Thành phần chạy:** applet `card/` (chạy trong jCardSim), ứng dụng desktop JavaFX `desktop/`, server Spring Boot `server/`, PostgreSQL

## 1. Mục tiêu lần kiểm tra 1

Bốn yêu cầu tối thiểu của môn, cộng với cơ sở dữ liệu mà nhóm muốn có ngay từ lần 1:

| # | Yêu cầu | Phần làm | Chỗ xem khi demo |
|---|---|---|---|
| 1 | Có giao diện phần mềm trên máy tính | Ứng dụng desktop JavaFX `desktop/` | Các tab Thủ thư và Kiosk |
| 2 | Có bản mô tả bài toán, chi tiết từng chức năng | `smart-card/mo-ta-bai-toan.md` và bản Word | Mục 5 (C1 đến C10) và mục 7 của tài liệu |
| 3 | Tạo, đổi và kiểm tra mã PIN, có giới hạn số lần nhập sai | Applet: `OwnerPIN(3, 6)`, sai 3 lần thì khóa, mở khóa bằng khóa quản trị | Phát hành thẻ, Kiosk (Phiên thẻ, Đổi PIN), Mở khóa / đặt lại PIN |
| 4 | Lưu được thông tin lên thẻ | Hồ sơ TLV và ảnh JPEG, mã hóa AES trên thẻ | Kiosk hiện hồ sơ và ảnh đọc từ thẻ; Sửa hồ sơ trên thẻ |
| + | Cơ sở dữ liệu | PostgreSQL, lược đồ `server/src/main/resources/db/migration/V1__schema.sql` | Bảng `member`, `card`, `audit_log` trong `psql` hoặc pgAdmin |

Ứng dụng desktop không nối thẳng vào cơ sở dữ liệu. Nó gọi server qua HTTPS/REST, server ghi PostgreSQL. PIN không được lưu trong cơ sở dữ liệu.

## 2. Chuẩn bị môi trường

Làm một lần trên máy demo.

1. **JDK 21.** Kiểm tra bằng `java -version`. Gradle chạy qua wrapper (`./gradlew` hoặc `.\gradlew.bat`), không cần cài riêng.
2. **PostgreSQL cài trực tiếp** (máy này không có Docker). Trên máy demo là PostgreSQL 18 ở `E:\PostgreSQL\18`, chạy dưới dạng Windows service; `psql.exe` nằm trong `E:\PostgreSQL\18\bin`. Kiểm tra service đang chạy:

   ```powershell
   Get-Service postgresql*
   ```

3. **File bí mật `server/.env`.** Chép từ mẫu rồi điền mọi giá trị (mỗi giá trị tạo bằng `openssl rand -base64 32`). File này nằm trong `.gitignore`, không bao giờ commit.

   ```bash
   cp server/.env.example server/.env
   ```

   Các biến kết nối cơ sở dữ liệu có giá trị mặc định khớp với bước 4 (`jdbc:postgresql://localhost:5432/shelftap`, user `shelftap`), nên chỉ cần điền `SHELFTAP_DB_PASSWORD`.

4. **Tạo role và database `shelftap`** bằng tài khoản quản trị `postgres`. Mật khẩu của role phải trùng với `SHELFTAP_DB_PASSWORD` trong `server/.env`:

   ```powershell
   & "E:\PostgreSQL\18\bin\psql.exe" -U postgres -c "CREATE ROLE shelftap LOGIN PASSWORD 'mật-khẩu-giống-SHELFTAP_DB_PASSWORD';"
   & "E:\PostgreSQL\18\bin\psql.exe" -U postgres -c "CREATE DATABASE shelftap OWNER shelftap ENCODING 'UTF8';"
   ```

   Database phải thuộc role `shelftap`, vì Flyway tạo bảng và trigger của `audit_log` bằng role đó. Flyway tự tạo bảng khi server khởi động lần đầu.

5. **Chứng chỉ TLS dev** (tự ký, cho `https://localhost:8443`). Chạy trong Git Bash, sau khi đã nạp `server/.env`:

   ```bash
   cd server
   set -a; . ./.env; set +a
   scripts/dev-tls.sh        # tạo dev-tls/shelftap-dev.p12 (cho server) và dev-tls/shelftap-dev.crt (cho desktop)
   ```

   Desktop tự tìm `server/dev-tls/shelftap-dev.crt` khi chạy từ thư mục gốc repo, và chỉ tin thêm đúng chứng chỉ đó (không tắt kiểm tra TLS).

**Mật khẩu thủ thư dev:** tên đăng nhập là `librarian`, mật khẩu là giá trị `SHELFTAP_DEV_LIBRARIAN_PASSWORD` trong `server/.env` trên máy demo. Không ghi mật khẩu này vào tài liệu, slide hay ảnh chụp.

## 3. Lệnh chạy

Mở hai cửa sổ terminal ở thư mục gốc repo (`E:\3S-MobileApp`): một cho server, một cho desktop.

### PowerShell

```powershell
# Cửa sổ 1: nạp server/.env vào biến môi trường, rồi chạy server ở profile dev
Get-Content server\.env | Where-Object { $_ -match '^\s*[A-Z_]+=' } | ForEach-Object {
    $k, $v = $_ -split '=', 2
    Set-Item "env:$($k.Trim())" $v.Trim()
}
.\gradlew.bat :server:bootRun "--args=--spring.profiles.active=dev"

# Cửa sổ 2: ứng dụng desktop (thẻ giả lập jCardSim, server thật)
.\gradlew.bat :desktop:run
```

### Git Bash

```bash
# Cửa sổ 1
set -a; . server/.env; set +a
./gradlew :server:bootRun --args='--spring.profiles.active=dev'

# Cửa sổ 2
./gradlew :desktop:run
```

Server sẵn sàng khi log báo Tomcat đã chạy ở cổng 8443 (`Tomcat started on port 8443 ...`). Kiểm tra nhanh:

```bash
curl --cacert server/dev-tls/shelftap-dev.crt 'https://localhost:8443/api/titles?size=2'
```

### Chọn chế độ chạy của desktop

Mỗi thiết lập là một biến môi trường (hoặc system property `-Dshelftap....` truyền qua Gradle):

| Biến | Giá trị | Ý nghĩa |
|---|---|---|
| `SHELFTAP_CARD` | `sim` (mặc định) | Applet thật chạy trong jCardSim |
| | `pcsc` | Đầu đọc thật qua PC/SC (`SHELFTAP_CARD_READER` lọc theo tên đầu đọc). Chưa thử với thẻ thật |
| | `fake` | Thẻ giả trong bộ nhớ, không chạy applet |
| `SHELFTAP_API` | `http` (mặc định) | Gọi server thật |
| | `fake` | Server giả trong bộ nhớ, không cần PostgreSQL hay server |
| `SHELFTAP_API_URL` | mặc định `https://localhost:8443` | Địa chỉ server, chỉ nhận `https` |
| `SHELFTAP_API_CERT` | mặc định `server/dev-tls/shelftap-dev.crt` | Chứng chỉ PEM thêm vào danh sách tin cậy |

**Tập giao diện không cần server** (chỉ để luyện thao tác, không có dữ liệu trong PostgreSQL):

```powershell
$env:SHELFTAP_API = "fake"; .\gradlew.bat :desktop:run
```

```bash
SHELFTAP_API=fake ./gradlew :desktop:run
```

Nhớ bỏ biến này (`Remove-Item env:SHELFTAP_API` trong PowerShell) trước khi demo thật.

## 4. Kịch bản demo

Trước khi demo: server đang chạy ở profile `dev`, desktop đang chạy với `SHELFTAP_CARD=sim` và `SHELFTAP_API=http` (mặc định), và có sẵn một cửa sổ `psql`:

```powershell
& "E:\PostgreSQL\18\bin\psql.exe" -h localhost -U shelftap -d shelftap
```

Tên nút và tab dưới đây đúng như trên giao diện. Thanh trên cùng của khung chính có nút **Rút thẻ / cắm lại**, **Thẻ trắng mới** và **Đăng xuất**, cùng dòng trạng thái thẻ (ví dụ "Số thẻ ... · Đang dùng · còn 3 lần thử").

| Bước | Thao tác | Kết quả phải thấy |
|---|---|---|
| 1. Đăng nhập thủ thư | Màn **Đăng nhập thủ thư**: nhập tên `librarian` và một mật khẩu sai, bấm **Đăng nhập**. Sau đó nhập đúng mật khẩu | Sai: thông báo lỗi chung, không nói sai tên hay sai mật khẩu. Đúng: vào khung chính, hiện tên thủ thư. `audit_log` có dòng `STAFF_LOGIN` |
| 2. Đăng ký thành viên | Tab **Thủ thư** → **Thành viên**, khung **Đăng ký thành viên mới**: điền Họ tên, Email, Ngày sinh (`dd/MM/yyyy`), CCCD (12 số), Số điện thoại, Loại thành viên, Mật khẩu ban đầu, bấm **Đăng ký** | Thành viên mới hiện trong danh sách. Bảng `member` có dòng mới; `audit_log` có `MEMBER_REGISTER` |
| 3. Phát hành thẻ | Bấm **Thẻ trắng mới**. Tab **Phát hành thẻ**: tìm và chọn thành viên ở bước 2, **Chọn ảnh...**, thành viên tự nhập PIN `123456` rồi bấm **Phát hành thẻ**; sau đó nhập PIN `482913` hai lần và bấm lại | `123456` bị từ chối ngay trên desktop, không gửi xuống thẻ. `482913` được nhận; thanh trạng thái hiện số thẻ, "Đang dùng · còn 3 lần thử". Bảng `card` có dòng `ACTIVE`; `audit_log` có `CARD_ISSUE` |
| 4. Kiosk: sai PIN 3 lần | Tab **Kiosk** → **Phiên thẻ**: nhập PIN sai, bấm **OK**, lặp lại 3 lần | Lần lượt "Sai PIN, còn 2 lần", "Sai PIN, còn 1 lần", rồi "Thẻ bị khóa, gặp thủ thư." Thanh trạng thái báo "BỊ KHÓA". Bảng `card` chuyển sang `BLOCKED`; `audit_log` có `CARD_STATUS` |
| 5. Thủ thư mở khóa | Tab **Thủ thư** → **Mở khóa / đặt lại PIN**: (thủ thư kiểm tra CCCD) thành viên nhập PIN mới hai lần, bấm **Mở khóa và đặt PIN mới** | Thông báo "Đã mở khóa thẻ ... Số lần thử đã về 3". Bảng `card` về `ACTIVE`; `audit_log` có `CARD_ADMIN_AUTH` (server tính phản hồi đăng nhập admin) và `CARD_STATUS` |
| 6. Kiosk: PIN đúng | **Kiosk** → **Phiên thẻ**: nhập PIN mới ở bước 5, bấm **OK** | "PIN đúng. Xin chào!", khung **Hồ sơ trên thẻ** hiện Mã thành viên, Họ tên, Ngày sinh, CCCD, Số điện thoại, Loại thành viên, Hạn thẻ và ảnh. Có thể đối chiếu thêm ở **Thủ thư** → **Sửa hồ sơ trên thẻ** → **Đọc hồ sơ trên thẻ** (cột Trên thẻ / Trong CSDL / Khớp) |
| 7. Đổi PIN | **Kiosk** → **Đổi PIN**: nhập PIN cũ, PIN mới, nhập lại PIN mới, bấm **Đổi PIN**. Quay lại **Phiên thẻ**, thử PIN cũ rồi PIN mới | PIN cũ bị từ chối ("còn x lần"), PIN mới được chấp nhận |
| 8. Rút thẻ, cắm lại | Bấm **Rút thẻ / cắm lại** (hoặc **Kết thúc phiên (rút thẻ)** ở kiosk), rồi thử đọc hồ sơ | Phải nhập lại PIN trước khi đọc được hồ sơ |
| 9. Xem cơ sở dữ liệu | Chạy các câu lệnh ở mục 5 trong `psql` hoặc pgAdmin | Giảng viên thấy dữ liệu của bước 2 đến 7, và không có cột nào chứa PIN |

## 5. Câu lệnh xem cơ sở dữ liệu

Chạy trong `psql` (đã kết nối ở mục 4) hoặc Query Tool của pgAdmin, database `shelftap`. Tên cột lấy từ `V1__schema.sql`.

```sql
-- Tài khoản thủ thư (chỉ có hash Argon2id, không có mật khẩu)
select username, role, active, created_at from staff;

-- Thành viên mới nhất
select id, full_name, email, cccd, member_type, status, created_at
from member order by created_at desc limit 5;

-- Thẻ đã phát hành và trạng thái
select card_id, member_id, status, issued_at
from card order by issued_at desc limit 5;

-- Thẻ kèm tên chủ thẻ
select c.card_id, m.full_name, c.status, c.issued_at
from card c join member m on m.id = c.member_id
order by c.issued_at desc limit 5;

-- Nhật ký (chỉ ghi thêm, không sửa hay xóa được)
select id, at, actor_type, actor_id, action, target, outcome
from audit_log order by id desc limit 20;

-- Chỉ các sự kiện của phần thẻ
select id, at, action, target, outcome
from audit_log
where action in ('STAFF_LOGIN', 'MEMBER_REGISTER', 'CARD_ISSUE', 'CARD_STATUS', 'CARD_ADMIN_AUTH')
order by id desc limit 20;
```

### Kiểm tra không có cột PIN

```sql
select table_name, column_name
from information_schema.columns
where table_schema = 'public' and column_name ilike '%pin%';
```

Kết quả phải là `(0 rows)`. PIN chỉ nằm trong applet (`OwnerPIN`), không đi qua server và không có trong bất kỳ bảng nào.

Có thể cho thấy thêm `audit_log` không sửa được (trigger `audit_log_no_change`):

```sql
delete from audit_log where id = 1;   -- phải báo lỗi: audit_log is append-only
```

## 6. Hạn chế đã biết (lần 1)

- **Thẻ giả lập chỉ sống khi ứng dụng đang chạy.** jCardSim giữ thẻ trong bộ nhớ, nên tắt desktop là mất thẻ, trong khi server vẫn giữ dòng `card` của nó. Sau khi khởi động lại ứng dụng, bấm **Thẻ trắng mới** và phát hành thẻ mới cho thành viên. Trong buổi demo, không tắt desktop giữa các bước 3 đến 8.
- **Chưa có thẻ thật.** Toàn bộ demo chạy applet trong jCardSim. `SmartcardioCardService` (`SHELFTAP_CARD=pcsc`) mới biên dịch được, chưa thử với đầu đọc và thẻ thật. Chưa build file CAP (cần Oracle Java Card SDK và ant-javacard).
- **Test của server cần Docker.** `./gradlew :server:test` dùng Testcontainers để dựng PostgreSQL riêng; máy demo không cài Docker nên không chạy được bộ test này. `./gradlew :card:test :desktop:test` chạy được không cần Docker.
- **Khóa quản trị không còn đi qua desktop (đã sửa 02/12/2026).** Lần chạy thử ngày 29/11 dùng `POST /api/cards/{cardId}/admin-key`, server trả `K_admin` về desktop mỗi lần mở khóa. Nay desktop đi đúng thiết kế admin-response của `smart-card/card-spec.md` §5.1: desktop gửi thử thách của thẻ lên `POST /api/cards/{cardId}/admin-response`, server tự tính phản hồi, `K_admin` chỉ qua desktop một lần khi phát hành (§8). Dòng `audit_log` của bước mở khóa nay là `CARD_ADMIN_AUTH`.
- **Đăng nhập bằng thẻ (C7) chưa demo.** Khóa công khai của thẻ đã được đăng ký lên server khi phát hành, nhưng màn kiosk chưa xác thực thẻ bằng RSA (lần 2).
- Các tab **Mượn / trả**, **Danh mục sách**, **Báo cáo** mới là khung tĩnh ("Sẽ làm ở lần kiểm tra sau").

## 7. Kết quả chạy thử

Lần chạy tự động ngày 29/11/2026 trên máy phát triển, commit `2fb140e` (nhánh `smartcard-lan1`).
- **Cách chạy:** server profile `dev` trên một cụm PostgreSQL 18 tạm ở cổng 5433, vì role `shelftap` trên bản cài 5432 chưa khớp mật khẩu.
- **Bước 1 đến 8:** một chương trình nhỏ gọi đúng `CardFlows`, `HttpLibraryApi` và `JcardsimCardService` mà giao diện dùng, qua HTTPS thật tới server.
- **Giao diện:** `./gradlew :desktop:run` mở được với server thật, không có lỗi. Chưa bấm tay qua từng màn hình; việc này cần làm khi tập demo.

| Bước | Kết quả | Ghi chú |
|---|---|---|
| 1. Đăng nhập thủ thư | Đạt | Sai mật khẩu và sai tên cho cùng thông báo "Tên đăng nhập hoặc mật khẩu không đúng." `audit_log` có `STAFF_LOGIN` FAILED và OK |
| 2. Đăng ký thành viên | Đạt | Dòng mới trong `member`, `audit_log` có `MEMBER_REGISTER` |
| 3. Phát hành thẻ | Đạt | `123456` bị từ chối ("dãy số liên tiếp"). `482913` phát hành được; ảnh 7043 byte. `card` có dòng `ACTIVE` kèm khóa công khai; `audit_log` có `CARD_ISSUE`, `CARD_KEY` |
| 4. Kiosk: sai PIN 3 lần | Đạt | "Sai PIN, còn 2 lần", "Sai PIN, còn 1 lần", "Thẻ bị khóa...". `card` chuyển `BLOCKED`, `audit_log` có `CARD_STATUS` BLOCKED |
| 5. Thủ thư mở khóa | Đạt | Số lần thử về 3, `card` về `ACTIVE`, `audit_log` có `CARD_ADMIN_KEY` và `CARD_STATUS` ACTIVE (chạy thử 29/11, trước khi chuyển sang admin-response; nay dòng này là `CARD_ADMIN_AUTH`) |
| 6. Kiosk: PIN đúng | Đạt | Hồ sơ trên thẻ khớp cơ sở dữ liệu ở mọi trường; ảnh đọc lại giống hệt ảnh đã ghi |
| 7. Đổi PIN | Đạt | PIN cũ bị từ chối ("còn 2 lần"), PIN mới được nhận |
| 8. Rút thẻ, cắm lại | Đạt | `pinOk` về false; đọc hồ sơ khi chưa nhập PIN bị từ chối (6982) |
| 9. Xem cơ sở dữ liệu | Đạt | Truy vấn `member`, `card`, `audit_log` bằng `psql` |
| Kiểm tra không có cột PIN | Đạt | 0 dòng |
| `./gradlew :card:test :desktop:test` | Đạt | card 17, desktop 117 test, không lỗi |
| `./gradlew :server:test` | Chưa chạy | Máy không có Docker; test mới chỉ biên dịch được |
