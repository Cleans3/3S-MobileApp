# SLIDES.md — dàn ý slide: Bảo mật ứng dụng di động ShelfTap (báo cáo tiến độ)

Nguồn duy nhất cho số thứ tự, tiêu đề và thời lượng của slide. `build.py` đọc tệp này để sinh `out/Slide-BaoMat.pptx` và bảng thời lượng trong `KICH-BAN.md`, `PLAYBOOK.md`. Lời thoại ở `KICH-BAN.md`; ghi chú người trình bày trong pptx lấy từ đó.

**Cú pháp mỗi slide** (build.py kiểm tra, sai cú pháp là dừng):

- `## N. Tiêu đề · m:ss` slide chính; `## DN. Tiêu đề · 0:00` slide dự phòng, không tính giờ.
- `Phần: …` nhãn phần; `Bố cục: bia` cho slide bìa.
- `- ý` gạch đầu dòng (thụt 2 dấu cách là cấp 2); bảng Markdown; `![chú thích](đường/dẫn)` ảnh, tương đối với thư mục này.
- `Nguồn: …` bắt buộc ở mọi slide, in nhỏ ở chân slide. Mọi con số và khẳng định có nguồn: mã SEC-nn trong `security/EVIDENCE.md`, mục trong `security/phan-tich-du-lieu-ma-hoa.md`, hoặc văn bản gốc (luật, chuẩn) kèm URL.
- Số đếm, bảng trạng thái và trạng thái cạnh mã SEC-nn là macro hai ngoặc vuông (ví dụ N, ST, T, PT, TABLE) do build.py tính từ EVIDENCE.md (README.md §Cách build). Không gõ tay.
- Chỗ trống duy nhất: `{{NHÓM: …}}` ở slide bìa (README.md §Quy ước chỗ trống).

Mạch trình bày: năm phần như báo cáo tiến độ yêu cầu (dữ liệu, tính năng, bằng chứng, đã làm và chưa làm, kế hoạch), kể bằng một câu chuyện: server đang chạy thật trên Internet, và bảy kẻ tấn công lần lượt thử phá nó. Mỗi kẻ tấn công là một nhóm cơ chế theo OWASP MASVS như đề cương khuyến nghị (README.md §Yêu cầu, R7). Tỷ số đưa ra trước, bằng chứng đi sau, phần chưa làm nói rõ như phần đã làm.

## 1. Bảy cách tấn công một thư viện · 0:20
Bố cục: bia
- ShelfTap · báo cáo tiến độ bảo mật ứng dụng di động
- {{NHÓM: tên thành viên, lớp, giảng viên, ngày trình bày}}
Nguồn: mốc kiểm tra main @ 6da6f4d, nhánh làm cứng gộp sau đó và bản triển khai ngày 15/12/2026 (EVIDENCE.md §Addendum, §Addendum 2); security/EVIDENCE.md; security/phan-tich-du-lieu-ma-hoa.md

## 2. Server này đang chạy, ngay lúc này · 0:45
Phần: A · Mở đầu
![Trang tải ứng dụng trên server demo](anh/may-chu-demo.png)
- https://103-188-242-182.sslip.io, mở được từ bất kỳ đâu
- HTTPS bằng chứng chỉ Let's Encrypt, APK release đã ký, mỗi lần đẩy mã lên main thì CI kiểm thử rồi tự triển khai
- Câu hỏi của buổi hôm nay: nếu bạn muốn phá nó, bạn sẽ làm gì, và cái gì chặn bạn lại?
Nguồn: SEC-82 · [[ST SEC-82]]; SEC-101 · [[ST SEC-101]]; SEC-102 · [[ST SEC-102]]; deploy/README.md

## 3. Tỷ số trước, giải thích sau · 0:45
Phần: A · Mở đầu
[[TABLE status]]
- [[N status=VERIFIED]] trên [[N]] cơ chế có kiểm thử tự động chạy xanh
- SEC-84 đến SEC-99: nhánh làm cứng gộp sau đợt kiểm tra; SEC-100 đến SEC-104: thêm khi triển khai lên máy chủ thật
Nguồn: security/EVIDENCE.md, bảng "Count by status", §Addendum và §Addendum 2; build.py đếm lại mỗi lần chạy

## 4. Một luật chơi duy nhất · 0:40
Phần: A · Mở đầu
- Ứng dụng chỉ yêu cầu. Server quyết định.
- Trọng tâm: ứng dụng Android của thành viên; server, thẻ Java Card và desktop/kiosk là phía ứng dụng dựa vào
- Khung chấm điểm: OWASP MASVS v2, tám nhóm STORAGE, CRYPTO, AUTH, NETWORK, PLATFORM, CODE, RESILIENCE, PRIVACY
- Mỗi cơ chế một trạng thái: **VERIFIED** (mã nguồn + kiểm thử xanh), **IMPLEMENTED** (có mã, chưa có kiểm thử), PARTIAL, PLANNED, KNOWN LIMIT
Nguồn: CLAUDE.md (Key security rule); security/README.md (Scope); OWASP MASVS https://mas.owasp.org/MASVS/; EVIDENCE.md §Status vocabulary

