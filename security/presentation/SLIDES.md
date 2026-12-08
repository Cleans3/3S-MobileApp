# SLIDES.md — dàn ý slide: Bảo mật ứng dụng di động ShelfTap (báo cáo tiến độ)

Nguồn duy nhất cho số thứ tự, tiêu đề và thời lượng của slide. `build.py` đọc tệp này để sinh `out/Slide-BaoMat.pptx` và bảng thời lượng trong `KICH-BAN.md`, `PLAYBOOK.md`. Lời thoại ở `KICH-BAN.md`; ghi chú người trình bày trong pptx lấy từ đó.

**Cú pháp mỗi slide** (build.py kiểm tra, sai cú pháp là dừng):

- `## N. Tiêu đề · m:ss` slide chính; `## DN. Tiêu đề · 0:00` slide dự phòng, không tính giờ.
- `Phần: …` nhãn phần; `Bố cục: bia` cho slide bìa.
- `- ý` gạch đầu dòng (thụt 2 dấu cách là cấp 2); bảng Markdown; `![chú thích](đường/dẫn)` ảnh, tương đối với thư mục này.
- `Nguồn: …` bắt buộc ở mọi slide, in nhỏ ở chân slide. Mọi con số và khẳng định có nguồn: mã SEC-nn trong `security/EVIDENCE.md`, mục trong `security/phan-tich-du-lieu-ma-hoa.md`, hoặc văn bản gốc (luật, chuẩn) kèm URL.
- Số đếm, bảng trạng thái và trạng thái cạnh mã SEC-nn là macro hai ngoặc vuông (ví dụ N, ST, T, PT, TABLE) do build.py tính từ EVIDENCE.md (README.md §Cách build). Không gõ tay.
- Chỗ trống duy nhất: `{{NHÓM: …}}` ở slide bìa (README.md §Quy ước chỗ trống).

Mạch trình bày: năm phần, nhóm cơ chế theo OWASP MASVS như đề cương khuyến nghị (README.md §Yêu cầu, R7).

## 1. Bảo mật ứng dụng di động ShelfTap · 0:20
Bố cục: bia
- Báo cáo tiến độ, chủ đề bảo mật ứng dụng di động
- {{NHÓM: tên thành viên, lớp, giảng viên, ngày trình bày}}
Nguồn: mốc kiểm tra main @ 6da6f4d, cộng nhánh làm cứng gộp sau đó (EVIDENCE.md §Addendum); security/EVIDENCE.md; security/phan-tich-du-lieu-ma-hoa.md

## 2. Nội dung và tiến độ tổng quát · 0:40
Phần: A · Mở đầu
- Năm phần: dữ liệu và nơi lưu trữ, tính năng theo MASVS, bằng chứng, đã làm và chưa làm, kế hoạch
[[TABLE status]]
- [[N status=VERIFIED]] trên [[N]] cơ chế đã được kiểm chứng bằng kiểm thử tự động chạy xanh
- [[N batch=audit]] cơ chế từ đợt kiểm tra ở main @ 6da6f4d; [[N batch=merge]] cơ chế (SEC-84 đến SEC-99) do nhánh làm cứng thêm sau đó
Nguồn: security/EVIDENCE.md, bảng "Count by status" và §Addendum; build.py đếm lại mỗi lần chạy

## 3. Phạm vi và cách kiểm chứng · 0:40
Phần: A · Mở đầu
- Trọng tâm: ứng dụng Android của thành viên; server, thẻ Java Card và desktop/kiosk là phía mà ứng dụng dựa vào
- Nguyên tắc: ứng dụng chỉ yêu cầu, server quyết định cho mượn hay không
- Khung: OWASP MASVS v2, tám nhóm STORAGE, CRYPTO, AUTH, NETWORK, PLATFORM, CODE, RESILIENCE, PRIVACY
- Trạng thái dùng thống nhất: **VERIFIED** (mã nguồn + kiểm thử xanh), **IMPLEMENTED** (có mã, chưa có kiểm thử), PARTIAL, PLANNED, KNOWN LIMIT
Nguồn: CLAUDE.md (Key security rule); security/README.md (Scope); OWASP MASVS https://mas.owasp.org/MASVS/; EVIDENCE.md §Status vocabulary

## 4. ShelfTap: ai giữ dữ liệu nào · 0:50
Phần: B · Dữ liệu và lưu trữ
![Luồng dữ liệu và ranh giới tin cậy](out/img/luong-du-lieu.png)
Nguồn: SEC-22 · [[ST SEC-22]]; SEC-35 · [[ST SEC-35]]; SEC-52 · [[ST SEC-52]]; SEC-53 · [[ST SEC-53]]; SEC-79 · [[ST SEC-79]]; phan-tich-du-lieu-ma-hoa.md §1, §3

