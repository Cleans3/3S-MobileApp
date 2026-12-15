# ShelfTap: mô tả bài toán và thiết kế (kiểm tra tiến độ lần 1)

- **Môn:** Phát triển ứng dụng thẻ thông minh
- **Phiên bản:** 02/12/2026 (C4 chuyển sang admin-response, tìm theo số điện thoại phải đúng cả số), viết cho buổi kiểm tra lần 1
- **Nguồn:** `SPEC.md`, `smart-card/card-spec.md`, `smart-card/requirements.md`, `server/API.md`, `server/src/main/resources/db/migration/V1__schema.sql`, `security/README.md`. Khi tài liệu này và các file nguồn khác nhau, file nguồn đúng.

---

## 1. Bài toán và ý tưởng

**Bài toán.** Một thư viện cần quản lý thành viên, thẻ thư viện, sách và việc mượn trả. Ở quầy, thủ thư cần nhận ra thành viên nhanh và chắc chắn: đúng người, đúng thẻ, thẻ còn hiệu lực. Thành viên cũng cần tự phục vụ ở kiosk mà không phải xếp hàng.

**Ý tưởng.** ShelfTap là hệ thống thư viện thông minh, trong đó **thẻ thư viện là một thẻ Java Card**. Thẻ chứa hồ sơ và ảnh của thành viên, được bảo vệ bằng mã PIN. Ứng dụng desktop JavaFX ở quầy thủ thư và kiosk đọc thẻ qua đầu đọc USB. Server là nơi lưu dữ liệu gốc và là nơi duy nhất quyết định nghiệp vụ (`SPEC.md` §2).

**Vì sao dùng thẻ thông minh mà không dùng thẻ từ hay mã vạch:**

| Nhu cầu | Thẻ thông minh đáp ứng thế nào |
|---|---|
| Chỉ chủ thẻ mới dùng được thẻ | PIN 6 chữ số được kiểm tra **ngay trên chip**; sai 3 lần thì thẻ tự khóa (`OwnerPIN`). |
| Nhận diện thành viên không cần mạng | Hồ sơ và ảnh nằm trên thẻ, đọc được sau khi nhập đúng PIN. Khi thẻ và server khác nhau, server thắng và quầy ghi lại thẻ (`SPEC.md` §3.1). |
| Dữ liệu cá nhân trên thẻ không bị đọc trộm | Hồ sơ và ảnh được mã hóa AES-128 bằng khóa dữ liệu chỉ nằm trong chip (`card-spec.md` §2). |
| Không làm giả được thẻ | Thẻ có cặp khóa RSA-2048 sinh trên chip; khóa bí mật không bao giờ rời thẻ. Server kiểm tra chữ ký của thẻ (C7, lần 2). |
| Thủ thư mở khóa được thẻ mà không biết PIN cũ | Mỗi thẻ có một khóa admin riêng, server dẫn xuất từ khóa chủ `K_master` (C4). |

Thẻ thông thường (MIFARE Classic, NTAG) không chạy được applet nên không làm được các việc trên (`SPEC.md` §2.1). Thẻ không lưu khoản mượn và **không lưu tiền** (`SPEC.md` §2, §8): số dư ví nằm ở server, xem §7 và §8.5.

## 2. Tác nhân

| Tác nhân | Ở đâu | Làm gì |
|---|---|---|
| **Thành viên** | Quầy, kiosk, ứng dụng Android | Giữ thẻ, tự đặt PIN khi phát hành, nhập PIN ở kiosk, đổi PIN, mượn và trả sách |
| **Thủ thư** (`LIBRARIAN`) | Ứng dụng desktop, chế độ thủ thư | Đăng ký thành viên, phát hành thẻ, mở khóa và đặt lại PIN, sửa hồ sơ trên thẻ, mượn/trả tại quầy |
| **Quản trị** (`ADMIN`) | Ứng dụng desktop | Quản lý tài khoản thủ thư, chính sách mượn, khóa của thẻ |
| **Cổng / kiosk** | Kiosk tự phục vụ (desktop, chế độ kiosk); cổng an ninh (giả lập) | Kiosk mở phiên thẻ cho thành viên. Cổng chỉ hỏi server một sách có đang được mượn không (`GET /api/gate/{tagId}`) |
| **Server** | Spring Boot + PostgreSQL | Lưu dữ liệu gốc, giữ khóa chủ `K_master`, quyết định mọi nghiệp vụ, ghi nhật ký kiểm toán |

Vai trò `LIBRARIAN` và `ADMIN` lấy từ cột `staff.role`. Thành viên không tự đăng ký; thủ thư tạo tài khoản sau khi kiểm tra giấy tờ (`SPEC.md` §9, quyết định 16/11).

## 3. Kiến trúc

```mermaid
flowchart LR
    Card["Thẻ Java Card<br/>applet LibraryCardApplet<br/>(lần 1: jCardSim)"]
    Desktop["Ứng dụng desktop JavaFX<br/>chế độ Thủ thư + Kiosk"]
    Server["Server Spring Boot<br/>REST API, quyết định nghiệp vụ"]
    DB[("PostgreSQL<br/>Flyway V1 schema, V2 wallet")]
    Android["Ứng dụng Android<br/>(thành viên)"]

    Card <-- "APDU (đầu đọc tiếp xúc USB)" --> Desktop
    Desktop -- "HTTPS / REST (JSON, JWT)" --> Server
    Android -- "HTTPS / REST" --> Server
    Card <-. "NFC: chỉ C7, C8" .-> Android
    Server --> DB
```

Các nguyên tắc kiến trúc:

- **Desktop không bao giờ nối JDBC thẳng vào cơ sở dữ liệu.** Mọi thao tác đi qua REST API trong `server/API.md`. Server là nơi duy nhất quyết định nghiệp vụ; desktop và Android chỉ gửi yêu cầu (`SPEC.md` §2).
- **Hợp đồng giữa các phần được ghi thành văn bản:** thẻ ↔ host là `smart-card/card-spec.md`; client ↔ server là `server/API.md`. Đổi API thì sửa `API.md` trước.
- **Chỉ HTTPS** (cổng 8443, TLS 1.2+). Ứng dụng desktop chỉ tin thêm đúng chứng chỉ tự ký của server dev, không tắt kiểm tra TLS.
- **Trong desktop, lớp thẻ nằm sau một interface hẹp** `CardService` (C1 đến C10). Lần 1 cài bằng jCardSim (`JcardsimCardService`); khi có thẻ thật thì đổi sang `javax.smartcardio` (`SmartcardioCardService`) mà giao diện không phải sửa. Lớp gọi server nằm sau interface `LibraryApi`.
- **Qua NFC, applet chỉ nhận SELECT, GET STATUS, GET PUBLIC KEY và AUTHENTICATE**; mọi lệnh khác trả `6986` (`card-spec.md` §4). Điện thoại không bao giờ đọc hồ sơ hay thử PIN.

Thành phần phần mềm:

| Thành phần | Công nghệ | Trạng thái |
|---|---|---|
| `card/` | Java Card 2.2.2, applet `shelftap.card.LibraryCardApplet`, test bằng jCardSim 2.2.2 | Đã xong C1 đến C10, 17 test |
| `desktop/` | Java 21 + JavaFX 21, jCardSim, `java.net.http` + Jackson | Đang làm cho lần 1 |
| `server/` | Spring Boot, PostgreSQL 17, Flyway | Đã có API cho thủ thư, đang thêm API mới |
| `android/` | Kotlin + Jetpack Compose | Có bản khung, ngoài phạm vi môn thẻ |

## 4. Thẻ lưu những gì

Theo `SPEC.md` §3.1 và `card-spec.md` §2, §4, §6:

| Dữ liệu | Kích thước | Lưu thế nào | Ai đọc được |
|---|---|---|---|
| `cardId` (số thẻ) | 8 byte | Rõ | Luôn đọc được (GET STATUS) |
| Trạng thái thẻ `state` | 1 byte | Rõ: `00` BLANK, `01` ACTIVE. "Bị khóa" không phải trạng thái riêng: là ACTIVE với 0 lần thử, GET STATUS báo `02` | Luôn đọc được |
| Đối tượng PIN | `OwnerPIN(3, 6)` | Bộ đếm lần thử lưu bền, giảm trước khi so sánh | Không bao giờ đọc được |
| `salt` | 16 byte | Rõ, sinh ngẫu nhiên khi phát hành | Không có lệnh đọc |
| Khóa dữ liệu `DK` (AES-128) | 16 byte | Chỉ lưu dạng bọc hai lần: `wrapPin = AES-ECB(KEK_pin, DK)` và `wrapAdmin = AES-ECB(K_admin, DK)`, với `KEK_pin` = 16 byte đầu của `SHA-256(salt ‖ PIN)` | Không bao giờ rời thẻ; chỉ được mở bọc vào RAM tạm sau khi đúng PIN hoặc đăng nhập admin, xóa khi SELECT/deselect |
| Khóa admin `K_admin` | 16 byte | Khóa AES lưu bền, ghi khi phát hành | Không bao giờ đọc được |
| Hồ sơ (TLV, bảng dưới) | ≤ 192 byte sau đệm | `IV ‖ AES-128-CBC(DK, IV, dữ liệu)`, IV mới mỗi lần ghi | Sau khi đúng PIN (C5) |
| Ảnh thành viên (JPEG) | ≤ 8191 byte, đệm lên ≤ 8192 (khoảng 8 KB) | AES-128-CBC bằng `DK` | Sau khi đúng PIN (C10) |
| Cặp khóa RSA-2048 | | Sinh trên chip khi phát hành; khóa bí mật không rời thẻ | Khóa công khai luôn đọc được (C7, GET PUBLIC KEY) |

**Hồ sơ TLV** (`card-spec.md` §6; thẻ không phân tích TLV, chỉ mã hóa và lưu):

| Tag | Trường | Định dạng | Tối đa (byte) | Lấy từ CSDL |
|---|---|---|---|---|
| `01` | Mã thành viên | ASCII | 16 | 16 ký tự đầu của `member.id` |
| `02` | Họ tên | UTF-8 | 64 | `member.full_name` |
| `03` | Ngày sinh | ASCII `YYYYMMDD` | 8 | `member.date_of_birth` |
| `04` | Số CCCD | chữ số ASCII | 12 | `member.cccd` |
| `05` | Số điện thoại | ASCII | 15 | `member.phone` |
| `06` | Loại thành viên | 1 byte: `01` sinh viên, `02` cán bộ, `03` công chúng | 1 | `member.member_type` (`STUDENT`/`STAFF`/`PUBLIC`) |
| `07` | Hạn thẻ | ASCII `YYYYMMDD` | 8 | Không có cột tương ứng (xem ghi chú ở §8.3) |

Trường hợp xấu nhất là 138 byte, 144 byte sau khi đệm, vừa giới hạn 192 byte. Đệm theo ISO/IEC 7816-4: thêm `80` rồi `00` cho đến bội số của 16.

**Cái gì được mã hóa:** hồ sơ và ảnh (bằng `DK`), và chính `DK` (bọc bằng `KEK_pin` và `K_admin`). **Cái gì để rõ:** `cardId`, trạng thái, `salt`, khóa công khai RSA. PIN và `K_admin` nằm trong đối tượng khóa của chip, không có lệnh nào đọc ra.

> Theo lộ trình (`card-spec.md` §10), lần 1 chỉ yêu cầu lưu hồ sơ và ảnh dạng rõ; mã hóa AES thuộc lần 2. Applet trong `card/` đã cài đủ cả lần 1 và lần 2, nên dữ liệu trên thẻ đã được mã hóa ngay từ bây giờ. Giao thức lệnh không đổi giữa các lần.

## 5. Bảng chức năng C1 đến C10

Mọi lệnh dùng short APDU, CLA `80` (SELECT dùng `00`). Applet AID là `F0 53 48 45 4C 46 54 41 50 01`. Cột "Điều kiện": `P` = đã đúng PIN trong phiên, `A` = đã đăng nhập admin trong phiên, `P|A` = một trong hai. Nguồn: `card-spec.md` §5 và §5.1.