## 5. Kho báu nằm ở đâu · 0:50
Phần: B · Dữ liệu và lưu trữ
![Luồng dữ liệu và ranh giới tin cậy](out/img/luong-du-lieu.png)
Nguồn: SEC-22 · [[ST SEC-22]]; SEC-35 · [[ST SEC-35]]; SEC-52 · [[ST SEC-52]]; SEC-53 · [[ST SEC-53]]; SEC-79 · [[ST SEC-79]]; phan-tich-du-lieu-ma-hoa.md §1, §3

## 6. Trong kho báu có gì · 0:45
Phần: B · Dữ liệu và lưu trữ
| Nhóm dữ liệu | Ví dụ | Nơi lưu | Số mục |
|---|---|---|---|
| Định danh và cá nhân | họ tên, email, ngày sinh, CCCD, số điện thoại, ảnh, lịch sử mượn | PostgreSQL; ảnh chỉ trên thẻ | [[PT sec=1.1]] (§1.1) |
| Tài chính nội bộ | số dư ví, sổ cái, lệnh nạp QR, tiền phạt | PostgreSQL, không nằm trên thẻ | [[PT sec=1.2]] (§1.2) |
| Xác thực và khoá | mật khẩu (băm), PIN, token, khoá thẻ, khoá Keystore, bí mật SHELFTAP_* | chip thẻ, Keystore, RAM, biến môi trường, PostgreSQL (chỉ băm) | [[PT sec=1.3]] (§1.3) |
| Vận hành và công khai | nhật ký kiểm toán, bộ đếm đăng nhập sai, mã thiết bị, cài đặt app, danh mục sách, tài khoản thủ thư | PostgreSQL; DataStore Android | [[PT sec=1.4]] (§1.4) |
- Tổng cộng [[PT sec=all]] mục dữ liệu, mỗi mục có nơi tạo, mọi nơi lưu, ai đọc, thời gian lưu và path:line
Nguồn: security/phan-tich-du-lieu-ma-hoa.md §1.1 đến §1.4

## 7. Luật nói gì về kho báu · 0:45
Phần: B · Dữ liệu và lưu trữ
- Khung hiện hành: Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP, hiệu lực từ 01/01/2026; Nghị định 13/2023/NĐ-CP đã hết hiệu lực toàn bộ cùng ngày (NĐ 356 Điều 42 khoản 2)
| Dữ liệu | Phân loại | Căn cứ |
|---|---|---|
| Họ tên, ngày sinh, ảnh chân dung, số điện thoại, CCCD, email | cơ bản | NĐ 356 Điều 3 khoản 1, 2, 6, 7, 10 |
| Lịch sử mượn, đặt trước, tên sách trong nhắc hạn | đối chiếu mục nhạy cảm; dự án bảo vệ ở mức tương đương | NĐ 356 Điều 4 khoản 1 và khoản 2 |
| Ví, sổ cái, tiền phạt | chưa thuộc điểm k (nạp tiền đang mô phỏng) | NĐ 356 Điều 3 khoản 11; Điều 4 khoản 1 điểm k |
| Mật khẩu, PIN, token, khoá | biện pháp kỹ thuật, không phải dữ liệu định danh điện tử | Luật 91 Điều 37 khoản 1 điểm c; Điều 12 khoản 3 |
| Danh mục sách, cài đặt trên máy | không phải dữ liệu cá nhân | Luật 91 Điều 2 khoản 1 |
- Mã hoá xong vẫn là dữ liệu cá nhân (Luật 91 Điều 12 khoản 1)
Nguồn: phan-tich-du-lieu-ma-hoa.md §2; Luật 91/2025/QH15 https://vbpl.vn/van-ban/chi-tiet/luat-bao-ve-du-lieu-ca-nhan-so-91-2025-qh15--179252; NĐ 356/2025/NĐ-CP https://vbpl.vn/van-ban/chi-tiet/nghi-dinh-so-356-2025-nd-cp-quy-dinh-chi-tiet-mot-so-dieu-va-bien-phap-thi-hanh-luat-bao-ve-du-lieu-ca-nhan--187276