## 5. Các loại dữ liệu trong đề tài · 0:50
Phần: B · Dữ liệu và lưu trữ
| Nhóm dữ liệu | Ví dụ | Nơi lưu | Số mục |
|---|---|---|---|
| Định danh và cá nhân | họ tên, email, ngày sinh, CCCD, số điện thoại, ảnh, lịch sử mượn | PostgreSQL; ảnh chỉ trên thẻ | [[PT sec=1.1]] (§1.1) |
| Tài chính nội bộ | số dư ví, sổ cái, lệnh nạp QR, tiền phạt | PostgreSQL, không nằm trên thẻ | [[PT sec=1.2]] (§1.2) |
| Xác thực và khoá | mật khẩu (băm), PIN, token, khoá thẻ, khoá Keystore, bí mật SHELFTAP_* | chip thẻ, Keystore, RAM, biến môi trường, PostgreSQL (chỉ băm) | [[PT sec=1.3]] (§1.3) |
| Vận hành và công khai | nhật ký kiểm toán, bộ đếm đăng nhập sai, mã thiết bị, cài đặt app, danh mục sách, tài khoản thủ thư | PostgreSQL; DataStore Android | [[PT sec=1.4]] (§1.4) |
- Tổng cộng [[PT sec=all]] mục dữ liệu, mỗi mục có nơi tạo, mọi nơi lưu, ai đọc, thời gian lưu và path:line
Nguồn: security/phan-tich-du-lieu-ma-hoa.md §1.1 đến §1.4

## 6. Phân loại theo Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP · 0:50
Phần: B · Dữ liệu và lưu trữ
- Khung hiện hành từ 01/01/2026; Nghị định 13/2023/NĐ-CP đã hết hiệu lực toàn bộ cùng ngày (NĐ 356 Điều 42 khoản 2)
| Dữ liệu | Phân loại | Căn cứ |
|---|---|---|
| Họ tên, ngày sinh, ảnh chân dung, số điện thoại, CCCD, email | cơ bản | NĐ 356 Điều 3 khoản 1, 2, 6, 7, 10 |
| Lịch sử mượn, đặt trước, tên sách trong nhắc hạn | đối chiếu mục nhạy cảm; dự án bảo vệ ở mức tương đương | NĐ 356 Điều 4 khoản 1 và khoản 2 |
| Ví, sổ cái, tiền phạt | chưa thuộc điểm k (nạp tiền đang mô phỏng) | NĐ 356 Điều 3 khoản 11; Điều 4 khoản 1 điểm k |
| Mật khẩu, PIN, token, khoá | biện pháp kỹ thuật, không phải dữ liệu định danh điện tử | Luật 91 Điều 37 khoản 1 điểm c; Điều 12 khoản 3 |
| Danh mục sách, cài đặt trên máy | không phải dữ liệu cá nhân | Luật 91 Điều 2 khoản 1 |
- Mã hoá xong vẫn là dữ liệu cá nhân (Luật 91 Điều 12 khoản 1)
Nguồn: phan-tich-du-lieu-ma-hoa.md §2; Luật 91/2025/QH15 https://vbpl.vn/van-ban/chi-tiet/luat-bao-ve-du-lieu-ca-nhan-so-91-2025-qh15--179252; NĐ 356/2025/NĐ-CP https://vbpl.vn/van-ban/chi-tiet/nghi-dinh-so-356-2025-nd-cp-quy-dinh-chi-tiet-mot-so-dieu-va-bien-phap-thi-hanh-luat-bao-ve-du-lieu-ca-nhan--187276

