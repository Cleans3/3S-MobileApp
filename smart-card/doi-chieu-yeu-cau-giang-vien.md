# Đối chiếu yêu cầu của giảng viên (buổi góp ý 2026-12) và bảng phân công

Tài liệu này đối chiếu từng yêu cầu cô nêu với những gì dự án ShelfTap đã có, những gì vừa làm thêm (2026-12-22), nơi đặt mã nguồn và cách demo. Đặc tả chi tiết nằm ở `smart-card/card-spec.md` (v3), `server/API.md` và `security/README.md`.

## 1. Bảng đối chiếu

| # | Yêu cầu của cô | Trước 2026-12-22 | Làm thêm 2026-12-22 | Mã nguồn chính | Demo |
|---|---|---|---|---|---|
| 0 | Phải có phân quyền | Máy chủ đã có `MEMBER` / `LIBRARIAN` / `ADMIN` (deny by default), nhưng chưa có việc gì chỉ ADMIN làm được, chưa có tài khoản admin, giao diện không phân biệt vai trò | Tài khoản `admin` (dev seed). Chỉ ADMIN được cấp lại PIN khi quên (chặn ở cả 3 lớp: giao diện, máy chủ, thẻ) và xem nhật ký kiểm toán `GET /api/admin/audit`. Thanh bên hiện vai trò. Cổng sách xác thực bằng khóa thiết bị | `server/.../security/SecurityConfig.java`, `card/CardService.adminResponse`, `audit/AuditController.java`, `dev/DevSeed.java`, `desktop/.../ui/UnlockController.java`, `MainController.java` | Đăng nhập `librarian`: nút "Cấp lại PIN" bị khóa. Đăng nhập `admin`: làm được |
| 1 | Tạo thông tin, gửi ảnh xuống thẻ phải validate dữ liệu | Form đăng ký đã kiểm tra theo luật của máy chủ; ảnh được nén ≤ 8 KB; độ dài trường kiểm tra khi mã hóa TLV | Kiểm tra nội dung hồ sơ ngay trước khi ghi thẻ (CCCD đủ 12 số, SĐT, ngày sinh hợp lý, hạn thẻ sau ngày sinh, không có ký tự điều khiển). Ảnh: tối đa 10 MB, nhận dạng định dạng theo byte đầu tệp (không theo đuôi), cạnh ngắn ≥ 64 px, JPEG đúng SOI/EOI trước khi ghi | `desktop/.../card/ProfileTlv.validate`, `util/PhotoResizer.java`, `ui/flow/MemberForm.java`; máy chủ: Bean Validation ở các controller | Chọn tệp `.txt` đổi đuôi `.jpg`, ảnh 40×30 px: bị từ chối với thông báo tiếng Việt |
| 2 | Mỗi thẻ có PIN mặc định, lần đầu bắt đổi, sai 3 lần khóa | Thành viên tự chọn PIN lúc phát hành; sai 3 lần khóa đã có | PIN mặc định luôn là `000000` (chốt 2026-12-30). Thẻ giữ cờ `mustChangePin`: chưa đổi thì mọi lệnh cần PIN trả `6984`. Kiosk tự chuyển sang bước "Đặt PIN mới" sau khi nhập PIN mặc định | `card/.../LibraryCardApplet.java` (`mustChangePin`, `requirePinChanged`), `desktop/.../ui/flow/CardFlows.issue`, `ui/KioskHomeController.java`, `util/PinRules.DEFAULT_PIN` | Phát hành thẻ → ghi lại PIN mặc định → kiosk: nhập PIN mặc định → bị bắt đặt PIN mới → vào màn thành viên |
| 3 | Xử lý ảnh, dữ liệu trên thẻ và CSDL; CSDL phải lưu id thẻ, public key để xác thực | Đã có: bảng `card` lưu `card_id`, `public_key_modulus/exponent` (ghi một lần), trạng thái, ngày phát hành; hồ sơ gốc trong bảng `member`; hồ sơ + ảnh mã hóa trên thẻ | Không đổi | `server/src/main/resources/db/migration/V1__schema.sql`, `card/CardService.registerKey` | Tab Thành viên: xem thẻ và trạng thái "đã đăng ký khóa" |
| 4 | Demo chức năng thẻ như vào phòng gym, không chỉ nạp tiền, thanh toán | Mượn/trả sách, ví, phí thường niên | Đã làm cổng ra vào khu vực, **đã bỏ ngày 2026-12-30** (nhóm chốt chỉ có mượn và trả). Phần thẻ còn để demo: đăng nhập kiosk, ký phiếu mượn và tiền cọc | `desktop/.../ui/KioskMemberController.java`, `ui/flow/CardFlows.signedLoanRequest` | Kiosk: quét sách → Xác nhận mượn |
| 5 | Nạp tiền qua bên thứ 3 (điểm cộng) | Đã có nạp QR giả lập (đơn nạp 10 phút, xác nhận kiểu webhook ở profile `dev`, cộng tiền một lần) | Đơn nạp tạo ở kiosk giờ phải được thẻ ký (xem mục 6) | `server/.../wallet/TopupService.java`, `DevTopupController.java`, `desktop/.../ui/TopupDialog.java` | Kiosk → Nạp tiền → quét QR giả lập → "Xác nhận (giả lập ngân hàng)" |
| 6 | Xác thực ở các điểm: cắm thẻ, thanh toán, nạp tiền, quẹt thẻ vào khu vui chơi (RSA hoặc ECC) | Chỉ xác thực RSA khi cắm thẻ (C7) | Thẻ ký RSA-2048 (PKCS#1 v1.5, SHA-256) khi cắm thẻ, thanh toán, nạp tiền và xác nhận mượn. Với ba giao dịch sau, thẻ ký `cardId ‖ SHA-256(nonce ‖ giao dịch)` nên chữ ký gắn với đúng khoản phạt, số tiền, danh sách sách, không dùng lại được | `card-spec.md` §8 (bảng các điểm xác thực), `server/.../card/CardService.verifyAtPoint`, `requireSessionCardSignature`, `desktop/.../ui/flow/CardFlows.signTransaction` | Kiosk trả phạt bằng số dư: rút thẻ trước khi bấm → bị từ chối |
| 7 | Dữ liệu trên thẻ mã hóa AES; master key sinh ngẫu nhiên hoặc hash PIN; master key được bảo vệ bằng khóa khác dẫn xuất từ PIN (Argon2, PBKDF2...), có thể giảm số vòng | AES-128-CBC cho hồ sơ và ảnh; master key DK 16 byte ngẫu nhiên; DK bọc dưới khóa từ PIN nhưng khóa đó chỉ là **một lần SHA-256(salt ‖ PIN)** | Khóa bọc `KEK_pin = PBKDF2-HMAC-SHA256(PIN, salt 16 byte, 100 vòng)`, HMAC tự cài trên thẻ (Java Card 2.2.2 không có HMAC). Test so khớp với `PBKDF2WithHmacSHA256` của JDK. Argon2 cần nhiều MB RAM nên không chạy được trên thẻ | `LibraryCardApplet.deriveKek`, `hmac`, `padKey`; test `pinKeyIsPbkdf2HmacSha256OfThePin` | Giải thích sơ đồ khóa ở mục 3 bên dưới |
| 8 | User quên PIN thì admin cấp lại thế nào | Thủ thư mở khóa và cho thành viên tự nhập PIN mới (C4) | Quy trình chỉ ADMIN: kiểm tra CCCD → thẻ tạo thử thách mục đích `01` → máy chủ chỉ trả lời cho ADMIN → RESET PIN với PIN mặc định `000000` → lần dùng tới bắt đổi. Dữ liệu trên thẻ không mất vì DK được mở bằng `K_admin` rồi bọc lại theo PIN mới | `CardFlows.resetForgottenPin`, `LibraryCardApplet.resetPin`, `CardService.adminResponse` | Mục 4 bên dưới |
| 9 | Nhóm thống nhất đạt được gì, có bảng phân công | – | Tài liệu này, mục 6 | – | – |

## 2. Ma trận phân quyền

| Chức năng | Thành viên (kiosk, thẻ + PIN) | Thủ thư | Quản trị viên | Thiết bị cổng |
|---|---|---|---|---|
| Xem hồ sơ, ảnh trên thẻ | Có (sau PIN) | Có (sau PIN hoặc C4) | Có | Không |
| Mượn, trả, gia hạn | Có | Có (quầy) | Có | Không |
| Trả phạt bằng số dư, nạp QR | Có, thẻ ký từng giao dịch | Thu tiền mặt, nạp tiền mặt | Có | Không |
| Đăng ký thành viên, phát hành thẻ | Không | Có | Có | Không |
| Khóa / mở khóa thẻ | Không | Có (C4 mục đích `00`) | Có | Không |
| Cấp lại PIN khi quên | Không | **Không** (máy chủ trả 403) | Có (C4 mục đích `01`) | Không |
| Xem nhật ký kiểm toán | Không | **Không** | Có | Không |

## 3. Sơ đồ khóa trên thẻ (trả lời yêu cầu 7)

```
PIN (6 số) ──PBKDF2-HMAC-SHA256(salt, 100 vòng)──► KEK_pin ─┐
                                                           ├─ AES-ECB bọc ─► wrapPin   (lưu EEPROM)
DK = 16 byte ngẫu nhiên (master key, sinh trên thẻ) ───────┤
                                                           ├─ AES-ECB bọc ─► wrapAdmin (lưu EEPROM)
K_admin = HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId) ┘   (K_master chỉ ở máy chủ)

Hồ sơ, ảnh ──AES-128-CBC(DK)──► bản mã trên EEPROM
```

DK không bao giờ rời thẻ và không lưu dạng rõ. PIN đúng → tính lại KEK_pin → mở wrapPin → DK nằm trong khóa tạm (RAM), xóa khi rút thẻ. Đổi PIN chỉ bọc lại DK, không mã hóa lại dữ liệu. Quên PIN → mở wrapAdmin bằng K_admin (máy chủ trả lời thử thách, K_admin không rời máy chủ).

## 4. Quy trình cấp lại PIN khi quên (trả lời yêu cầu 8)

1. Thành viên mang CCCD đến quầy. Quản trị viên đăng nhập tài khoản `admin`, mở tab "Khóa / mở khóa thẻ", đặt thẻ vào đầu đọc, đối chiếu CCCD với hồ sơ.
2. Bấm "Cấp lại PIN". Máy tính gửi GET CHALLENGE `P1=01`; thẻ trả 16 byte, byte 0 là `01`.
3. Máy tính gửi thử thách lên `POST /api/cards/{cardId}/admin-response`. Máy chủ thấy byte 0 là `01`, kiểm tra token là ADMIN (thủ thư nhận 403), ghi nhật ký, trả `AES(K_admin, challenge)`.
4. ADMIN AUTH trên thẻ: đúng thì mở DK từ wrapAdmin, ghi nhận mục đích "cấp lại PIN".
5. RESET PIN với PIN mặc định `000000`: thẻ bọc lại DK theo PIN mới, lượt thử về 3, bỏ khóa, bật `mustChangePin`. Máy chủ đổi trạng thái thẻ về `ACTIVE`.
6. Màn hình hiện PIN mặc định mới một lần. Lần đầu dùng ở kiosk, thành viên bắt buộc đặt PIN riêng.

## 5. Kịch bản demo nhanh (khoảng 10 phút)

Chạy máy chủ thật hoặc dùng `SHELFTAP_API=fake` (tài khoản giả: `librarian` hoặc `admin`, mật khẩu `fake-librarian-pass`).

1. **Phân quyền và phát hành:** `SHELFTAP_MODE=desk`, đăng nhập `librarian`. Đăng ký thành viên (thử nhập CCCD 11 số, ảnh sai định dạng để thấy validate). Phát hành thẻ, đọc to PIN mặc định.
2. **Lần đầu dùng:** chuyển về kiosk, đặt thẻ, nhập PIN mặc định, kiosk bắt đặt PIN mới (thử 123456 bị từ chối). Vào màn thành viên.
3. **Thanh toán có xác thực thẻ:** nạp tiền QR giả lập, trả phạt bằng số dư; giải thích thẻ ký `FINE_PAY|<mã phạt>`.
4. **Mượn sách có ký thẻ:** kiosk quét sách → **Xác nhận mượn**; thủ thư mở **Phiếu mượn** → **Quét sách để giao**. Ở `SHELFTAP_MODE=gate`, quét cuốn đó → CHO QUA; cuốn chưa giao → BÁO ĐỘNG.
5. **Sai 3 lần và quên PIN:** nhập sai PIN 3 lần → thẻ khóa. Đăng nhập `librarian`: nút "Cấp lại PIN" bị khóa. Đăng nhập `admin`: cấp lại, PIN về `000000`, kiosk bắt đổi.

Các lệnh chạy:

```
./gradlew :desktop:run                      # kiosk (mặc định)
SHELFTAP_MODE=desk ./gradlew :desktop:run   # quầy thủ thư
SHELFTAP_MODE=gate SHELFTAP_GATE_KEY=<giống máy chủ> ./gradlew :desktop:run   # cổng sách
```

## 6. Bảng phân công

Điền tên thành viên vào cột "Người phụ trách" khi họp nhóm. Hạn chung: trước buổi báo cáo 2026-12-28.

| Hạng mục | Nội dung cụ thể | Người phụ trách | Sản phẩm bàn giao | Hạn | Trạng thái |
|---|---|---|---|---|---|
| Applet thẻ | PBKDF2 trên thẻ, cờ PIN mặc định, thử thách có mục đích; giải thích được từng APDU trong `card-spec.md` | (điền tên) | `card/`, 28 test jCardSim xanh | 2026-12-24 | Mã xong, cần người nắm để trả lời vấn đáp |
| Máy chủ và CSDL | Phân quyền ADMIN, phiếu mượn và cọc, ký giao dịch, nhật ký kiểm toán; chạy test tích hợp (cần Docker) | (điền tên) | `server/`, `server/API.md` | 2026-12-24 | Mã xong, test tích hợp chưa chạy |
| Ứng dụng desktop | Màn phát hành (PIN mặc định), kiosk bắt đổi PIN, cấp lại PIN (admin), cổng sách; chạy thử bằng tay trên thẻ giả lập và đầu đọc thật | (điền tên) | `desktop/`, ảnh chụp màn hình mới trong `lab/` | 2026-12-25 | Mã xong, cần chạy thử giao diện |
| Bảo mật và mật mã | Sơ đồ khóa, các điểm xác thực thẻ; chuẩn bị **code tay** RSA ký/xác minh, HMAC, PBKDF2, AES bọc khóa (cô có thể yêu cầu ngày thi) | (điền tên) | `security/README.md`, giấy nháp code tay | 2026-12-26 | Cần luyện |
| Báo cáo Word và slide | Gộp mục 1–5 tài liệu này vào báo cáo; slide sơ đồ khóa, ma trận phân quyền, kịch bản demo | (điền tên) | Báo cáo `.docx`, slide `.pptx` | 2026-12-27 | Chưa làm |
| Diễn tập demo | Chạy kịch bản mục 5 hai lần, phân vai người thao tác và người thuyết minh | Cả nhóm | Biên bản diễn tập | 2026-12-27 | Chưa làm |

## 7. Những điểm còn hạn chế (nói trước khi bị hỏi)

- Số vòng PBKDF2 là 100 để mô phỏng chạy nhanh; trên thẻ thật cần đo thời gian rồi tăng. PIN chỉ có 10⁶ khả năng, nên nếu đọc trộm được EEPROM thì vẫn dò được; bảo vệ thật dựa vào chip chống can thiệp và giới hạn 3 lần thử.
- Ký giao dịch chỉ bắt buộc với phiên đăng nhập bằng thẻ (kiosk); phiên mật khẩu trên Android không có thẻ để ký.
- Test tích hợp của máy chủ (Testcontainers) cần Docker; lần cập nhật này mới chạy test đơn vị của máy chủ.