## 8. Cất ở đâu: chọn gì, loại gì · 0:50
Phần: B · Dữ liệu và lưu trữ
| Dữ liệu | Nơi lưu đã chọn | Phương án đã loại | Trạng thái |
|---|---|---|---|
| Khoá RSA, DK, PIN | chip thẻ, không rời chip | lưu ở server hoặc điện thoại, sao chép được | SEC-49 · [[ST SEC-49]]; SEC-44 · [[ST SEC-44]] |
| Hồ sơ và ảnh thẻ | EEPROM, mã hoá AES-128-CBC; ảnh không lưu ở server | lưu rõ, hoặc cho đọc qua NFC | SEC-47 · [[ST SEC-47]]; SEC-52 · [[ST SEC-52]] |
| Số dư ví, sổ cái, lịch sử | PostgreSQL, nguồn chân lý duy nhất | lưu tiền trên thẻ (rollback EEPROM) | SEC-35 · [[ST SEC-35]]; SEC-36 · [[ST SEC-36]] |
| Refresh token Android | DataStore, AES-256-GCM, khoá Keystore | SharedPreferences rõ, EncryptedSharedPreferences | SEC-53 · [[ST SEC-53]]; SEC-54 · [[ST SEC-54]] |
| Access token; token desktop | chỉ RAM | ghi ra tệp hoặc SQLite | SEC-73 · [[ST SEC-73]] |
| Mật khẩu | không lưu, chỉ băm Argon2id | mã hoá đối xứng | SEC-01 · [[ST SEC-01]] |
| Bí mật server | biến môi trường, tạo ngay trên máy chủ | ghi cứng trong mã | SEC-33 · [[ST SEC-33]]; SEC-102 · [[ST SEC-102]] |
Nguồn: phan-tich-du-lieu-ma-hoa.md §3; SPEC.md §8 (tiền không nằm trên thẻ); EVIDENCE.md các SEC-nn trong bảng

## 9. Khoá bằng gì · 0:50
Phần: B · Dữ liệu và lưu trữ
| Dữ liệu | Thuật toán và tham số | Khoá | Trạng thái |
|---|---|---|---|
| Mật khẩu | Argon2id, m=19 456 KiB, t=2, p=1, salt riêng | salt ngẫu nhiên mỗi mật khẩu | SEC-01 · [[ST SEC-01]] |
| Refresh token (server) | SHA-256 của token 256 bit ngẫu nhiên | không cần khoá | SEC-07 · [[ST SEC-07]] |
| Refresh token (Android) | AES-256-GCM, IV 12 byte, thẻ 128 bit, AAD | Keystore (StrongBox, nếu không có thì TEE) | SEC-53 · [[ST SEC-53]]; SEC-54 · [[ST SEC-54]] |
| Access token | HS256, 15 phút | SHELFTAP_JWT_KEY từ 32 byte | SEC-06 · [[ST SEC-06]] |
| Hồ sơ, ảnh trên thẻ | AES-128-CBC, IV ngẫu nhiên mỗi lần ghi | DK, bọc bởi KEK_pin và K_admin | SEC-48 · [[ST SEC-48]] |
| Chữ ký thẻ (C7) | RSA-2048, RSASSA-PKCS1-v1_5, SHA-256 | khoá riêng sinh trên chip | SEC-49 · [[ST SEC-49]] |
| Đường truyền | TLS 1.3 và 1.2 | chứng chỉ Let's Encrypt ở Caddy | SEC-101 · [[ST SEC-101]]; SEC-72 · [[ST SEC-72]] |
| CCCD, ngày sinh, số điện thoại | chưa mã hoá | | SEC-79 · [[ST SEC-79]] |
Nguồn: phan-tich-du-lieu-ma-hoa.md §4.1, §4.2; OWASP Password Storage Cheat Sheet https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html; NIST SP 800-38D https://csrc.nist.gov/pubs/sp/800/38/d/final

## 10. Bảy kẻ tấn công · 0:40
Phần: C · Tính năng bảo mật
| # | Kẻ tấn công | Muốn lấy | Nhóm MASVS |
|---|---|---|---|
| 1 | Kẻ đoán mật khẩu | tài khoản | AUTH |
| 2 | Kẻ nhặt được token | phiên đăng nhập | AUTH, STORAGE, CRYPTO |
| 3 | Kẻ ngồi cùng Wi-Fi quán cà phê | token, dữ liệu trên đường truyền | NETWORK |
| 4 | Người nhặt được thẻ thư viện | hồ sơ, ảnh, quyền đăng nhập | AUTH, CRYPTO |
| 5 | Thành viên sửa app để mượn chùa | sách, tiền trong ví | AUTH, CODE |
| 6 | Người cầm điện thoại không phải của mình | lịch sử đọc | PLATFORM, RESILIENCE, PRIVACY |
| 7 | Kẻ nhắm thẳng vào máy chủ | mọi thứ | CODE, NETWORK, STORAGE |
- Và một kẻ thứ tám ở cuối phần này
- Bảng đầy đủ: security/threat-model.md (bản nháp 3), mỗi mối đe doạ có STRIDE, biện pháp, mã SEC và trạng thái
Nguồn: security/threat-model.md §3 đến §5; EVIDENCE.md, dòng "Threat stopped / standard" của từng SEC-nn ở các slide 11 đến 17