## 7. Nơi lưu trữ: chọn gì, loại gì · 1:00
Phần: B · Dữ liệu và lưu trữ
| Dữ liệu | Nơi lưu đã chọn | Phương án đã loại | Trạng thái |
|---|---|---|---|
| Khoá RSA, DK, PIN | chip thẻ, không rời chip | lưu ở server hoặc điện thoại, sao chép được | SEC-49 · [[ST SEC-49]]; SEC-44 · [[ST SEC-44]] |
| Hồ sơ và ảnh thẻ | EEPROM, mã hoá AES-128-CBC; ảnh không lưu ở server | lưu rõ, hoặc cho đọc qua NFC | SEC-47 · [[ST SEC-47]]; SEC-52 · [[ST SEC-52]] |
| Số dư ví, sổ cái, lịch sử | PostgreSQL, nguồn chân lý duy nhất | lưu tiền trên thẻ (rollback EEPROM) | SEC-35 · [[ST SEC-35]]; SEC-36 · [[ST SEC-36]] |
| Refresh token Android | DataStore, AES-256-GCM, khoá Keystore | SharedPreferences rõ, EncryptedSharedPreferences | SEC-53 · [[ST SEC-53]]; SEC-54 · [[ST SEC-54]] |
| Access token; token desktop | chỉ RAM | ghi ra tệp hoặc SQLite | SEC-73 · [[ST SEC-73]] |
| Mật khẩu | không lưu, chỉ băm Argon2id | mã hoá đối xứng | SEC-01 · [[ST SEC-01]] |
| Bí mật server | biến môi trường | ghi cứng trong mã | SEC-33 · [[ST SEC-33]] |
Nguồn: phan-tich-du-lieu-ma-hoa.md §3; SPEC.md §8 (tiền không nằm trên thẻ); EVIDENCE.md các SEC-nn trong bảng

## 8. Mã hoá theo từng loại dữ liệu · 1:00
Phần: B · Dữ liệu và lưu trữ
| Dữ liệu | Thuật toán và tham số | Khoá | Trạng thái |
|---|---|---|---|
| Mật khẩu | Argon2id, m=19 456 KiB, t=2, p=1, salt riêng | salt ngẫu nhiên mỗi mật khẩu | SEC-01 · [[ST SEC-01]] |
| Refresh token (server) | SHA-256 của token 256 bit ngẫu nhiên | không cần khoá | SEC-07 · [[ST SEC-07]] |
| Refresh token (Android) | AES-256-GCM, IV 12 byte, thẻ 128 bit, AAD | Keystore (StrongBox, nếu không có thì TEE) | SEC-53 · [[ST SEC-53]]; SEC-54 · [[ST SEC-54]] |
| Access token | HS256, 15 phút | SHELFTAP_JWT_KEY từ 32 byte | SEC-06 · [[ST SEC-06]] |
| Hồ sơ, ảnh trên thẻ | AES-128-CBC, IV ngẫu nhiên mỗi lần ghi | DK, bọc bởi KEK_pin và K_admin | SEC-48 · [[ST SEC-48]] |
| Chữ ký thẻ (C7) | RSA-2048, RSASSA-PKCS1-v1_5, SHA-256 | khoá riêng sinh trên chip | SEC-49 · [[ST SEC-49]] |
| Đường truyền | TLS 1.3 và 1.2 | chứng chỉ server | SEC-34 · [[ST SEC-34]]; SEC-72 · [[ST SEC-72]] |
| CCCD, ngày sinh, số điện thoại | chưa mã hoá | | SEC-79 · [[ST SEC-79]] |
Nguồn: phan-tich-du-lieu-ma-hoa.md §4.1, §4.2; OWASP Password Storage Cheat Sheet https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html; NIST SP 800-38D https://csrc.nist.gov/pubs/sp/800/38/d/final

## 9. Mã hoá cột CCCD, ngày sinh, số điện thoại: so sánh phương án · 0:45
Phần: B · Dữ liệu và lưu trữ
| Tiêu chí | pgcrypto trong PostgreSQL | AES-256-GCM ở ứng dụng | AES-256-GCM và blind index HMAC (đề xuất) |
|---|---|---|---|
| Khi lộ bản sao DB hoặc DBA xem | kém: khoá đi qua câu SQL | tốt: DB chỉ thấy bản mã | tốt: hai khoá K_data, K_index nằm ngoài DB |
| Tìm kiếm khớp toàn phần và UNIQUE | quét bảng hoặc mã hoá tất định | không hỗ trợ trực tiếp | tìm O(1) bằng chỉ mục trên blind index |
| Xoay khoá | phức tạp ở tầng SQL | dễ, gắn phiên bản khoá | dễ, gắn phiên bản khoá |
- SEC-79 · [[ST SEC-79]]: chưa có mã; đề xuất phương án 3, AAD gắn member.id
- Mã hoá xong vẫn là dữ liệu cá nhân, vẫn cần phân quyền và kiểm toán (Luật 91 Điều 12 khoản 1)
Nguồn: phan-tich-du-lieu-ma-hoa.md §5.2; NIST SP 800-38D https://csrc.nist.gov/pubs/sp/800/38/d/final; FIPS 198-1 https://csrc.nist.gov/pubs/fips/198-1/final