| C# | Lệnh | CLA INS P1 P2 | Dữ liệu vào | Dữ liệu ra | Điều kiện | Bảo mật |
|---|---|---|---|---|---|---|
| – | SELECT | `00 A4 04 00` | AID applet | – | – | Xóa cờ phiên `pinOk`, `adminOk` và `DK` trong RAM |
| C8 | GET STATUS | `80 50 00 00` | – | 13 byte: `cardId`(8) ‖ `state`(1) ‖ `triesLeft`(1) ‖ `flags`(1) ‖ `photoLen`(2) | – | Không lộ dữ liệu cá nhân |
| C1 | ISSUE | `80 10 00 00` | 30 byte: `cardId`(8) ‖ `PIN`(6) ‖ `K_admin`(16) | – | Trạng thái `BLANK` | Chỉ chạy một lần (trả `6985` khi đã ACTIVE). Sinh `salt`, `DK`, hai bản bọc, cặp khóa RSA; xác thực luôn PIN mới để ghi hồ sơ và ảnh trong cùng phiên |
| C2 | VERIFY PIN | `80 20 00 00` | 6 byte: PIN | – | Trạng thái `ACTIVE` | Trả `9000`, `63Cx` (còn x lần) hoặc `6983` (đã khóa). Đúng thì mở bọc `DK` |
| C3 | CHANGE PIN | `80 22 00 00` | 12 byte: PIN cũ ‖ PIN mới | – | – (PIN cũ được kiểm tra và tính là một lần thử) | Bọc lại `DK` và cập nhật PIN trong một giao dịch `JCSystem` |
| C4 | GET CHALLENGE | `80 24 00 00` | – | 16 byte thách thức ngẫu nhiên, dùng một lần | Trạng thái `ACTIVE` | |
| C4 | ADMIN AUTH | `80 26 00 00` | 16 byte: `AES-128-ECB(K_admin, challenge)` | – | Có thách thức đang chờ | So sánh thời gian hằng; thách thức bị hủy dù đúng hay sai. Sai trả `6982`. Đúng thì đặt `adminOk`, mở bọc `DK` từ `wrapAdmin` |
| C4 | RESET PIN | `80 28 00 00` | 6 byte: PIN mới | – | `A` | Đặt PIN mới, bộ đếm về 3, bọc lại `wrapPin` trong một giao dịch |
| C5 | READ PROFILE | `80 30 00 00` | – | Hồ sơ đã đệm, ≤ 192 byte | `P` | Giải mã trên thẻ. Chưa có hồ sơ: `6A88` |
| C6 | UPDATE PROFILE | `80 32 00 00` | Hồ sơ đã đệm, 16–192 byte, bội số 16 | – | `P\|A` | Mã hóa lại bằng IV mới |
| C9 | PHOTO BEGIN | `80 40 00 00` | 2 byte: độ dài đã đệm `L` (16–8192, bội số 16) | – | `P\|A` | Xóa ảnh cũ, chọn IV mới |
| C9 | PHOTO WRITE | `80 42 offH offL` | Khúc 16–240 byte, bội số 16 | – | `P\|A` | Ghi đúng thứ tự: `offset` phải bằng số byte đã ghi (sai: `6B00`) |
| C10 | PHOTO READ | `80 44 offH offL` | – (Le = `F0`) | `min(240, L − offset)` byte | `P` | Ảnh phải đủ (sai: `6985`) |
| C7 | AUTHENTICATE | `80 60 00 00` | 32 byte nonce | Byte 0–127 của chữ ký | Trạng thái `ACTIVE` | Ký `SHA-256(cardId ‖ nonce)` bằng RSA-2048 (PKCS#1 v1.5). Không cần PIN |
| C7 | AUTHENTICATE (phần 2) | `80 60 01 00` | – | Byte 128–255 của chữ ký | Ngay sau phần 1 | |
| C7 | GET PUBLIC KEY | `80 62 P1 00` | – | `P1=00`: modulus byte 0–127; `01`: byte 128–255; `02`: số mũ (3 byte) | Đã sinh khóa | |

`flags`: b0 `pinOk`, b1 `adminOk`, b2 đã có cặp khóa, b3 ảnh đã ghi đủ.

Mã trạng thái (`card-spec.md` §7) và thông báo tiếng Việt mà ứng dụng desktop hiển thị:

| SW | Ý nghĩa |
|---|---|
| `9000` | Thành công |
| `63Cx` | Sai PIN, còn `x` lần thử (`63C0`: vừa hết lần thử, thẻ bị khóa) |
| `6700` | Sai độ dài dữ liệu |
| `6982` | Chưa nhập đúng PIN / chưa đăng nhập admin, hoặc phản hồi admin sai |
| `6983` | PIN đã bị khóa |
| `6985` | Sai trạng thái: ISSUE trên thẻ đã phát hành, không có thách thức, ảnh chưa đủ, đọc phần 2 khi chưa có phần 1 |
| `6986` | Lệnh không được phép qua giao tiếp không tiếp xúc |
| `6A80` | Dữ liệu sai: PIN không phải 6 chữ số, độ dài không phải bội số 16 |
| `6A84` | Quá lớn: hồ sơ quá 192 byte, ảnh quá 8192 byte |
| `6A88` | Chưa có hồ sơ |
| `6B00` | Offset sai |
| `6D00` / `6E00` | INS / CLA không hỗ trợ |

## 6. Quy tắc PIN

| Quy tắc | Nơi thực thi | Nguồn |
|---|---|---|
| PIN gồm **đúng 6 chữ số** ASCII (`30`–`39`). Sai định dạng: `6A80` | Applet, và desktop kiểm tra trước khi gửi | `card-spec.md` §3 |
| `OwnerPIN(3, 6)`: **tối đa 3 lần sai**. Bộ đếm lưu bền và giảm *trước* khi so sánh, nên rút thẻ giữa chừng không "cứu" được lần thử | Applet | `card-spec.md` §3 |
| Sai lần thứ 3 thì **thẻ bị khóa**: lệnh VERIFY và CHANGE PIN trả `6983`; GET STATUS báo `state = 02`, `triesLeft = 0` | Applet | `card-spec.md` §3, §4 |
| **Chỉ mở khóa được bằng khóa admin** (C4: GET CHALLENGE → ADMIN AUTH → RESET PIN). RESET PIN đưa bộ đếm về 3 | Applet + desktop + server | `card-spec.md` §5.1 |
| Khi bị khóa, C7 (xác thực thẻ) vẫn chạy, để quầy nhận ra thẻ và chuyển thành viên tới thủ thư | Applet | `card-spec.md` §3 |
| **Thành viên tự chọn PIN đầu tiên** trên bàn phím ở quầy; thủ thư không đặt PIN cho thành viên | Quy trình, giao diện | `card-spec.md` §3 |
| **Chặn PIN yếu** trước khi gửi xuống thẻ: từ chối `000000`, `123456`, PIN cả 6 chữ số giống nhau (`111111`, `777777`...), dãy liên tiếp tăng hoặc giảm (`234567`, `987654`...) | Desktop (`util/PinRules`), áp dụng khi phát hành, đổi PIN, đặt lại PIN | `card-spec.md` §3, kế hoạch lần 1 |
| Nhập PIN mới **hai lần** và phải khớp | Desktop | Kế hoạch lần 1 |
| CHANGE PIN và RESET PIN cập nhật PIN và bọc lại `DK` trong **một giao dịch**, nên thẻ không thể rơi vào trạng thái PIN và `wrapPin` lệch nhau | Applet | `card-spec.md` §3 |
| **PIN không được lưu ở bất kỳ đâu ngoài thẻ**: không có cột PIN trong CSDL, không ghi log, không lưu file, không gửi lên server. Desktop chỉ giữ PIN trong bộ nhớ trong lúc gửi APDU | Desktop, server | Kế hoạch lần 1, `SPEC.md` §7 |

Giới hạn đã biết: qua đầu đọc tiếp xúc, PIN đi dạng rõ giữa máy tính và thẻ (không dùng secure channel); mã độc trên máy quầy nằm trong mô hình mối đe dọa của `security/`, không xử lý trên thẻ (`card-spec.md` §8). Không gian 10⁶ giá trị PIN chỉ an toàn nhờ giới hạn 3 lần thử và khả năng chống can thiệp của chip (`SPEC.md` §7).

## 7. Chức năng phần mềm desktop

Một ứng dụng JavaFX có hai cách dùng (`SPEC.md` §4). Mặc định (`SHELFTAP_MODE=kiosk`) máy mở thẳng **màn chờ kiosk** kiểu ATM: thành viên đặt thẻ vào là phiên tự bắt đầu, không cần thủ thư đăng nhập và màn chờ **không có nút đăng nhập thủ thư** (S13). Máy của thủ thư chạy `SHELFTAP_MODE=desk`: mở thẳng màn đăng nhập thủ thư (máy chỉ dùng ở quầy). Không còn tab **Kiosk** trong khung thủ thư. Khi dùng thẻ giả lập (không có đầu đọc), thẻ chỉ sống trong một tiến trình, nên thanh **Giả lập** có thêm nút chuyển trong cùng tiến trình: **Sang kiosk** (ở khung thủ thư; đăng xuất thủ thư, thẻ vẫn trong đầu đọc) và **Về máy thủ thư** (ở các màn kiosk; kết thúc phiên thành viên rồi về màn đăng nhập thủ thư). Kiosk sau khi chuyển vẫn đọc thẻ, nhờ server xác nhận thẻ và hỏi PIN như bình thường; với đầu đọc thật thanh này ẩn.

**Thẻ ở lần 1 là thẻ giả lập.** Nhóm chưa có thẻ thật, nên ứng dụng chạy applet thật (`LibraryCardApplet`) trong jCardSim, qua `JcardsimCardService`. Hai thao tác thay cho thao tác vật lý:

- **"Rút thẻ / cắm lại"**: chọn lại applet (SELECT). Cờ phiên bị xóa, nên thành viên phải nhập lại PIN; dữ liệu trên thẻ còn nguyên.
- **"Thẻ trắng mới"**: tạo một simulator mới với applet vừa cài, ở trạng thái `BLANK`, để phát hành thẻ khác.

jCardSim chỉ giữ thẻ trong bộ nhớ. Nếu chưa lưu trạng thái thẻ giả lập ra file, tắt ứng dụng là mất thẻ trong khi bảng `card` vẫn còn dòng của nó; khi demo cần nói rõ hạn chế này.

| Màn hình | Chức năng | Lệnh thẻ | API server |
|---|---|---|---|
| **Đăng nhập thủ thư** | Tên đăng nhập, mật khẩu. Sai thì báo lỗi chung, không nói sai tên hay sai mật khẩu. Server khóa tạm sau nhiều lần sai | – | `POST /api/staff/login` |
| **Khung chính** | Thanh trạng thái thẻ: có thẻ hay không, số thẻ, `BLANK` / `ACTIVE` / bị khóa, số lần thử còn lại. Các tab của thủ thư (Thành viên, Phát hành thẻ, Mở khóa / đặt lại PIN, Sửa hồ sơ trên thẻ, Mượn / trả, Danh mục sách, Báo cáo). Tên thủ thư đang đăng nhập. Nút **Rút thẻ / cắm lại** và **Đăng xuất**; thanh **Giả lập** (xem dưới) ở đầu cửa sổ | C8 | `POST /api/auth/logout` |
| **Thành viên** | Tìm kiếm theo một phần họ tên hoặc email, hoặc đúng cả số điện thoại hay đúng 12 số CCCD; danh sách hiện CCCD đã che (`********1234`). Xem chi tiết kèm mọi thẻ đã phát hành, bảng **Sách đang mượn** (tô đỏ quá hạn) và **Tiền phạt chưa trả** kèm nút **Ghi nhận đã thu**; mỗi lần xem chi tiết, khoản mượn hay tiền phạt đều ghi audit (`MEMBER_VIEW`, `MEMBER_LOANS_VIEW`, `MEMBER_FINES_VIEW`). Khối **Ví** của thành viên đang chọn (xem dòng **Ví của thủ thư**). Form đăng ký thành viên mới | – | `GET /api/members?q=&page=&size=`, `GET /api/members/{memberId}`, `GET /api/members/{memberId}/loans`, `GET /api/members/{memberId}/fines`, `POST /api/fines/{fineId}/pay`, `POST /api/members` |
| **Phát hành thẻ** | Chọn thành viên, chọn ảnh (tự thu nhỏ JPEG xuống ≤ 8 KB), thành viên tự nhập PIN hai lần, bấm Phát hành | C8, C1, C6, C9, C7 GET PUBLIC KEY | `POST /api/cards`, `PUT /api/cards/{cardId}/public-key` |
| **Mở khóa / đặt lại PIN** | Thủ thư kiểm tra giấy tờ của thành viên, thành viên nhập PIN mới hai lần; ứng dụng lấy thử thách từ thẻ, gửi lên server để server tính phản hồi, đăng nhập admin trên thẻ, đặt lại PIN, đưa trạng thái thẻ về `ACTIVE` | C8, C4 | `POST /api/cards/{cardId}/admin-response`, `PUT /api/cards/{cardId}/status` |
| **Sửa hồ sơ trên thẻ** | Đọc hồ sơ trên thẻ, so sánh từng trường với CSDL, ghi lại theo CSDL, thay ảnh; hiển thị thêm khối **Sách đang mượn** và **Tiền phạt chưa trả** kèm tổng tiền và nút **Ghi nhận đã thu** | C2, C5, C6, C9 | `GET /api/members/{memberId}`, `GET /api/members/{memberId}/loans`, `GET /api/members/{memberId}/fines`, `POST /api/fines/{fineId}/pay` |
| **Mượn / trả** | Chọn thành viên (tìm theo tên, email, SĐT, CCCD), xem sách đang mượn và tiền phạt chưa trả, bấm **Quét sách để mượn** (qua `TagReader`: giả lập danh sách tag mẫu hoặc PC/SC `FF CA 00 00 00`). Khối **Trả sách** quét tag, hiện kết quả và tiền phạt quá hạn nếu có kèm nút thu tiền phạt | – | `POST /api/desk/loans`, `POST /api/desk/returns`, `POST /api/fines/{fineId}/pay` |
| **Kiosk: màn chờ** | Dòng **"Mời đặt thẻ thư viện vào đầu đọc"**. Khi phát hiện thẻ, desktop tự chạy C8 rồi nhờ server xác nhận thẻ còn hiệu lực (xin nonce, không mở phiên; xem §9.3 bước 2), rồi hiện ô PIN và bàn phím số. Thẻ chưa phát hành, thẻ bị khóa hoặc đã thu hồi: hiện thông báo và **không hỏi PIN**. Nhập PIN đúng thì chuyển sang màn thành viên. Sai PIN 3 lần: thẻ khóa và desktop tự báo `BLOCKED` lên server, **không cần thủ thư đăng nhập**. Không có nút đăng nhập thủ thư (chỉ thanh **Giả lập** mới có **Về máy thủ thư**, và chỉ với thẻ giả lập) | C8, C7, C2 | `POST /api/cards/{cardId}/challenge`, `POST /api/cards/{cardId}/auth` (mode `CARD_PIN`, sau khi đúng PIN), `POST /api/cards/{cardId}/blocked` (khi sai PIN 3 lần), `POST /api/auth/logout` |
| **Kiosk: màn thành viên** | Hồ sơ và ảnh từ thẻ (C5, C10). Khối **Ví**: **Số dư**, dòng hạn phí thường niên, nút **Nạp tiền bằng QR** và **Lịch sử giao dịch**. Khối **Tiền phạt**: tổng **"Tiền phạt chưa trả: X đ"**, bảng khoản phạt có nút **Trả bằng số dư** (hộp thoại xác nhận trước khi gọi server). Nút **Quét sách để mượn**, **Trả sách**, **Làm mới**; bảng **Sách đang mượn** (quá hạn tô đỏ, nút **Gia hạn**); mục **Đổi PIN**. Nút **Kết thúc** và bộ đếm "Phiên tự kết thúc sau N giây" (hiện 15 giây cuối). Phí đến hạn mà số dư không đủ: mượn bị chặn với "Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách" (trả sách vẫn được) | C5, C10, C3 | `GET /api/me`, `GET /api/me/wallet`, `GET /api/me/loans`, `GET /api/me/fines`, `POST /api/loans`, `POST /api/loans/{loanId}/renew`, `POST /api/me/returns`, `POST /api/me/fines/{fineId}/pay-from-balance` |
| **Kiosk: nạp tiền bằng QR (hộp thoại)** | Chọn số tiền nhanh hoặc gõ số khác (10.000 đến 2.000.000 đ), bấm **Tạo mã QR**. Hộp thoại hiện mã QR, số tiền, đồng hồ đếm ngược 10 phút, "Đang chờ thanh toán..." và tự hỏi lại trạng thái mỗi 2 giây. Nút **Giả lập đã chuyển khoản** gọi endpoint dev để xác nhận (chỉ dùng khi thử nghiệm, có ghi chú trên màn hình). Khi `PAID` số dư tăng; nếu phí thường niên đang đến hạn thì server tự trừ phí. Hết hạn: thông báo tạo mã mới. Chuỗi trong QR là chuỗi giả lập (`SHELFTAP-TOPUP\|id\|số tiền`), không phải VietQR thật | – | `POST /api/me/topups`, `GET /api/me/topups/{topupId}`, `POST /api/dev/topups/{topupId}/confirm` (chỉ profile `dev`) |
| **Ví của thủ thư** (trong tab **Thành viên** và **Mượn / trả**) | Số dư, hạn phí, 20 giao dịch gần nhất (**Thời gian**, **Loại**, **Số tiền**, **Số dư sau**). Ô nhập số tiền (10.000 đến 2.000.000 đ) và nút **Nạp tiền mặt**, có hộp thoại xác nhận đã nhận tiền | – | `GET /api/members/{memberId}/wallet`, `POST /api/members/{memberId}/wallet/cash-topup` |
| **Thanh Giả lập (SimBar)** | Ở màn chờ, màn thành viên và khung thủ thư: **Đặt thẻ vào**, **Lấy thẻ ra**, **Thẻ trắng mới** thay cho thao tác cắm/rút thẻ vật lý, và nút chuyển giữa hai máy trong cùng tiến trình: **Sang kiosk** (khung thủ thư) / **Về máy thủ thư** (màn kiosk); chuyển thì mọi phiên kết thúc trước (thủ thư, thành viên, trạng thái PIN trên thẻ). Chỉ hiện khi dùng thẻ giả lập (`SHELFTAP_CARD=sim` hoặc `fake`); với đầu đọc thật thì ẩn cả thanh | – | – |
| **Kiosk: đổi PIN** | PIN cũ, PIN mới, nhập lại PIN mới; áp dụng quy tắc PIN yếu | C3 | – |
| **Danh mục sách**, **Báo cáo** | Khung tĩnh, hoàn thiện ở bước sau (`SPEC.md` §4) | – | Sau |

Phân lớp trong desktop: giao diện (FXML + controller) chỉ gọi `CardService`, `TagReader`, `LibraryApi` và `MemberSession`. Lỗi thẻ ném `CardException(sw)` kèm thông báo tiếng Việt theo bảng mã ở §5; lỗi server dùng các mã `code` trong `API.md` (§Error codes). Access token và refresh token (cả thủ thư lẫn phiên thẻ thành viên) chỉ giữ trong RAM.

**Ví nằm ở server, thẻ không lưu tiền (`SPEC.md` §8).** Nếu số dư nằm trên thẻ thì ai sao chép được chip hoặc khôi phục lại trạng thái cũ của thẻ (rollback) sẽ tiêu một khoản tiền nhiều lần, và thẻ không có cách nào tự chứng minh số dư của nó là mới nhất. Vì vậy số dư và hạn phí thường niên chỉ lưu ở server (`member.balance_vnd`, `member.fee_paid_until`), thẻ chỉ dùng để chứng minh "đúng thẻ, đúng người" (C7 + PIN). Mọi thay đổi số dư đều đi qua server và để lại một dòng trong sổ `wallet_tx` (xem §8.5).

## 8. Thiết kế cơ sở dữ liệu

Lược đồ do Flyway tạo từ `server/src/main/resources/db/migration/V1__schema.sql`, theo mô hình dữ liệu `SPEC.md` §6.1. Khóa chính là UUID, trừ `card.card_id` và `copy.tag_id` là 16 ký tự hex in hoa, và `audit_log.id` là `bigserial`.

### 8.1 Sơ đồ quan hệ

```mermaid
erDiagram
    member ||--o{ card : "sở hữu"
    member |o--o{ loan : "mượn (null khi ẩn danh)"
    member ||--o{ reservation : "đặt trước"
    member ||--o{ fine : "nợ phạt"
    card ||--o{ card_challenge : "nonce C7"
    title ||--o{ copy : "có bản sao"
    title ||--o{ reservation : "được đặt"
    copy ||--o{ loan : "được mượn"
    copy |o--o{ reservation : "giữ cho (held_copy_id)"
    loan |o--o{ fine : "phát sinh"

    member {
        uuid id PK
        varchar full_name
        varchar email UK "unique lower(email)"
        date date_of_birth
        varchar cccd UK
        varchar phone
        varchar member_type "STUDENT|STAFF|PUBLIC"
        varchar status "ACTIVE|SUSPENDED"
        varchar password_hash "Argon2id"
        boolean must_change_password
        boolean history_enabled
        timestamptz created_at
    }
    staff {
        uuid id PK
        varchar username UK "unique lower(username)"
        varchar password_hash
        varchar role "LIBRARIAN|ADMIN"
        boolean active
        timestamptz created_at
    }
    card {
        varchar card_id PK "16 hex"
        uuid member_id FK
        bytea public_key_modulus "null tới khi đăng ký khóa"
        bytea public_key_exponent
        varchar status "ACTIVE|BLOCKED|LOST|REVOKED"
        timestamptz issued_at
    }
    card_challenge {
        uuid id PK
        varchar card_id FK
        varchar nonce "Base64, unique theo card_id"
        timestamptz expires_at
        timestamptz used_at
    }
    title {
        uuid id PK
        varchar isbn UK
        varchar title
        text_array authors
        text_array subjects
        text cover_url
    }
    copy {
        uuid id PK
        uuid title_id FK
        varchar barcode UK
        varchar tag_id UK "16 hex"
        varchar shelf
        varchar status "LENDABLE|WITHDRAWN|LOST"
    }
    loan {
        uuid id PK
        uuid copy_id FK
        uuid member_id FK "nullable"
        timestamptz out_at
        timestamptz due_at
        timestamptz returned_at
        integer renewals
    }
    reservation {
        uuid id PK
        bigint seq "identity"
        uuid title_id FK
        uuid member_id FK
        timestamptz placed_at
        timestamptz ready_at
        uuid held_copy_id FK
        varchar status "WAITING|READY|FULFILLED|CANCELLED|EXPIRED"
    }
    fine {
        uuid id PK
        uuid loan_id FK
        uuid member_id FK
        integer amount_vnd
        timestamptz assessed_at
        timestamptz paid_at
    }
    refresh_token {
        uuid id PK
        uuid family_id
        varchar subject_type "MEMBER|STAFF"
        uuid subject_id "không FK"
        varchar token_hash UK "SHA-256"
        uuid device_id
        varchar method "PWD|CARD"
        varchar card_id "không FK"
        timestamptz issued_at
        timestamptz expires_at
        timestamptz used_at
        timestamptz revoked_at
    }
    login_attempt {
        uuid id PK
        varchar key_hash "SHA-256 tên đăng nhập"
        timestamptz at
    }
    audit_log {
        bigserial id PK
        timestamptz at
        varchar actor_type
        varchar actor_id
        varchar action
        varchar target
        varchar outcome
        varchar ip
        varchar device_id
        varchar integrity
    }
```

(`text_array` trong sơ đồ là kiểu `text[]` của PostgreSQL.)

Các bảng đứng riêng, không có khóa ngoại:
- `staff`: tài khoản thủ thư và quản trị. Thao tác của nhân viên được nối với họ qua `audit_log.actor_id`, không qua khóa ngoại.
- `refresh_token`: nối logic tới `member` hoặc `staff` qua `subject_type` + `subject_id`, và tới thẻ qua `card_id` khi đăng nhập bằng thẻ.
- `login_attempt`: đếm lần đăng nhập sai theo hash của tên đăng nhập, để tên không tồn tại cũng bị đếm như tên có thật.
- `audit_log`: **cố ý không có khóa ngoại**, để nhật ký sống lâu hơn và không bao giờ chặn các dòng nó mô tả. Bảng **chỉ được thêm**: trigger `audit_log_no_change` chặn mọi `UPDATE` và `DELETE`.

Các ràng buộc đáng chú ý:
- `card_member_ix`: một thành viên có thể có nhiều thẻ theo thời gian; phát hành thẻ mới thì server thu hồi các thẻ `ACTIVE`/`BLOCKED` cũ của thành viên đó (`API.md`, mục Staff).
- `loan_one_open_per_copy`: một bản sao không thể có hai lượt mượn đang mở.
- `reservation_one_open_per_member_title`: mỗi thành viên chỉ có một lượt đặt trước đang mở cho một đầu sách.
- `member_email_uq`, `member_cccd_uq`, `staff_username_uq`: không trùng email, CCCD, tên đăng nhập.

### 8.2 Các bảng dùng ở lần 1

| Bảng | Dùng ở lần 1 để |
|---|---|
| `staff` | Kiểm tra đăng nhập thủ thư. Profile `dev` của server tự tạo sẵn một tài khoản thủ thư |
| `member` | Đăng ký, tìm kiếm, xem chi tiết thành viên; nguồn của hồ sơ ghi lên thẻ |
| `card` | Một dòng cho mỗi thẻ đã phát hành; cột `status` đổi theo khóa / mở khóa |
| `audit_log` | Ghi lại đăng nhập (`STAFF_LOGIN`), đăng ký và xem chi tiết thành viên (`MEMBER_REGISTER`, `MEMBER_VIEW`), phát hành thẻ (`CARD_ISSUE`), đổi trạng thái thẻ (`CARD_STATUS`), xin phản hồi đăng nhập admin cho thẻ (`CARD_ADMIN_AUTH`, kể cả khi bị từ chối), đăng ký khóa công khai (`CARD_KEY`) |
| `login_attempt` | Khóa tạm tài khoản sau nhiều lần đăng nhập sai |
| `refresh_token` | Phiên đăng nhập của thủ thư |

Các bảng và cột của ví (`V2__wallet.sql`, xem §8.5) dùng từ lần 3: `wallet_tx`, `topup`, `member.balance_vnd`, `member.fee_paid_until`.

Các bảng `title`, `copy`, `loan`, `reservation`, `fine`, `card_challenge` đã có trong lược đồ nhưng chỉ được dùng ở lần 2 và 3.

### 8.3 Dữ liệu trên thẻ và dữ liệu trong CSDL

| Dữ liệu | Trên thẻ | Trong CSDL | Ghi chú |
|---|---|---|---|
| Số thẻ | `cardId` (8 byte, rõ) | `card.card_id` (16 hex) | Server sinh ngẫu nhiên |
| Mã thành viên | Tag `01` (16 ký tự đầu) | `member.id` (UUID đầy đủ), `card.member_id` | |
| Họ tên, ngày sinh, CCCD, SĐT, loại | Tag `02`–`06`, mã hóa | `member.full_name`, `date_of_birth`, `cccd`, `phone`, `member_type` | CSDL là bản gốc; khác nhau thì ghi lại thẻ theo CSDL |
| Hạn thẻ | Tag `07`, mã hóa | Không có cột riêng | Desktop tự tính khi phát hành (xem "Điểm chưa thống nhất") |
| Ảnh | Có, ≤ 8 KB, mã hóa | **Không lưu** | Ảnh chỉ nằm trên thẻ |
| Email, mật khẩu đăng nhập ứng dụng | Không | `member.email`, `member.password_hash` (Argon2id) | Mật khẩu ứng dụng khác PIN thẻ |
| Trạng thái thẻ | `state` + `triesLeft` | `card.status` | Thẻ tự khóa khi sai 3 lần; desktop báo `BLOCKED` lên server để CSDL khớp |
| PIN | `OwnerPIN`, không đọc ra được | **Không có** | Xem §8.4 |
| Khóa dữ liệu `DK`, `salt` | Có, `DK` chỉ ở dạng bọc | **Không có** | `DK` không bao giờ rời thẻ |
| Khóa admin `K_admin` | Có, không đọc ra được | **Không lưu**: server dẫn xuất lại từ `K_master` và `cardId` khi cần | `K_master` chỉ nằm trong biến môi trường của server |
| Khóa RSA | Khóa bí mật (không rời thẻ) và khóa công khai | `card.public_key_modulus`, `card.public_key_exponent` (ghi một lần) | Đăng ký khi phát hành (lần 1) |
| Khoản mượn, đặt trước, tiền phạt | **Không** | `loan`, `reservation`, `fine` | Thẻ không lưu nghiệp vụ (`SPEC.md` §2) |
| Số dư ví, hạn phí thường niên, giao dịch ví, lệnh nạp QR | **Không bao giờ** | `member.balance_vnd`, `member.fee_paid_until`, `wallet_tx`, `topup` | Thẻ không lưu tiền: tránh sao chép thẻ và rollback (xem §8.5) |

### 8.4 Vì sao PIN không lưu ở đâu cả

- **Thẻ tự kiểm tra PIN.** Lệnh VERIFY PIN so sánh ngay trong chip và chỉ trả về đúng/sai cùng số lần thử còn lại. Không bên nào ngoài thẻ cần biết PIN đúng là gì, nên không có lý do để lưu nó ở server.
- **Lưu PIN, kể cả dạng hash, sẽ làm hỏng giới hạn 3 lần thử.** PIN chỉ có 10⁶ giá trị. Ai lấy được hash PIN từ CSDL có thể thử hết 10⁶ giá trị ngoại tuyến trong vài giây, không bị bộ đếm của thẻ cản lại. Giữ PIN trong chip thì mọi lần đoán đều phải đi qua bộ đếm.
- **Server không cần PIN để mở khóa thẻ.** Mở khóa dùng khóa admin (C4), không dùng PIN cũ. Server lưu về thẻ chỉ những gì nó cần để quyết định: `card_id`, `member_id`, `status`, `issued_at` và khóa công khai (đăng ký khi phát hành). Khóa admin cũng không lưu: server dẫn xuất lại `K_admin = 16 byte đầu của HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)` mỗi lần cần.
- **Trên đường đi:** desktop chỉ giữ PIN trong bộ nhớ trong lúc gửi APDU tới thẻ, không ghi log, không ghi file, không gửi lên server. Không có API nào nhận hay lưu PIN (`server/API.md`, mục Staff).

Kiểm tra được: không có cột nào trong `V1__schema.sql` chứa PIN.

### 8.5 Ví và phí thường niên (`V2__wallet.sql`)

| Thành phần | Nội dung |
|---|---|
| `member.balance_vnd` | Số dư ví (VND, `bigint`), mặc định 0, ràng buộc `CHECK (balance_vnd >= 0)` |
| `member.fee_paid_until` | Ngày phí thường niên có hiệu lực đến hết (`date`, không null). Thành viên có sẵn được gán `created_at + 1 năm` khi chạy migration |
| `wallet_tx` | Sổ giao dịch **chỉ thêm dòng** (trigger chặn `UPDATE` và `DELETE`): `id`, `member_id`, `amount_vnd` (dương là nạp, âm là trừ), `kind` (`TOPUP_QR`, `TOPUP_CASH`, `ANNUAL_FEE`, `FINE_PAYMENT`), `ref_id`, `balance_after` (`CHECK >= 0`), `at`. Mỗi lần đổi số dư ghi đúng một dòng, nên tổng `amount_vnd` của một thành viên luôn bằng `member.balance_vnd` |
| `topup` | Lệnh nạp QR: `id`, `member_id`, `amount_vnd` (> 0), `status` (`PENDING`, `PAID`, `EXPIRED`), `created_at`, `expires_at` (10 phút), `paid_at` |

**Phí thường niên theo loại thành viên** (`shelftap.fees.annual.*`): `STUDENT` 50.000 đ, `STAFF` 0 đ, `PUBLIC` 100.000 đ mỗi năm. Năm đầu được tính là đã đóng khi đăng ký ở quầy (`fee_paid_until = created_at + 1 năm`). Khi `fee_paid_until` đã qua mà số dư đủ phí, server tự trừ phí, cộng `fee_paid_until` thêm 1 năm (nếu vẫn còn trước hôm nay thì đặt thành hôm nay + 1 năm), ghi `wallet_tx` loại `ANNUAL_FEE` và audit `ANNUAL_FEE`. Server kiểm tra ở ba thời điểm: sau khi xác thực thẻ (`POST /api/cards/{cardId}/auth`), sau mỗi lần nạp tiền (QR hoặc tiền mặt tại quầy) và trong một job chạy hằng đêm. Khi phí quá hạn và số dư chưa đủ, mượn mới bị chặn (`MEMBERSHIP_FEE_DUE`), còn trả sách vẫn được. Thành viên `STAFF` có phí 0 nên chỉ dời ngày, không bao giờ bị chặn.

**Vì sao thẻ không lưu tiền.** Tiền trên thẻ buộc phải tin trạng thái của chip: chip bị sao chép hoặc bị đưa về trạng thái cũ (rollback) thì số dư "hồi lại" và tiền bị tiêu hai lần, trong khi server không đối chiếu được. Đặt số dư ở server với sổ chỉ thêm dòng và khóa dòng khi trừ tiền thì mọi giao dịch kiểm tra lại được và không phụ thuộc vào độ tin cậy của chip.

## 9. Các luồng chính

### 9.1 Phát hành thẻ

```mermaid
sequenceDiagram
    autonumber
    actor TT as Thủ thư
    actor TV as Thành viên
    participant D as Desktop (JavaFX)
    participant T as Thẻ (applet)
    participant S as Server
    participant DB as PostgreSQL

    TT->>D: Chọn thành viên, chọn ảnh
    D->>T: SELECT, GET STATUS (C8)
    T-->>D: state = BLANK
    TV->>D: Nhập PIN mới hai lần
    D->>D: Kiểm tra PIN yếu (PinRules), thu nhỏ ảnh ≤ 8 KB
    D->>S: POST /api/cards { memberId }
    S->>S: Sinh cardId ngẫu nhiên, K_admin = HMAC(K_master, "ShelfTap-admin" ‖ cardId)
    S->>DB: INSERT card (ACTIVE), thu hồi thẻ cũ của thành viên
    S->>DB: INSERT audit_log (CARD_ISSUE)
    S-->>D: 201 { cardId, adminKey }
    D->>T: ISSUE (C1): cardId ‖ PIN ‖ K_admin
    T->>T: Lưu PIN, salt, DK, wrapPin, wrapAdmin, sinh RSA, state = ACTIVE, pinOk
    T-->>D: 9000
    D->>D: Xóa adminKey và PIN khỏi bộ nhớ
    D->>T: UPDATE PROFILE (C6): TLV đã đệm
    D->>T: PHOTO BEGIN, PHOTO WRITE × n (C9)
    T-->>D: 9000
    opt Lần 2
        D->>T: GET PUBLIC KEY × 3 (C7)
        D->>S: PUT /api/cards/{cardId}/public-key
    end
    D-->>TT: "Phát hành thành công", làm mới danh sách thẻ
```

`K_admin` đi qua bộ nhớ desktop đúng một lần ở bước này (`card-spec.md` §8). Nếu ISSUE thất bại sau khi server đã tạo dòng `card`, thủ thư phát hành lại: dòng mới thu hồi dòng cũ.

### 9.2 Khóa thẻ và mở khóa

```mermaid
sequenceDiagram
    autonumber
    actor TV as Thành viên
    actor TT as Thủ thư
    participant D as Desktop (Kiosk / Thủ thư)
    participant T as Thẻ (applet)
    participant S as Server
    participant DB as PostgreSQL

    Note over TV,T: Kiosk: nhập sai PIN
    TV->>D: Nhập PIN sai
    D->>T: VERIFY PIN (C2)
    T-->>D: 63C2 → "Sai PIN, còn 2 lần"
    TV->>D: Nhập PIN sai
    D->>T: VERIFY PIN
    T-->>D: 63C1 → "còn 1 lần"
    TV->>D: Nhập PIN sai
    D->>T: VERIFY PIN
    T-->>D: 63C0 (các lần sau: 6983)
    D->>S: PUT /api/cards/{cardId}/status { BLOCKED }
    S->>DB: UPDATE card SET status = BLOCKED, INSERT audit_log (CARD_STATUS)
    D-->>TV: "Thẻ bị khóa, vui lòng gặp thủ thư"

    Note over TT,T: Quầy thủ thư: mở khóa
    TT->>TT: Kiểm tra giấy tờ (CCCD) của thành viên
    TV->>D: Nhập PIN mới hai lần (qua PinRules)
    D->>T: GET CHALLENGE (C4)
    T-->>D: challenge (16 byte, dùng một lần)
    D->>S: POST /api/cards/{cardId}/admin-response { challenge }
    S->>S: Dẫn xuất lại K_admin từ K_master, response = AES-128-ECB(K_admin, challenge)
    S->>DB: INSERT audit_log (CARD_ADMIN_AUTH)
    S-->>D: 200 { response } (thẻ phải ACTIVE hoặc BLOCKED; K_admin không rời server)
    D->>T: ADMIN AUTH (C4): response
    T-->>D: 9000 (adminOk)
    D->>T: RESET PIN (C4): PIN mới
    T-->>D: 9000, triesLeft = 3
    D->>S: PUT /api/cards/{cardId}/status { ACTIVE }
    S->>DB: UPDATE card SET status = ACTIVE, INSERT audit_log (CARD_STATUS)
    D-->>TT: "Đã mở khóa thẻ"
```

### 9.3 Phiên thẻ ở kiosk (kiểu ATM)

Phiên bắt đầu khi đặt thẻ vào và kết thúc khi lấy thẻ ra, giống máy ATM. Thủ thư không cần đăng nhập.

1. Màn chờ hiện "Mời đặt thẻ thư viện vào đầu đọc". Khi phát hiện thẻ, desktop tự gửi SELECT rồi GET STATUS (C8) lấy `cardId`, trạng thái và số lần thử còn lại. Thẻ `BLANK`: báo thẻ chưa phát hành. Thẻ đã khóa (`state = 02`): hiện "Thẻ bị khóa, vui lòng gặp thủ thư".
2. Cũng tự động, desktop nhờ server xác nhận thẻ còn hiệu lực: xin nonce (`POST /api/cards/{cardId}/challenge`); server chỉ cấp nonce cho thẻ `ACTIVE`. Nếu thẻ chưa đăng ký hoặc đã bị thu hồi: hiện **"Thẻ không hợp lệ hoặc đã bị thu hồi, gặp thủ thư."** và **không hỏi PIN**. Bước này **không mở phiên**: từ SEC-119 server từ chối đăng nhập chạm thẻ thường (`mode CARD`) từ thiết bị chưa từng đăng nhập bằng mật khẩu (403 `DEVICE_NOT_TRUSTED`), mà kiosk không phải điện thoại có mật khẩu. Phiên đầu tiên là phiên `CARD_PIN` ở bước 4, sau khi đúng PIN.
3. Thành viên nhập PIN (C2) trên bàn phím số. Sai: hiện số lần còn lại. Sai 3 lần: thẻ tự khóa, desktop xin nonce mới, thẻ ký `cardId ‖ nonce` (thẻ khóa vẫn ký lệnh không PIN) và desktop gọi `POST /api/cards/{cardId}/blocked` để server đổi `card.status` sang `BLOCKED` mà **không cần thủ thư và không cần phiên**. Chữ ký chứng minh đang cầm thẻ, đủ cho một yêu cầu chỉ hạ quyền của thẻ. Server thu hồi token của thẻ đó và ghi audit `CARD_STATUS` `BLOCKED_BY_CARD`. Sau đó desktop khóa nhập PIN.
4. Đúng PIN: màn thành viên hiện hồ sơ (C5), ảnh (C10, từng khúc 240 byte), **Số dư** và hạn phí, **Tiền phạt chưa trả: X đ**, bảng **Sách đang mượn** (quá hạn tô đỏ, nút **Gia hạn** gọi `POST /api/loans/{loanId}/renew`), cùng các nút **Nạp tiền bằng QR**, **Quét sách để mượn** (`POST /api/loans`), **Trả sách** (`POST /api/me/returns`), **Trả bằng số dư** cho từng khoản phạt (`POST /api/me/fines/{fineId}/pay-from-balance`, có hộp thoại xác nhận). Với phiên `amr=card`, các thao tác này (kể cả ví, nạp QR, trả phạt từ số dư và báo thẻ khóa) không bị chặn bởi `PASSWORD_CHANGE_REQUIRED` (vì mật khẩu ứng dụng khác PIN thẻ và phiên thẻ đã qua C7 + PIN), trong khi `/api/me/history` và `/api/me/privacy` vẫn trả `STEP_UP_REQUIRED`.
5. Phiên kết thúc khi: (a) thành viên **lấy thẻ ra**, (b) bấm **Kết thúc**, (c) **60 giây không thao tác** (chuột, phím hoặc chạm; bộ đếm hiện ở 15 giây cuối; thời gian mở hộp thoại không tính), hoặc (d) thẻ bị khóa hay bị thay bằng thẻ khác. Khi kết thúc, desktop gọi `MemberSession.logout()` (xóa token khỏi RAM và gọi `POST /api/auth/logout`), xóa sạch bảng và hồ sơ, hiện "Phiên đã kết thúc, vui lòng lấy thẻ" trong 3 giây rồi về màn chờ. Phiên sau phải xác thực thẻ (C7) và nhập lại PIN từ đầu.

```mermaid
sequenceDiagram
    participant TV as Thành viên
    participant D as Desktop kiosk
    participant T as Thẻ
    participant S as Server
    TV->>D: Đặt thẻ vào
    D->>T: SELECT và C8 GET STATUS
    D->>S: challenge (server chỉ cấp nonce cho thẻ ACTIVE, không mở phiên)
    TV->>D: Nhập PIN
    D->>T: C2 VERIFY PIN
    alt Sai PIN 3 lần
        D->>S: POST /api/cards/{cardId}/blocked (chữ ký của thẻ)
        S-->>D: 204, thẻ BLOCKED, audit CARD_STATUS BLOCKED_BY_CARD
    else Đúng PIN
        D->>S: auth mode CARD_PIN, token MEMBER amr card+pin, trừ phí nếu đến hạn
        D->>S: GET ví, sách đang mượn, tiền phạt
        TV->>D: Nạp QR, mượn, trả, trả phạt từ số dư
    end
    TV->>D: Lấy thẻ ra, Kết thúc hoặc 60 giây không thao tác
    D->>S: POST /api/auth/logout
    D-->>TV: Về màn chờ
```

### 9.4 Đổi PIN ở kiosk

1. Thành viên nhập PIN cũ, PIN mới và nhập lại PIN mới. Desktop kiểm tra hai lần nhập khớp nhau và PIN mới không yếu.
2. Desktop gửi CHANGE PIN (C3) với `PIN cũ ‖ PIN mới`. Thẻ kiểm tra PIN cũ (tính là một lần thử: sai trả `63Cx`, hết lần thì khóa), rồi bọc lại `DK` và cập nhật PIN trong một giao dịch.
3. Thành công: PIN cũ không còn dùng được, PIN mới được chấp nhận. Server không tham gia và không biết gì về PIN.

## 10. Lộ trình ba lần kiểm tra

Yêu cầu của môn nằm trong `smart-card/requirements.md`; phạm vi thẻ cho từng lần nằm trong `card-spec.md` §10.

| Lần | Ngày | Yêu cầu của môn | ShelfTap làm |
|---|---|---|---|
| **1** | 30/11/2026 theo đề (nhóm lên kế hoạch demo trước 05/12/2026) | Giao diện desktop; mô tả bài toán và chức năng; tạo, đổi, kiểm tra PIN có giới hạn lần sai; lưu thông tin lên thẻ | Giao diện JavaFX đủ các màn ở §7, thẻ giả lập bằng jCardSim. Thẻ: ISSUE, VERIFY / CHANGE / RESET PIN với giới hạn 3 lần, đăng nhập admin bằng challenge-response, GET STATUS, lưu hồ sơ và ảnh. Thêm CSDL ngay từ lần 1: đăng nhập thủ thư, đăng ký thành viên, bảng `card` và `audit_log` |
| **2** | 14/12/2026 | Lưu và mã hóa thông tin trên thẻ bằng AES; xác thực thẻ bằng RSA | Thẻ: `DK` và hai bản bọc, hồ sơ và ảnh mã hóa AES (applet đã có sẵn); sinh cặp khóa RSA khi ISSUE, GET PUBLIC KEY, AUTHENTICATE. Desktop đã đăng ký khóa công khai từ lần 1; lần 2 thêm xác thực thẻ ở đầu mỗi phiên kiosk |
| **3** | khoảng 28/12/2026 | Phần mềm giao tiếp thẻ có CSDL; hoàn thành mọi chức năng đã mô tả; báo cáo Word và slide | Không thêm lệnh thẻ mới. Desktop và server hoàn thiện các luồng ở `card-spec.md` §8: mượn/trả tại quầy, danh mục sách và bản sao, tiền phạt, báo cáo (`SPEC.md` §4); thẻ thật qua `javax.smartcardio` và CAP file |

Giao thức lệnh của thẻ giống nhau ở cả ba lần; lần 2 chỉ đổi cách thẻ lưu dữ liệu, không đổi định dạng APDU (`card-spec.md` §10).

## Ảnh giao diện

*Sẽ bổ sung sau buổi ghép ngày 03–04/12.* Ảnh chụp đặt trong `smart-card/img/`, mỗi màn một ảnh:

- `img/01-dang-nhap.png`: đăng nhập thủ thư
- `img/02-khung-chinh.png`: khung chính với thanh trạng thái thẻ
- `img/03-thanh-vien.png`: tìm kiếm, chi tiết, đăng ký thành viên
- `img/04-phat-hanh-the.png`: phát hành thẻ
- `img/05-mo-khoa.png`: mở khóa / đặt lại PIN
- `img/06-sua-ho-so.png`: sửa hồ sơ trên thẻ
- `img/07-kiosk-phien-the.png`: kiosk, phiên thẻ (sai PIN, thẻ bị khóa, hồ sơ và ảnh)
- `img/08-kiosk-doi-pin.png`: kiosk, đổi PIN
- `img/09-csdl.png`: bảng `member`, `card`, `audit_log` trong pgAdmin hoặc `psql`

## Phụ lục A. Danh sách kiểm thử

Chuẩn bị: `./gradlew :card:test :desktop:test :server:test` đều xanh (test server cần Docker). Chạy server ở profile `dev`, rồi chạy `./gradlew :desktop:run`.

| # | Bước | Kết quả mong đợi | Đạt? | Ghi chú lỗi (người phụ trách) |
|---|---|---|---|---|
| 1 | Đăng nhập thủ thư bằng tài khoản dev; thử lại với mật khẩu sai | Đúng: vào khung chính, hiện tên thủ thư. Sai: thông báo lỗi chung, không nói sai tên hay sai mật khẩu | | |
| 2 | Đăng ký một thành viên mới | Có dòng mới trong bảng `member`; `audit_log` có `MEMBER_REGISTER` | | |
| 3 | Phát hành thẻ trên "thẻ trắng mới": thử PIN `123456`, rồi PIN `482913` | `123456` bị từ chối trước khi gửi xuống thẻ. `482913` được nhận; bảng `card` có dòng `ACTIVE` cho thành viên; `audit_log` có `CARD_ISSUE` | | |
| 4 | Kiosk: nhập sai PIN ba lần | Lần lượt "còn 2 lần", "còn 1 lần", "Thẻ bị khóa"; thanh trạng thái báo bị khóa; bảng `card` chuyển sang `BLOCKED` | | |
| 5 | Thủ thư mở khóa và đặt PIN mới | Số lần thử trở lại 3; `card` về `ACTIVE`; `audit_log` có dòng `CARD_ADMIN_AUTH` và dòng `CARD_STATUS` | | |
| 6 | Kiosk: nhập PIN đúng | Hồ sơ và ảnh hiện đúng, khớp với dữ liệu trong `member` | | |
| 7 | Kiosk: đổi PIN, rồi thử PIN cũ và PIN mới | PIN cũ bị từ chối (`63Cx`), PIN mới được chấp nhận | | |
| 8 | Bấm "rút thẻ / cắm lại", rồi thử đọc hồ sơ | Phải nhập lại PIN trước khi đọc được hồ sơ | | |
| 9 | Mở `V1__schema.sql` và bảng trong CSDL | Không có cột nào chứa PIN | | |
| 10 | Rà tài liệu và slide | Tài liệu có đủ C1 đến C10, thiết kế CSDL, ảnh giao diện; slide khớp với demo | | |

## Phụ lục B. Điểm chưa thống nhất giữa các nguồn

Các điểm sau cần nhóm chốt; tài liệu này đang mô tả theo kế hoạch lần 1.

1. **Cách đăng nhập admin (C4): đã chốt (02/12/2026).** Bản đầu của lần 1 dùng `POST /api/cards/{cardId}/admin-key`, trả `K_admin` về desktop mỗi lần mở khóa. Vì `K_admin` còn mở được `DK` (đọc mọi dữ liệu trên thẻ mà không cần PIN), nay đã chuyển về đúng `card-spec.md` §5.1: server tự tính phản hồi qua `POST /api/cards/{cardId}/admin-response`, và `K_admin` chỉ đi qua desktop một lần khi phát hành (§8).
2. **Kiosk báo `BLOCKED` lên server.** `PUT /api/cards/{cardId}/status` cần vai trò `LIBRARIAN` hoặc `ADMIN`, trong khi `SPEC.md` §4 nói kiosk không có tài khoản thủ thư. Ở lần 1, kiosk chạy trong cùng ứng dụng sau khi thủ thư đăng nhập. Đã giải quyết ở lần 3: kiosk báo khóa bằng chính phiên thẻ qua `POST /api/me/card/blocked` (§9.3), không cần thủ thư.
3. **Hạn thẻ (tag `07`)** không có cột trong `card` hay `member`. Desktop phải tự tính (ví dụ từ ngày phát hành) hoặc cần thêm cột ở migration sau.
4. **Mã thành viên trên thẻ** là 16 ký tự đầu của UUID `member.id` (có cả dấu gạch nối), không phải toàn bộ ID; tra ngược phải dựa vào `cardId` → `card.member_id`.
5. **Ngày kiểm tra lần 1:** `requirements.md` và `card-spec.md` §10 ghi 30/11/2026, kế hoạch nhóm ghi hạn 05/12/2026.
6. **`SPEC.md` §6.1** ghi bảng `card` có "admin key reference", nhưng `V1__schema.sql` không có cột này vì khóa admin được dẫn xuất lại từ `K_master`.
7. **Lộ trình mã hóa:** `card-spec.md` §10 xếp mã hóa AES vào lần 2, nhưng applet hiện tại đã mã hóa sẵn; tài liệu ghi rõ ở §4.