## 11. Kẻ số 1: đoán mật khẩu · 1:00
Phần: C · Tính năng bảo mật · MASVS-AUTH
| Kẻ tấn công thử | Bị chặn bởi | Bằng chứng |
|---|---|---|
| Thử hàng nghìn mật khẩu vào một tài khoản | 5 lần sai trong 15 phút thì khoá, HTTP 423 | SEC-04 · [[ST SEC-04]]; AuthTest#fiveFailuresLockTheAccountForTheWindow |
| Thử từ một máy, nhiều tài khoản | 20 yêu cầu đăng nhập mỗi phút mỗi IP, HTTP 429 | SEC-05 · [[ST SEC-05]] |
| Dò xem email nào có tài khoản | sai mật khẩu và email không tồn tại trả cùng một lỗi | SEC-02 · [[ST SEC-02]] |
| Lấy bảng mật khẩu rồi bẻ ngoại tuyến | Argon2id, m=19 456 KiB, t=2, p=1 | SEC-01 · [[ST SEC-01]] |
| Mật khẩu yếu như 12345678 | mới phải dài 8 đến 128 ký tự (ít hơn 15 ký tự NIST khuyến nghị, rủi ro đã chấp nhận), có danh sách chặn | SEC-90 · [[ST SEC-90]] |
- Còn hở: khoá theo tên đăng nhập, nên kẻ xấu có thể cố ý khoá nạn nhân 15 phút (SEC-04, D3)
Nguồn: EVIDENCE.md SEC-01, 02, 04, 05, 90; OWASP Password Storage Cheat Sheet; NIST SP 800-63B-4

## 12. Kẻ số 2: nhặt được token · 1:00
Phần: C · Tính năng bảo mật · MASVS-AUTH, STORAGE, CRYPTO
![Vòng đời token trên Android](out/img/vong-doi-token.png)
- Access token 15 phút, chỉ ở RAM; phiên bị thu hồi thì token chết ngay: SEC-06 · [[ST SEC-06]]; SEC-73 · [[ST SEC-73]]; SEC-84 · [[ST SEC-84]]
- Refresh token: server chỉ lưu SHA-256, máy lưu AES-256-GCM khoá Keystore; dùng lại token cũ thì cả họ bị thu hồi: SEC-07 · [[ST SEC-07]]; SEC-53 · [[ST SEC-53]]; SEC-56 · [[ST SEC-56]]
Nguồn: EVIDENCE.md SEC-06, 07, 53, 54, 56, 73, 84; RFC 9700 §4.14 https://www.rfc-editor.org/rfc/rfc9700; RFC 8725 https://www.rfc-editor.org/rfc/rfc8725

## 13. Kẻ số 3: ngồi cùng Wi-Fi quán cà phê · 0:50
Phần: C · Tính năng bảo mật · MASVS-NETWORK
| Kẻ tấn công thử | Bị chặn bởi | Bằng chứng |
|---|---|---|
| Đọc gói tin trên Wi-Fi công cộng | chỉ HTTPS; app cấm cleartext; HTTP bị chuyển sang HTTPS | SEC-66 · [[ST SEC-66]]; SEC-101 · [[ST SEC-101]] |
| Cài một CA giả để chen giữa | bản release ghim ba gốc của Let's Encrypt; thiếu hai pin thì build lỗi | SEC-65 · [[ST SEC-65]]; SEC-97 · [[ST SEC-97]] |
| Chứng chỉ đúng nhưng của tên miền khác | desktop kiểm tra hostname | SEC-72 · [[ST SEC-72]] |
| Chứng chỉ không có trong nhật ký CT | Android 16 trở lên từ chối | SEC-98 · [[ST SEC-98]] |
- Đổi lại: ghim gốc thì app tin mọi chứng chỉ Let's Encrypt của tên miền, nên máy chủ chỉ được dùng Let's Encrypt
Nguồn: EVIDENCE.md SEC-65, 66, 72, 82, 97, 98, 101; deploy/README.md (Certificate pins); MASVS-NETWORK https://mas.owasp.org/MASVS/

## 14. Kẻ số 4: nhặt được thẻ thư viện · 0:50
Phần: C · Tính năng bảo mật · MASVS-AUTH, CRYPTO
![Phân cấp khoá trên thẻ](out/img/khoa-the.png)
- PIN sai 3 lần thì thẻ khoá: SEC-44 · [[ST SEC-44]]; mỗi nonce đăng nhập chỉ dùng một lần: SEC-14 · [[ST SEC-14]]; khoá RSA không rời chip: SEC-49 · [[ST SEC-49]]
- Còn hở: KEK suy ra từ PIN 6 số, dump được chip thì dò 10^6 PIN ngoại tuyến (SEC-48 · [[ST SEC-48]]); chưa thử trên thẻ thật (SEC-52 · [[ST SEC-52]])
Nguồn: EVIDENCE.md SEC-14, 44, 47, 48, 49, 52; smart-card/card-spec.md; RFC 8017 §8.2 https://www.rfc-editor.org/rfc/rfc8017