## 10. Mối đe doạ chính và biện pháp tương ứng · 0:50
Phần: B · Dữ liệu và lưu trữ
| Kịch bản | Tài sản | Biện pháp |
|---|---|---|
| Đoán mật khẩu từ xa | tài khoản | SEC-04 · [[ST SEC-04]]; SEC-05 · [[ST SEC-05]]; SEC-01 · [[ST SEC-01]] |
| Lấy được token, kể cả sau khi đăng xuất | phiên đăng nhập | SEC-07 · [[ST SEC-07]]; SEC-53 · [[ST SEC-53]]; SEC-84 · [[ST SEC-84]] |
| Nhặt được điện thoại đang mở hoặc kiosk bỏ quên | lịch sử, dữ liệu, ví | SEC-87 · [[ST SEC-87]]; SEC-85 · [[ST SEC-85]]; SEC-76 · [[ST SEC-76]] |
| Nhặt được thẻ | hồ sơ, ảnh, quyền đăng nhập | SEC-44 · [[ST SEC-44]]; SEC-47 · [[ST SEC-47]]; SEC-52 · [[ST SEC-52]] |
| Nghe lén hoặc chen giữa mạng | token, dữ liệu | SEC-34 · [[ST SEC-34]]; SEC-66 · [[ST SEC-66]]; SEC-65 · [[ST SEC-65]] |
| Người dùng vượt quyền | dữ liệu người khác | SEC-11 · [[ST SEC-11]]; SEC-12 · [[ST SEC-12]]; SEC-26 · [[ST SEC-26]] |
| Sao chép thẻ, phát lại thách thức | thẻ | SEC-14 · [[ST SEC-14]]; SEC-49 · [[ST SEC-49]] |
| Lấy được bản sao CSDL | CCCD, số điện thoại | SEC-79 · [[ST SEC-79]] |
| Điện thoại root hoặc bị can thiệp | dữ liệu trên máy | SEC-67 · [[ST SEC-67]]; SEC-64 · [[ST SEC-64]] |
- Bảng đầy đủ: security/threat-model.md (bản nháp 2), mỗi mối đe doạ có STRIDE, trạng thái và mã SEC
Nguồn: security/EVIDENCE.md, dòng "Threat stopped / standard" của từng SEC-nn trong bảng; security/threat-model.md §4

## 11. Danh sách tính năng bảo mật theo nhóm MASVS · 0:50
Phần: C · Tính năng bảo mật
[[TABLE matrix]]
Nguồn: security/EVIDENCE.md; nhóm MASVS xếp theo mục đích cơ chế (co-che.tsv, README.md §Từ vựng); bảng đầy đủ ở báo cáo, Phụ lục A

## 12. Xác thực và phiên đăng nhập (MASVS-AUTH) · 1:15
Phần: C · Tính năng bảo mật · MASVS-AUTH
| Cơ chế | Cách hoạt động | Vì sao chọn | Bằng chứng |
|---|---|---|---|
| Mật khẩu | Argon2id, m=19 456 KiB, t=2, p=1; mật khẩu mới 15 đến 128 ký tự, có danh sách chặn | mức tối thiểu của OWASP; NIST SP 800-63B-4 | SEC-01 · [[ST SEC-01]]; SEC-90 · [[ST SEC-90]]; PasswordPolicyApiTest#fourteenCharactersAreTooShortAndFifteenAreEnough |
| Khoá tài khoản | 5 lần sai trong 15 phút thì khoá, HTTP 423 | chặn đoán mật khẩu song song | SEC-04 · [[ST SEC-04]]; AuthTest#fiveFailuresLockTheAccountForTheWindow |
| Access token | JWT HS256, 15 phút, kiểu at+jwt, có aud; phiên bị thu hồi thì token bị từ chối ngay | chặn alg:none và token sai mục đích (RFC 8725) | SEC-06 · [[ST SEC-06]]; SEC-88 · [[ST SEC-88]]; SEC-84 · [[ST SEC-84]]; SessionListTest#aLogoutEndsTheAccessTokenAtOnceToo |
| Refresh token | 256 bit, chỉ lưu SHA-256, xoay vòng; dùng lại thì thu hồi cả họ | RFC 9700 §4.14 | SEC-07 · [[ST SEC-07]]; AuthTest#refreshRotatesAndReuseRevokesTheFamily |
| Phiên trên Android | 1 lần refresh và 1 lần thử lại mỗi 401; TOKEN_REUSED xoá kho và đăng xuất | server thu hồi, app dọn theo | SEC-56 · [[ST SEC-56]]; AuthRefreshTest#tokenReusedOnRefreshWipesTheVaultAndLogsOut |
| Quản lý phiên | thành viên xem và kết thúc phiên; tối đa 5 phiên, sống tối đa 90 ngày; lịch sử, export, xoá tài khoản cần đăng nhập mật khẩu trong 15 phút | ASVS V3.3, V3.7 | SEC-85 · [[ST SEC-85]]; SEC-86 · [[ST SEC-86]]; SEC-87 · [[ST SEC-87]] |
| Khoá sinh trắc, tự đăng xuất | logic đã test; giới hạn không hoạt động giữ được sau khi app bị tắt hẳn; chưa chạy trên máy có vân tay | | SEC-55 · [[ST SEC-55]]; SEC-57 · [[ST SEC-57]]; SEC-96 · [[ST SEC-96]] |
Nguồn: EVIDENCE.md SEC-01, 04, 06, 07, 55, 56, 57, 84 đến 88, 90, 96; RFC 8725 §3.1-3.2 https://www.rfc-editor.org/rfc/rfc8725; RFC 9700 §4.14 https://www.rfc-editor.org/rfc/rfc9700