## 15. Kẻ số 5: sửa app để mượn chùa · 1:00
Phần: C · Tính năng bảo mật · MASVS-AUTH, CODE
| Kẻ tấn công thử | Bị chặn bởi | Bằng chứng |
|---|---|---|
| Sửa app để tự cho mình mượn | app chỉ gửi yêu cầu; server kiểm tra chính sách trong một giao dịch khoá dòng | SEC-22 · [[ST SEC-22]]; LoanTest#twoMembersTappingTheSameTagNeverBothWin |
| Gửi một yêu cầu mượn hai lần | mỗi lần chạm một Idempotency-Key | SEC-95 · [[ST SEC-95]] |
| Gọi API của nhân viên | route không liệt kê thì từ chối (denyAll) | SEC-11 · [[ST SEC-11]]; StaffMemberTest#memberEndpointsNeedAStaffToken |
| Đổi mã số để xem khoản mượn của người khác | trả 404 như không tồn tại | SEC-12 · [[ST SEC-12]]; LoanTest#anotherMembersLoanLooksLikeAnUnknownOne |
| Tiêu một số dư hai lần | ghi nợ không âm, mỗi thay đổi một dòng sổ cái | SEC-36 · [[ST SEC-36]]; SEC-37 · [[ST SEC-37]]; SEC-38 · [[ST SEC-38]] |
| Spam API | 120 yêu cầu mỗi phút mỗi tài khoản | SEC-89 · [[ST SEC-89]] |
Nguồn: EVIDENCE.md SEC-11, 12, 22, 36, 37, 38, 89, 95; CLAUDE.md (Key security rule); OWASP ASVS 4.0.3 V4.1 https://github.com/OWASP/ASVS/tree/v4.0.3/4.0/en

## 16. Kẻ số 6: cầm điện thoại không phải của mình · 0:50
Phần: C · Tính năng bảo mật · MASVS-PLATFORM, RESILIENCE, PRIVACY
| Kẻ tấn công thử | Bị chặn bởi | Bằng chứng |
|---|---|---|
| Mở lịch sử đọc trên máy đang đăng nhập | xem lịch sử, tải dữ liệu, xoá tài khoản phải nhập mật khẩu trong 15 phút gần nhất | SEC-87 · [[ST SEC-87]] |
| Chụp màn hình, xem ảnh trong danh sách ứng dụng gần đây | FLAG_SECURE cho cả cửa sổ | SEC-63 · [[ST SEC-63]] |
| Sao lưu app sang máy khác | allowBackup=false, chỉ MainActivity được export | SEC-61 · [[ST SEC-61]] |
| Dùng thẻ để xem lịch sử | phiên thẻ chỉ chứng minh sở hữu, không xem được lịch sử | SEC-13 · [[ST SEC-13]] |
| Máy root, chữ ký app bị đổi | app cảnh báo, server vẫn là nơi quyết định | SEC-67 · [[ST SEC-67]] |
- Quyền riêng tư: tắt ghi lịch sử, sau 365 ngày gỡ liên kết thành viên khỏi khoản mượn đã trả: SEC-27 · [[ST SEC-27]]; SEC-94 · [[ST SEC-94]]
Nguồn: EVIDENCE.md SEC-13, 27, 61, 63, 67, 87, 94; Luật 91/2025/QH15 Điều 3 khoản 3, Điều 14 (URL ở D2)

## 17. Kẻ số 7: nhắm thẳng vào máy chủ · 0:50
Phần: C · Tính năng bảo mật · MASVS-CODE, NETWORK, STORAGE
| Kẻ tấn công thử | Bị chặn bởi | Bằng chứng |
|---|---|---|
| Đoán mật khẩu SSH | chỉ đăng nhập bằng khoá; tường lửa chỉ mở 22, 80, 443 | SEC-100 · [[ST SEC-100]] |
| Gọi thẳng vào PostgreSQL hoặc cổng 8080 | không mở ra Internet, chỉ Caddy nhận kết nối | SEC-100 · [[ST SEC-100]]; SEC-101 · [[ST SEC-101]] |
| Giả IP qua X-Forwarded-For để lách giới hạn | server chỉ tin header từ địa chỉ của Caddy | SEC-101 · [[ST SEC-101]] |
| Phát hành bản APK giả | khoá ký không nằm trong repo, chỉ trong secret của CI | SEC-102 · [[ST SEC-102]] |
| Xoá hoặc làm hỏng dữ liệu | sao lưu mỗi đêm, giữ 14 ngày | SEC-103 · [[ST SEC-103]] |
- Còn hở: server demo chạy profile dev, có nút nạp tiền giả lập (SEC-104 · [[ST SEC-104]]); bản sao lưu nằm trên cùng máy
Nguồn: EVIDENCE.md SEC-100 đến SEC-104 (§Addendum 2); security/threat-model.md T48, T49, T50; deploy/README.md

## 18. Bảng tỷ số theo MASVS · 0:35
Phần: C · Tính năng bảo mật
[[TABLE matrix]]
Nguồn: security/EVIDENCE.md; nhóm MASVS xếp theo mục đích cơ chế (co-che.tsv, README.md §Từ vựng); bảng đầy đủ ở báo cáo, Phụ lục A

## 19. Kẻ số 8, chưa có gì chặn: bản sao cơ sở dữ liệu · 0:50
Phần: C · Tính năng bảo mật · MASVS-STORAGE, PRIVACY
- Ai có bản sao CSDL (kể cả một bản sao lưu bị lộ) thì đọc được CCCD, ngày sinh, số điện thoại: SEC-79 · [[ST SEC-79]]; SEC-103 · [[ST SEC-103]]
| Tiêu chí | pgcrypto trong PostgreSQL | AES-256-GCM ở ứng dụng | AES-256-GCM và blind index HMAC (đề xuất) |
|---|---|---|---|
| Khi lộ bản sao DB hoặc DBA xem | kém: khoá đi qua câu SQL | tốt: DB chỉ thấy bản mã | tốt: hai khoá K_data, K_index nằm ngoài DB |
| Tìm kiếm khớp toàn phần và UNIQUE | quét bảng hoặc mã hoá tất định | không hỗ trợ trực tiếp | tìm O(1) bằng chỉ mục trên blind index |
| Xoay khoá | phức tạp ở tầng SQL | dễ, gắn phiên bản khoá | dễ, gắn phiên bản khoá |
Nguồn: phan-tich-du-lieu-ma-hoa.md §5.2; EVIDENCE.md SEC-79, SEC-103; NIST SP 800-38D https://csrc.nist.gov/pubs/sp/800/38/d/final; FIPS 198-1 https://csrc.nist.gov/pubs/fips/198-1/final; Luật 91 Điều 12 khoản 1