## 13. Lưu trữ và mật mã trên thiết bị (MASVS-STORAGE, CRYPTO) · 1:00
Phần: C · Tính năng bảo mật · MASVS-STORAGE, CRYPTO
![Vòng đời token trên Android](out/img/vong-doi-token.png)
- SEC-53 · [[ST SEC-53]]: AesGcmTest#aChangedBlobIsRejected; SEC-54 · [[ST SEC-54]]: khoá không xuất được, chưa có kiểm thử tự động
Nguồn: EVIDENCE.md SEC-06, 07, 53, 54, 56; RFC 9700 §4.14 https://www.rfc-editor.org/rfc/rfc9700; NIST SP 800-38D https://csrc.nist.gov/pubs/sp/800/38/d/final

## 14. Giao tiếp mạng (MASVS-NETWORK) · 0:50
Phần: C · Tính năng bảo mật · MASVS-NETWORK
| Cơ chế | Cách hoạt động | Bằng chứng |
|---|---|---|
| Server chỉ phục vụ TLS | cổng 8443, không có cổng HTTP, TLS 1.3 và 1.2 | SEC-34 · [[ST SEC-34]]; xem application.yml:22 |
| Ứng dụng chỉ dùng TLS | RESTRICTED_TLS, không chuyển hướng, cấm cleartext, release chỉ tin CA hệ thống | SEC-66 · [[ST SEC-66]]; xem Net.kt:42 |
| Desktop kiểm tra chứng chỉ và hostname | JDK CA cộng đúng một chứng chỉ dev; chỉ nhận https | SEC-72 · [[ST SEC-72]]; HttpLibraryApiTest#theTrustedCertificateOnTheWrongHostIsRejected |
| Ghim chứng chỉ (bản release) | bản release thiếu hai pin thì build lỗi; kiểm thử bắt tay TLS thật; chưa có server production nên chưa có bản release có pin | SEC-65 · [[ST SEC-65]]; SEC-97 · [[ST SEC-97]]; SEC-82 · [[ST SEC-82]] |
| Certificate Transparency | bật từ Android 16, chứng chỉ không có trong nhật ký CT bị từ chối | SEC-98 · [[ST SEC-98]] |
Nguồn: EVIDENCE.md SEC-34, 65, 66, 72, 82, 97, 98 (path:line trong từng mục); MASVS-NETWORK https://mas.owasp.org/MASVS/

## 15. Thẻ thư viện và NFC · 0:55
Phần: C · Tính năng bảo mật · MASVS-AUTH, CRYPTO, PLATFORM
![Phân cấp khoá trên thẻ](out/img/khoa-the.png)
- SEC-44 · [[ST SEC-44]]: LibraryCardAppletTest#threeWrongPinsBlockTheCard; SEC-14 · [[ST SEC-14]]: CardLoginTest#aNonceWorksOnceOnly; SEC-49 · [[ST SEC-49]]; SEC-48 · [[ST SEC-48]]; SEC-52 · [[ST SEC-52]] (chưa thử trên thẻ thật)
Nguồn: EVIDENCE.md SEC-14, 18, 44, 47, 48, 49, 52; smart-card/card-spec.md; RFC 8017 §8.2 https://www.rfc-editor.org/rfc/rfc8017