## 20. Bằng chứng: kiểm thử đã chạy · 0:50
Phần: D · Bằng chứng và tiến độ
[[TABLE tests]]
- Hai lần chạy ngày 08/12/2026, không dùng bộ nhớ đệm: đợt kiểm tra ở main @ 6da6f4d, và sau khi gộp nhánh làm cứng ở ed509eb8
- Từ 15/12/2026 CI chạy kiểm thử server và Android mỗi lần đẩy mã lên main, đạt thì mới triển khai (SEC-99 · [[ST SEC-99]])
- Chưa có kết quả quét độc lập (MobSF, JADX); kiểm thử instrumented của Android chưa chạy cho phần bảo mật
Nguồn: security/evidence/test-runs/*.txt và test-runs/after-merge/*.txt; EVIDENCE.md §Test runs, SEC-99

## 21. Demo: tấn công thật · 2:00
Phần: D · Bằng chứng và tiến độ
- Bước 1, kẻ số 4: ba PIN sai vào thẻ mô phỏng, LibraryCardAppletTest#threeWrongPinsBlockTheCard (SEC-44 · [[ST SEC-44]])
- Bước 2, kẻ số 2: sửa một byte trong refresh token đã mã hoá, AesGcmTest (SEC-53 · [[ST SEC-53]])
- Bước 3, kẻ số 1: sáu lần đăng nhập sai vào server đang chạy trên Internet, lần thứ sáu nhận HTTP 423 (SEC-04 · [[ST SEC-04]])
- Dự phòng: kết quả đã chạy ở security/presentation/demo-log/
Nguồn: security/presentation/PLAYBOOK.md §6; demo-log/demo1-card-pin.txt, demo2-android-aesgcm.txt, demo3-server-lockout.txt, demo4-live-lockout.txt

## 22. Đã xong, chưa xong · 1:00
Phần: D · Bằng chứng và tiến độ
| Hạng mục | Trạng thái | Còn thiếu |
|---|---|---|
| Ví: khoá dòng chống tranh chấp | SEC-37 · [[ST SEC-37]] | chưa có kiểm thử gọi song song vào CSDL thật |
| Khoá sinh trắc học cho token | SEC-55 · [[ST SEC-55]] | chưa chạy trên điện thoại có vân tay |
| Tự đăng xuất khi không hoạt động | SEC-57 · [[ST SEC-57]]; SEC-96 · [[ST SEC-96]] | phần nối trong MainActivity và khi mở lạnh chưa chạy trên điện thoại |
| Server demo công khai | SEC-104 · [[ST SEC-104]] | đang chạy profile dev; tắt trước khi có người dùng thật |
| Sao lưu | SEC-103 · [[ST SEC-103]] | chưa có bản ngoài máy chủ, chưa thử khôi phục |
| CI, Certificate Transparency | SEC-99 · [[ST SEC-99]]; SEC-98 · [[ST SEC-98]] | job dependency graph lỗi vì repo chưa bật; CT chưa chạy trên Android 16 |
| Webhook thanh toán, mã hoá cột CCCD, thẻ thật | SEC-78 · [[ST SEC-78]]; SEC-79 · [[ST SEC-79]]; SEC-80 · [[ST SEC-80]] | chưa có mã |
| Chức năng quản trị | SEC-81 · [[ST SEC-81]] | chưa có mã |
- Tổng: [[N status=PARTIAL]] PARTIAL, [[N status="KNOWN LIMIT"]] KNOWN LIMIT, [[N status=PLANNED]] PLANNED
Nguồn: security/EVIDENCE.md, mục SEC-37, 55, 57, 78 đến 81, 96, 98, 99, 103, 104 và "Not done (PLANNED)"

## 23. Phát hiện từ đợt kiểm tra · 0:45
Phần: D · Bằng chứng và tiến độ
- F-1: mã, giao diện và đặc tả từng trích Nghị định 13/2023 đã hết hiệu lực; đã thay bằng Luật 91/2025/QH15 và NĐ 356/2025 (SEC-83 · [[ST SEC-83]])
- F-2 đến F-5: cờ toàn vẹn chỉ ghi ở nhật ký đăng nhập; chỉ hộp thoại nạp QR tạm dừng đồng hồ 60 giây; FLAG_SECURE cho cả cửa sổ; ví chưa có kiểm thử cho ràng buộc và trigger
- F-6: chưa cấu hình pin; đã đóng khi triển khai ngày 15/12/2026 (SEC-65 · [[ST SEC-65]])
- F-7, F-8: [[T module=desktop field=skip]] ca desktop bị bỏ qua, Android instrumented chưa chạy; dịch vụ gợi ý sách trên máy chưa có trong README cũ
- Sau đợt kiểm tra: nhánh làm cứng thêm SEC-84 đến SEC-99, trong đó access token chết ngay khi phiên bị thu hồi (SEC-84 · [[ST SEC-84]])
Nguồn: security/EVIDENCE.md §Audit findings (F-1 đến F-8), §Old README check, §Addendum và §Addendum 2

## 24. Kế hoạch tiếp theo · 0:50
Phần: D · Bằng chứng và tiến độ
| Thứ tự | Việc | Gắn với |
|---|---|---|
| 1 | Mã hoá cột CCCD, ngày sinh, số điện thoại bằng AES-256-GCM và blind index | SEC-79 · [[ST SEC-79]]; phan-tich §5.2 |
| 2 | Máy chủ: tắt profile dev, sao lưu ra ngoài máy và tập khôi phục | SEC-104 · [[ST SEC-104]]; SEC-103 · [[ST SEC-103]]; threat-model T50 |
| 3 | Desktop: nút báo mất thẻ và tạm ngưng thành viên (API server đã có) | SEC-15 · [[ST SEC-15]]; SEC-91 · [[ST SEC-91]]; threat-model T36 |
| 4 | Quét MobSF và JADX trên chính APK đang phát hành, xác minh từng phát hiện | đề cương R4, R8 |
| 5 | Kiểm thử song song cho ví; chạy test instrumented; bật dependency graph | SEC-37 · [[ST SEC-37]]; SEC-55 · [[ST SEC-55]]; SEC-99 · [[ST SEC-99]] |
| 6 | Webhook cổng thanh toán thật có chữ ký HMAC | SEC-78 · [[ST SEC-78]] |
| 7 | Thẻ thật (file CAP), chức năng quản trị | SEC-80 · [[ST SEC-80]]; SEC-81 · [[ST SEC-81]] |
- Mốc thời gian: {{NHÓM: nhóm chốt ngày cho từng việc}}
Nguồn: security/EVIDENCE.md §Not done; security/threat-model.md §6; phan-tich-du-lieu-ma-hoa.md §5; đề cương nhóm (README.md §Yêu cầu, R4 và R8)

## 25. Tỷ số cuối · 0:30
Phần: E · Kết thúc
- Bảy kẻ tấn công: mỗi kẻ gặp ít nhất một lớp chặn có bằng chứng, và khe hở còn lại của từng kẻ đã được ghi tên
- Kẻ số 8, bản sao cơ sở dữ liệu, chưa có gì chặn: SEC-79 là việc số 1
- [[N status=VERIFIED]] trên [[N]] cơ chế đã có kiểm thử tự động xanh; [[N status=PLANNED]] chưa làm
- Không tuyên bố an toàn tuyệt đối: phần còn hở đã nói ở từng kẻ tấn công và ở slide 22
- Xin cảm ơn thầy cô và các bạn; mời đặt câu hỏi
Nguồn: security/EVIDENCE.md (số đếm do build.py tính); slide 11 đến 19, 22, 24

## D1. Thành phần và trạng thái · 0:00
Phần: Dự phòng
![Số cơ chế theo thành phần và trạng thái](out/img/tien-do.png)
Nguồn: security/EVIDENCE.md; thành phần xếp theo co-che.tsv

## D2. Căn cứ pháp lý và chuẩn · 0:00
Phần: Dự phòng
- Luật 91/2025/QH15 (Điều 2, 3, 12, 14, 37, 38): https://vbpl.vn/van-ban/chi-tiet/luat-bao-ve-du-lieu-ca-nhan-so-91-2025-qh15--179252
- NĐ 356/2025/NĐ-CP (Điều 3, 4, 42): https://vbpl.vn/van-ban/chi-tiet/nghi-dinh-so-356-2025-nd-cp-quy-dinh-chi-tiet-mot-so-dieu-va-bien-phap-thi-hanh-luat-bao-ve-du-lieu-ca-nhan--187276
- OWASP MASVS v2: https://mas.owasp.org/MASVS/ ; ASVS 4.0.3: https://github.com/OWASP/ASVS/tree/v4.0.3/4.0/en
- NIST SP 800-38D: https://csrc.nist.gov/pubs/sp/800/38/d/final ; SP 800-38A: https://csrc.nist.gov/pubs/sp/800/38/a/final
- RFC 8725 (JWT): https://www.rfc-editor.org/rfc/rfc8725 ; RFC 9700: https://www.rfc-editor.org/rfc/rfc9700 ; RFC 8017: https://www.rfc-editor.org/rfc/rfc8017
- OWASP Password Storage Cheat Sheet: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
Nguồn: security/EVIDENCE.md §Sources; phan-tich-du-lieu-ma-hoa.md §6

## D3. Hạn chế đã biết · 0:00
Phần: Dự phòng
| Hạn chế | Mã |
|---|---|
| Phiên sống tối đa 90 ngày; NIST SP 800-63B-4 khuyên tối đa 30 ngày ở AAL1 | SEC-86 · [[ST SEC-86]] |
| Bộ giới hạn tần suất nằm trong RAM của một node | SEC-05 · [[ST SEC-05]]; SEC-89 · [[ST SEC-89]] |
| Khoá tài khoản theo tên đăng nhập: kẻ xấu có thể khoá nạn nhân 15 phút | SEC-04 · [[ST SEC-04]] |
| CCCD, ngày sinh, số điện thoại lưu rõ trong PostgreSQL; kết nối DB mặc định không TLS | SEC-79 · [[ST SEC-79]] |
| KEK = SHA-256(salt và PIN 6 số): dump chip có thể dò 10^6 PIN offline | SEC-48 · [[ST SEC-48]] |
| Ký thẻ không cần PIN: chuyển tiếp một nonce còn sống chưa bị giao thức ngăn | SEC-14 · [[ST SEC-14]]; SEC-49 · [[ST SEC-49]] |
| Kiểm tra toàn vẹn thiết bị chạy ở client, máy root bỏ qua được | SEC-67 · [[ST SEC-67]] |
| Ghim ba gốc Let's Encrypt, không ghim khoá của server: mọi chứng chỉ Let's Encrypt cho tên miền đều được tin | SEC-65 · [[ST SEC-65]] |
| Server demo chạy profile dev (nạp tiền giả lập); sao lưu nằm trên cùng máy, chưa thử khôi phục | SEC-104 · [[ST SEC-104]]; SEC-103 · [[ST SEC-103]] |
| Thẻ thật chưa có: 6986, nội dung EEPROM, thời gian RSA chưa thử trên phần cứng | SEC-52 · [[ST SEC-52]]; SEC-80 · [[ST SEC-80]] |
Nguồn: security/EVIDENCE.md §Known limits and gaps (đây là 10 dòng chính)

## D4. Lệnh chạy kiểm thử · 0:00
Phần: Dự phòng
- Mốc: main @ 6da6f4d (đợt kiểm tra) và ed509eb8 (sau khi gộp); JDK 21, Gradle 9.4.1 (CLAUDE.md); ngày 08/12/2026
- Thẻ, server, desktop: ./gradlew :card:test :server:test :desktop:test (server cần Docker cho Testcontainers)
- Android: cd android && ./gradlew testDebugUnitTest
- Chạy lại một ca: ./gradlew :card:test --rerun --tests 'shelftap.card.LibraryCardAppletTest.threeWrongPinsBlockTheCard'
- Tấn công thử trên server demo: bash security/presentation/demo-khoa-tai-khoan.sh (sáu lần đăng nhập sai bằng một email bịa, lần thứ sáu trả 423)
- Log đầy đủ và kết quả từng ca: security/evidence/test-runs/*.txt và test-runs/after-merge/*.txt; log demo: security/presentation/demo-log/
Nguồn: CLAUDE.md §Commands; security/evidence/test-runs/; security/presentation/demo-log/

## D5. Đối chiếu yêu cầu của đề cương · 0:00
Phần: Dự phòng
| Yêu cầu | Trạng thái |
|---|---|
| R1 bảng số liệu, ảnh công cụ, video demo | một phần: chưa có video; có demo trên server thật |
| R3 năm tiêu chí bảo mật (token, bí mật, TLS, đầu vào, phiên) | đáp ứng (slide 11 đến 17) |
| R4, R8 MobSF, JADX và kiểm tra thủ công độc lập | chưa làm |
| R7 cấu trúc theo tám nhóm MASVS | đáp ứng một phần: chưa đối chiếu MASTG |
| R10 nói rõ giới hạn (pentest, pháp lý, backend) | đáp ứng |
Nguồn: security/presentation/README.md §Yêu cầu của giảng viên; đề cương nhóm (build.py outline, các đoạn P48, P115, P117, P132, P167, Bảng 16)