## 16. Server quyết định: phân quyền, nghiệp vụ, ví · 1:00
Phần: C · Tính năng bảo mật · MASVS-AUTH, CODE
| Cơ chế | Cách hoạt động | Bằng chứng |
|---|---|---|
| Phân quyền theo vai trò | route nào không liệt kê thì từ chối (denyAll) | SEC-11 · [[ST SEC-11]]; StaffMemberTest#memberEndpointsNeedAStaffToken |
| Chống IDOR | đối tượng của người khác trả 404, không phải 403 | SEC-12 · [[ST SEC-12]]; LoanTest#anotherMembersLoanLooksLikeAnUnknownOne |
| Mượn sách | một giao dịch khoá dòng thành viên rồi bản sách, kiểm tra chính sách; mỗi lần chạm một Idempotency-Key | SEC-22 · [[ST SEC-22]]; SEC-95 · [[ST SEC-95]]; LoanTest#twoMembersTappingTheSameTagNeverBothWin |
| Giới hạn tần suất, tạm ngưng | 120 yêu cầu mỗi phút mỗi tài khoản; nhân viên tạm ngưng thì mọi phiên kết thúc ngay | SEC-89 · [[ST SEC-89]]; SEC-91 · [[ST SEC-91]] |
| Xác thực bước cao hơn | phiên thẻ chỉ chứng minh sở hữu: không xem lịch sử, không đổi riêng tư | SEC-13 · [[ST SEC-13]]; CardLoginTest#aCardSessionLendsButCannotReadHistoryOrChangePrivacy |
| Ví | ghi nợ không âm, mỗi thay đổi một dòng sổ cái | SEC-36 · [[ST SEC-36]]; SEC-37 · [[ST SEC-37]]; SEC-38 · [[ST SEC-38]] |
| Nhật ký kiểm toán | chỉ ghi thêm bằng trigger | SEC-26 · [[ST SEC-26]] |
Nguồn: EVIDENCE.md SEC-11, 12, 13, 22, 26, 36, 37, 38, 89, 91, 95; OWASP ASVS 4.0.3 V4.1 https://github.com/OWASP/ASVS/tree/v4.0.3/4.0/en

## 17. Nền tảng, chống can thiệp và quyền riêng tư · 0:55
Phần: C · Tính năng bảo mật · MASVS-PLATFORM, RESILIENCE, PRIVACY
| Nhóm | Cơ chế | Trạng thái |
|---|---|---|
| PLATFORM | allowBackup=false, chỉ MainActivity được export, cấm cleartext | SEC-61 · [[ST SEC-61]] |
| PLATFORM | FLAG_SECURE cho cả cửa sổ, chặn overlay | SEC-63 · [[ST SEC-63]] |
| RESILIENCE | R8 thu gọn mã và xoá toàn bộ Log | SEC-64 · [[ST SEC-64]] |
| RESILIENCE | cờ root, emulator, debugger, chữ ký sai: cảnh báo, không quyết định | SEC-67 · [[ST SEC-67]]; IntegrityTest#rootSignals |
| PRIVACY | tắt ghi lịch sử, hết hạn lưu 365 ngày thì gỡ liên kết thành viên, kể cả trong nhật ký kiểm toán | SEC-27 · [[ST SEC-27]]; SEC-94 · [[ST SEC-94]]; PrivacyTest#retentionUnlinksReturnedLoansAfterTheRetentionPeriod |
| PRIVACY | tải xuống toàn bộ dữ liệu; xoá tài khoản, từ chối khi còn sách, phạt hoặc tiền trong ví | SEC-92 · [[ST SEC-92]]; SEC-93 · [[ST SEC-93]] |
| PRIVACY | nhắc hạn và gợi ý sách tính trên điện thoại, không dùng dịch vụ push | SEC-68 · [[ST SEC-68]]; SEC-70 · [[ST SEC-70]] |
Nguồn: EVIDENCE.md SEC-27, 61, 63, 64, 67, 68, 70, 92, 93, 94; Luật 91/2025/QH15 Điều 3 khoản 3, Điều 14 (URL ở D2)

## 18. Kiểm chứng: kiểm thử đã chạy · 1:00
Phần: D · Bằng chứng và tiến độ
[[TABLE tests]]
- Hai lần chạy ngày 08/12/2026, không dùng bộ nhớ đệm: đợt kiểm tra ở main @ 6da6f4d, và sau khi gộp nhánh làm cứng ở ed509eb8; kết quả từng ca ở security/evidence/test-runs/
- Đợt kiểm tra bỏ qua [[T module=desktop field=skip]] ca giao diện desktop vì JRE không có màn hình; lần chạy sau khi gộp có màn hình nên cả [[T run=merge module=desktop field=total]] ca desktop đạt
- Chưa có kết quả quét độc lập (MobSF, JADX); kiểm thử instrumented của Android chưa chạy
Nguồn: security/evidence/test-runs/*.txt và test-runs/after-merge/*.txt; EVIDENCE.md §Test runs

## 19. Demo · 2:00
Phần: D · Bằng chứng và tiến độ
- Bước 1 (thẻ): chạy ca LibraryCardAppletTest#threeWrongPinsBlockTheCard, chứng minh SEC-44 · [[ST SEC-44]]
- Bước 2 (Android): chạy AesGcmTest, chứng minh SEC-53 · [[ST SEC-53]]
- Bước 3 (server): chạy ca AuthTest#fiveFailuresLockTheAccountForTheWindow, chứng minh SEC-04 · [[ST SEC-04]]
- Mở dòng SEC tương ứng trong security/EVIDENCE.md sau mỗi bước
- Dự phòng: kết quả đã chạy ở security/presentation/demo-log/
Nguồn: security/presentation/PLAYBOOK.md §6; demo-log/demo1-card-pin.txt, demo2-android-aesgcm.txt, demo3-server-lockout.txt

## 20. Đã xong, chưa xong · 1:00
Phần: D · Bằng chứng và tiến độ
| Hạng mục | Trạng thái | Còn thiếu |
|---|---|---|
| Ví: khoá dòng chống tranh chấp | SEC-37 · [[ST SEC-37]] | chưa có kiểm thử gọi song song vào CSDL thật |
| Khoá sinh trắc học cho token | SEC-55 · [[ST SEC-55]] | chưa chạy trên điện thoại có vân tay |
| Tự đăng xuất khi không hoạt động | SEC-57 · [[ST SEC-57]]; SEC-96 · [[ST SEC-96]] | phần nối trong MainActivity và khi mở lạnh chưa chạy trên điện thoại |
| Ghim chứng chỉ bản release | SEC-65 · [[ST SEC-65]] | bản release bắt buộc hai pin (SEC-97 · [[ST SEC-97]]) nhưng chưa có server production |
| CI, Dependabot, Certificate Transparency | SEC-99 · [[ST SEC-99]]; SEC-98 · [[ST SEC-98]] | đã cài đặt, chưa chạy lần nào |
| Webhook cổng thanh toán, mã hoá cột CCCD, thẻ thật | SEC-78 · [[ST SEC-78]]; SEC-79 · [[ST SEC-79]]; SEC-80 · [[ST SEC-80]] | chưa có mã |
| Chức năng quản trị, TLS production | SEC-81 · [[ST SEC-81]]; SEC-82 · [[ST SEC-82]] | chưa có mã |
- Tổng: [[N status=PARTIAL]] PARTIAL, [[N status="KNOWN LIMIT"]] KNOWN LIMIT, [[N status=PLANNED]] PLANNED
Nguồn: security/EVIDENCE.md, mục SEC-37, 55, 57, 65, 78 đến 82, 96 đến 99 và "Not done (PLANNED)"

## 21. Phát hiện từ đợt kiểm tra · 0:55
Phần: D · Bằng chứng và tiến độ
- F-1: mã, giao diện và đặc tả từng trích Nghị định 13/2023 đã hết hiệu lực; đã thay bằng Luật 91/2025/QH15 và NĐ 356/2025 (SEC-83 · [[ST SEC-83]])
- F-2, F-3, F-4: cờ toàn vẹn chỉ ghi ở nhật ký đăng nhập; chỉ hộp thoại nạp QR tạm dừng đồng hồ 60 giây; FLAG_SECURE áp dụng cho cả cửa sổ (SEC-26 · [[ST SEC-26]]; SEC-76 · [[ST SEC-76]]; SEC-63 · [[ST SEC-63]])
- F-5, F-6: ví chưa có kiểm thử cho ràng buộc, trigger và khoá dòng; chưa cấu hình pin (SEC-38 · [[ST SEC-38]]; SEC-65 · [[ST SEC-65]])
- F-7, F-8: [[T module=desktop field=skip]] ca desktop bị bỏ qua, Android instrumented chưa chạy; dịch vụ gợi ý sách trên máy chưa có trong README cũ (SEC-70 · [[ST SEC-70]])
- README cũ đã được kiểm lại từng dòng; chỗ sai đã sửa hoặc hạ trạng thái
- Sau đợt kiểm tra: nhánh làm cứng theo security/standards-check.md được gộp, thêm [[N batch=merge]] cơ chế; access token không còn sống thêm 15 phút sau khi phiên bị thu hồi (SEC-84 · [[ST SEC-84]])
Nguồn: security/EVIDENCE.md §Audit findings (F-1 đến F-8), §Old README check và §Addendum

## 22. Kế hoạch tiếp theo · 0:55
Phần: D · Bằng chứng và tiến độ
| Thứ tự | Việc | Gắn với |
|---|---|---|
| 1 | Mã hoá cột CCCD, ngày sinh, số điện thoại bằng AES-256-GCM và blind index | SEC-79 · [[ST SEC-79]]; phan-tich §5.2 |
| 2 | Desktop: nút báo mất thẻ và tạm ngưng thành viên (API server đã có) | SEC-15 · [[ST SEC-15]]; SEC-91 · [[ST SEC-91]]; threat-model T36 |
| 3 | Kiểm thử song song cho ví; chạy test instrumented, test giao diện desktop và CI lần đầu | SEC-37 · [[ST SEC-37]]; SEC-55 · [[ST SEC-55]]; SEC-76 · [[ST SEC-76]]; SEC-99 · [[ST SEC-99]] |
| 4 | Quét độc lập bằng MobSF và JADX, xác minh từng phát hiện | đề cương R4, R8 |
| 5 | Webhook cổng thanh toán thật có chữ ký HMAC | SEC-78 · [[ST SEC-78]] |
| 6 | Thẻ thật: file CAP, thử contactless trên phần cứng | SEC-80 · [[ST SEC-80]] |
| 7 | Production: chứng chỉ TLS, pin, chức năng quản trị | SEC-82 · [[ST SEC-82]]; SEC-81 · [[ST SEC-81]] |
- Mốc thời gian: {{NHÓM: nhóm chốt ngày cho từng việc}}
Nguồn: security/EVIDENCE.md §Not done; security/threat-model.md §6; phan-tich-du-lieu-ma-hoa.md §5; đề cương nhóm (README.md §Yêu cầu, R4 và R8)

## 23. Kết luận · 0:30
Phần: E · Kết thúc
- [[N status=VERIFIED]] trên [[N]] cơ chế đã có kiểm thử tự động xanh; [[N status=PLANNED]] chưa làm
- Nhóm AUTH: [[N group=AUTH status=VERIFIED]] trên [[N group=AUTH]] cơ chế đã kiểm chứng. Nhóm STORAGE: [[N group=STORAGE status=VERIFIED]] VERIFIED, [[N group=STORAGE status=IMPLEMENTED]] IMPLEMENTED, [[N group=STORAGE status=PLANNED]] PLANNED
- Chưa làm và hạn chế đã nói rõ, không tuyên bố an toàn tuyệt đối
- Xin cảm ơn thầy cô và các bạn; mời đặt câu hỏi
Nguồn: security/EVIDENCE.md (số đếm do build.py tính); slide 20, 22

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
| Thẻ thật chưa có: 6986, nội dung EEPROM, thời gian RSA chưa thử trên phần cứng | SEC-52 · [[ST SEC-52]]; SEC-80 · [[ST SEC-80]] |
Nguồn: security/EVIDENCE.md §Known limits and gaps (đây là 8 dòng chính)

## D4. Lệnh chạy kiểm thử · 0:00
Phần: Dự phòng
- Mốc: main @ 6da6f4d (đợt kiểm tra) và ed509eb8 (sau khi gộp); JDK 21, Gradle 9.4.1 (CLAUDE.md); ngày 08/12/2026
- Thẻ, server, desktop: ./gradlew :card:test :server:test :desktop:test (server cần Docker cho Testcontainers)
- Android: cd android && ./gradlew testDebugUnitTest
- Chạy lại một ca: ./gradlew :card:test --rerun --tests 'shelftap.card.LibraryCardAppletTest.threeWrongPinsBlockTheCard'
- Log đầy đủ và kết quả từng ca: security/evidence/test-runs/*.txt và test-runs/after-merge/*.txt; log demo: security/presentation/demo-log/
Nguồn: CLAUDE.md §Commands; security/evidence/test-runs/; security/presentation/demo-log/

## D5. Đối chiếu yêu cầu của đề cương · 0:00
Phần: Dự phòng
| Yêu cầu | Trạng thái |
|---|---|
| R1 bảng số liệu, ảnh công cụ, video demo | một phần: chưa có video |
| R3 năm tiêu chí bảo mật (token, bí mật, TLS, đầu vào, phiên) | đáp ứng (slide 12 đến 16) |
| R4, R8 MobSF, JADX và kiểm tra thủ công độc lập | chưa làm |
| R7 cấu trúc theo tám nhóm MASVS | đáp ứng một phần: chưa đối chiếu MASTG |
| R10 nói rõ giới hạn (pentest, pháp lý, backend) | đáp ứng |
Nguồn: security/presentation/README.md §Yêu cầu của giảng viên; đề cương nhóm (build.py outline, các đoạn P48, P115, P117, P132, P167, Bảng 16)
