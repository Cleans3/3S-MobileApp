# BÁO CÁO TIẾN ĐỘ: BẢO MẬT ỨNG DỤNG DI ĐỘNG SHELFTAP

**Chủ đề:** Bảo mật ứng dụng di động

**Nhóm:** {{NHÓM: tên thành viên, MSSV}}

**Lớp / Giảng viên:** {{NHÓM: lớp, giảng viên}}

**Mốc mã nguồn:** đợt kiểm tra ở nhánh `main`, commit `6da6f4d`; path:line của SEC-01 đến SEC-83 trỏ tới commit này. Nhánh làm cứng bảo mật gộp sau đó thêm SEC-84 đến SEC-99, path:line ở bản gộp (`EVIDENCE.md` §Addendum). Kiểm thử chạy lại ngày 08/12/2026 ở cả hai mốc. Ngày 15/12/2026 hệ thống được triển khai lên một máy chủ demo; SEC-100 đến SEC-104 ghi phần triển khai, kiểm tra bằng tay (`EVIDENCE.md` §Addendum 2).

**Ngày:** {{NHÓM: ngày nộp}}

<!-- PAGEBREAK -->

<!-- TOC -->

<!-- PAGEBREAK -->

## TÓM TẮT TIẾN ĐỘ

Báo cáo trình bày phần bảo mật của ShelfTap, ứng dụng thư viện NFC gồm ứng dụng Android cho thành viên, server Java kèm PostgreSQL, thẻ thư viện Java Card và ứng dụng desktop cho thủ thư và kiosk. Trọng tâm là ứng dụng Android; ba thành phần còn lại là phía mà ứng dụng dựa vào, theo nguyên tắc ứng dụng chỉ yêu cầu và server quyết định. Nhóm theo dõi [[N]] cơ chế bảo mật, mỗi cơ chế có mã SEC-nn trong `security/EVIDENCE.md`: [[N status=VERIFIED]] cơ chế đã kiểm chứng bằng kiểm thử tự động chạy xanh, [[N status=IMPLEMENTED]] đã cài đặt nhưng chưa có kiểm thử tự động, [[N status=PARTIAL]] làm một phần, [[N status="KNOWN LIMIT"]] còn hạn chế đã ghi nhận và [[N status=PLANNED]] mới có kế hoạch. Trong đó [[N batch=audit]] cơ chế có từ đợt kiểm tra, còn [[N batch=merge]] cơ chế do nhánh làm cứng thêm sau đợt kiểm tra: thu hồi access token ngay khi phiên kết thúc, quản lý phiên, quyền truy cập và xoá dữ liệu, chính sách mật khẩu, ghim chứng chỉ bắt buộc ở bản release, CI. Điều quan trọng nhất còn thiếu là cột CCCD, ngày sinh, số điện thoại còn lưu rõ trong PostgreSQL (SEC-79 · [[ST SEC-79]]); chưa có kết quả quét độc lập bằng MobSF hay JADX, chưa có video demo và chưa thử trên thẻ thật.

| Trạng thái | Ý nghĩa | Số cơ chế |
|---|---|---|
| VERIFIED | có mã nguồn (path:line) và kiểm thử tự động chạy xanh trong đợt kiểm tra này | [[N status=VERIFIED]] |
| IMPLEMENTED | có mã nguồn, chưa có kiểm thử tự động; ghi cách chứng minh thủ công | [[N status=IMPLEMENTED]] |
| PARTIAL | đã làm một phần; ghi phần còn thiếu | [[N status=PARTIAL]] |
| KNOWN LIMIT | đã làm, còn hạn chế đã ghi nhận | [[N status="KNOWN LIMIT"]] |
| PLANNED | có trong đặc tả hoặc tài liệu, chưa có mã | [[N status=PLANNED]] |
| **Tổng** | | **[[N]]** |

Nguồn: `security/EVIDENCE.md` bảng "Count by status" và §Addendum; số đếm do `build.py` tính lại mỗi lần tạo báo cáo.

## DANH MỤC TỪ VIẾT TẮT

| Viết tắt | Đầy đủ |
|---|---|
| AAD | Additional Authenticated Data (dữ liệu xác thực kèm theo trong AES-GCM) |
| AES | Advanced Encryption Standard |
| APDU | Application Protocol Data Unit (đơn vị lệnh của thẻ thông minh) |
| CCCD | Căn cước công dân |
| EEPROM | bộ nhớ ghi lại được trên chip thẻ |
| GCM | Galois/Counter Mode |
| HMAC | Hash-based Message Authentication Code |
| IDOR | Insecure Direct Object Reference |
| JWT | JSON Web Token |
| KEK | Key Encryption Key (khoá bọc khoá) |
| MASTG | OWASP Mobile Application Security Testing Guide |
| MASVS | OWASP Mobile Application Security Verification Standard |
| NĐ | Nghị định |
| NFC | Near Field Communication |
| PII | Personally Identifiable Information (dữ liệu định danh cá nhân) |
| RSA | Rivest–Shamir–Adleman |
| SEC-nn | mã cơ chế bảo mật, định nghĩa duy nhất trong `security/EVIDENCE.md` |
| TLS | Transport Layer Security |

## Chương 1. TỔNG QUAN

### 1.1. Bối cảnh và mục tiêu

Báo cáo này trình bày tiến độ phần bảo mật của ShelfTap: các tính năng bảo mật đã có, cách mỗi tính năng hoạt động, lý do lựa chọn, bằng chứng cho từng tính năng, và những phần chưa hoàn thành. Bảo mật là một trong ba chủ đề của dự án, bên cạnh thẻ thông minh và tối ưu hoá ứng dụng (`CLAUDE.md`, mục Project).

Bảo mật quan trọng với ShelfTap vì ứng dụng giữ dữ liệu cá nhân và dữ liệu tài chính nội bộ: họ tên, email, ngày sinh, CCCD, số điện thoại, ảnh chân dung, lịch sử mượn, số dư ví và sổ cái, cùng các bí mật xác thực như mật khẩu, PIN, token và khoá thẻ (`security/phan-tich-du-lieu-ma-hoa.md` §1, kiểm kê [[PT sec=all]] mục). Dự án coi lịch sử mượn sách là dữ liệu nhạy cảm (`CLAUDE.md`, Key security rule). Ứng dụng thành viên không giữ mật khẩu thẻ sách và không quyết định sách có được ra khỏi thư viện hay không; nó chỉ gửi yêu cầu mượn, còn server ghi nhận khoản mượn và cổng hoặc kiosk hỏi server về trạng thái.

Mục tiêu của báo cáo: (1) liệt kê mọi cơ chế bảo mật và chứng minh từng cái bằng mã nguồn và kiểm thử; (2) phân tích loại dữ liệu, nơi lưu trữ và phương án mã hoá tương ứng; (3) nói rõ phần đã xong và chưa xong; (4) đưa ra kế hoạch có thứ tự.

### 1.2. Ứng dụng ShelfTap

ShelfTap gồm bốn thành phần (`CLAUDE.md`, mục Current state; `SPEC.md`). Bảng dưới đếm số cơ chế bảo mật theo thành phần và trạng thái.

- **Ứng dụng Android** (Kotlin, Jetpack Compose): thành viên tìm sách, mượn bằng cách chạm thẻ sách NFC, đăng nhập bằng thẻ hoặc mật khẩu. Là thành phần trọng tâm của báo cáo.
- **Server** (Spring Boot, PostgreSQL): nơi quyết định mượn trả, phân quyền, ví, kiểm toán; hợp đồng giao tiếp ở `server/API.md`.
- **Thẻ thư viện** (Java Card applet): giữ khoá RSA, PIN, hồ sơ và ảnh mã hoá; chạy trong trình giả lập jCardSim vì chưa có thẻ thật.
- **Ứng dụng desktop** (JavaFX): quầy thủ thư và kiosk kiểu ATM, nói chuyện với thẻ qua PC/SC và với server qua HTTPS.

[[TABLE comp]]

![Luồng dữ liệu và ranh giới tin cậy](out/img/luong-du-lieu.png)

Nguồn: SEC-22, SEC-35, SEC-52, SEC-53, SEC-79 (trạng thái ở Chương 4); `security/phan-tich-du-lieu-ma-hoa.md` §1, §3.

### 1.3. Phạm vi đợt báo cáo

- **Được kiểm tra:** mã nguồn và kiểm thử tự động của bốn thành phần ở `main` @ `6da6f4d`, chạy lại ngày 08/12/2026 trên JDK 21 và Gradle 9.4.1 (`CLAUDE.md`, mục Commands); sau đó các cơ chế của nhánh làm cứng được ghi thêm và bốn bộ kiểm thử chạy lại ở bản gộp `ed509eb8`. SEC-01 đến SEC-83 không được kiểm tra lại ở bản gộp. Chia theo MASVS: [[N]] cơ chế vào tám nhóm.
- **Nằm ngoài phạm vi:** môi trường production có người dùng thật (đã có một máy chủ demo chỉ chứa dữ liệu mẫu; SEC-82, SEC-104), thẻ thật (chưa có file CAP; SEC-80), kiểm thử xâm nhập, xác nhận pháp lý, kiểm tra backend ngoài mã của nhóm. Đề cương xếp các mục này vào giới hạn (đề cương nhóm, Bảng 16 và P171).
- **Dữ liệu:** chỉ dữ liệu giả lập và ứng dụng của nhóm (đề cương P80).

### 1.4. Phương pháp kiểm chứng

Mỗi cơ chế mang đúng một trong năm trạng thái ở bảng tóm tắt. Một cơ chế là VERIFIED khi có mã nguồn và ít nhất một kiểm thử tự động chạy xanh trong đợt kiểm tra này; khi chỉ đọc mã hoặc cần phần cứng, cơ chế là IMPLEMENTED và EVIDENCE.md ghi cách chứng minh thủ công. Nhóm không dùng cảnh báo của một công cụ tự động làm bằng chứng (đề cương P117 và P185); chưa có kết quả quét độc lập nào, và báo cáo nói rõ điều đó ở mục 6.3.

Trình tự: (1) đọc mã và ghi path:line của từng cơ chế; (2) chạy lại toàn bộ kiểm thử, không dùng bộ nhớ đệm, ghi kết quả từng ca vào `security/evidence/test-runs/`; (3) chạy các lệnh grep tĩnh để chứng minh những điều "không có" (không có lời gọi Log, không ghi tệp ở desktop), ghi vào `security/evidence/static-checks.txt`; (4) rà lại từng dòng của README cũ, sửa chỗ sai hoặc hạ trạng thái (mục 7.1). Trạng thái chỉ dựa vào mã và kiểm thử đã chạy, không dựa vào kết luận của người viết mã hay của công cụ. Mọi số đếm trong báo cáo do `build.py` tính từ `EVIDENCE.md` và các tệp log, không gõ tay (đề cương P114: không điền số dự kiến).

Giới hạn của phương pháp: mỗi bộ kiểm thử chỉ chạy một lần ở một mốc, không lặp để lấy trung vị; kiểm thử jCardSim không thay được thẻ thật; kiểm thử server cần Docker cho Testcontainers.

### 1.5. Bố cục báo cáo

Chương 2 phân tích dữ liệu, nơi lưu trữ và phương án mã hoá. Chương 3 nêu mô hình đe doạ. Chương 4 liệt kê toàn bộ cơ chế theo tám nhóm MASVS. Chương 5 giải thích cách hoạt động và lý do chọn của các cơ chế chính. Chương 6 trình bày kiểm chứng. Chương 7 nêu tiến độ đã xong và chưa xong. Chương 8 đưa kế hoạch. Phụ lục A là bảng SEC-nn, B là lệnh kiểm thử, C đối chiếu yêu cầu của giảng viên.

## Chương 2. PHÂN TÍCH DỮ LIỆU, NƠI LƯU TRỮ VÀ PHƯƠNG ÁN MÃ HOÁ

Chương này tóm tắt `security/phan-tich-du-lieu-ma-hoa.md` (§1 đến §5); tệp đó giữ bảng đầy đủ kèm path:line.

### 2.1. Các loại dữ liệu trong đề tài

Kiểm kê có [[PT sec=all]] mục dữ liệu, chia bốn nhóm. Mỗi mục ghi nơi tạo, mọi nơi lưu, ai đọc, thời gian lưu và dòng mã chứng minh.

| Nhóm dữ liệu | Ví dụ | Nơi lưu | Số mục |
|---|---|---|---|
| Định danh và cá nhân | họ tên, email, ngày sinh, CCCD, số điện thoại, ảnh, lịch sử mượn | PostgreSQL; ảnh chỉ trên thẻ | [[PT sec=1.1]] (§1.1) |
| Tài chính nội bộ | số dư ví, sổ cái, lệnh nạp QR, tiền phạt | PostgreSQL, không nằm trên thẻ | [[PT sec=1.2]] (§1.2) |
| Xác thực và khoá | mật khẩu (băm), PIN, token, khoá thẻ, khoá Keystore, bí mật SHELFTAP_* | chip thẻ, Keystore, RAM, biến môi trường, PostgreSQL (chỉ băm) | [[PT sec=1.3]] (§1.3) |
| Vận hành và công khai | nhật ký kiểm toán, bộ đếm đăng nhập sai, mã thiết bị, cài đặt app, danh mục sách, tài khoản thủ thư | PostgreSQL; DataStore Android | [[PT sec=1.4]] (§1.4) |

### 2.2. Phân loại theo Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP

Khung pháp lý hiện hành là Luật Bảo vệ dữ liệu cá nhân 91/2025/QH15 và Nghị định 356/2025/NĐ-CP, cùng có hiệu lực từ 01/01/2026. Nghị định 13/2023/NĐ-CP đã hết hiệu lực toàn bộ từ 01/01/2026 (NĐ 356 Điều 42 khoản 2) và không còn được dùng làm căn cứ; các trích dẫn cũ trong mã, giao diện và đặc tả đã được thay bằng căn cứ hiện hành (SEC-83 · [[ST SEC-83]]); chỉ còn một comment trong migration `V1__schema.sql` đã áp dụng, giữ nguyên vì đổi một byte làm hỏng checksum Flyway.

| Dữ liệu | Phân loại | Căn cứ |
|---|---|---|
| Họ tên, ngày sinh, ảnh chân dung, số điện thoại, CCCD, email | cơ bản | NĐ 356 Điều 3 khoản 1, 2, 6, 7, 10 |
| Lịch sử mượn, đặt trước, tên sách trong nhắc hạn | đối chiếu mục nhạy cảm; dự án bảo vệ ở mức tương đương | NĐ 356 Điều 4 khoản 1 và khoản 2 |
| Ví, sổ cái, tiền phạt | chưa thuộc điểm k (nạp tiền đang mô phỏng) | NĐ 356 Điều 3 khoản 11; Điều 4 khoản 1 điểm k |
| Mật khẩu, PIN, token, khoá | biện pháp kỹ thuật, không phải dữ liệu định danh điện tử | Luật 91 Điều 37 khoản 1 điểm c; Điều 12 khoản 3 |
| Danh mục sách, cài đặt trên máy | không phải dữ liệu cá nhân | Luật 91 Điều 2 khoản 1 |

Hai điều cần đọc đúng. Thứ nhất, lịch sử mượn được nhóm đối chiếu với NĐ 356 Điều 4 khoản 1 và bảo vệ ở mức tương đương dữ liệu nhạy cảm; điểm l của khoản đó có thể không áp dụng nguyên văn cho lịch sử mượn, nên đây là cách đọc của nhóm. Thứ hai, dữ liệu đã mã hoá vẫn là dữ liệu cá nhân (Luật 91 Điều 12 khoản 1), nên mã hoá không thay được phân quyền và kiểm toán. Đây là phân tích kỹ thuật của nhóm, không phải tư vấn pháp lý và chưa có xác nhận của chuyên gia pháp lý (đề cương Bảng 16, P171). Nguồn: `phan-tich-du-lieu-ma-hoa.md` §2; văn bản gốc ở Tài liệu tham khảo [1] và [2].

### 2.3. Lựa chọn nơi lưu trữ

Kiến trúc tách dữ liệu theo mức tin cậy của môi trường: chip thẻ, CSDL server, Android Keystore, RAM, hoặc không lưu (`phan-tich` §3). Bảng dưới nêu lựa chọn, phương án đã loại và lý do.

| Dữ liệu | Nơi lưu đã chọn | Lý do | Phương án đã loại | Trạng thái |
|---|---|---|---|---|
| Khoá RSA, DK, PIN | chip thẻ, không rời chip | chip chống trích xuất, ký C7 và kiểm PIN ngay trong chip, nên có NFC cũng không sao chép được thẻ | lưu PIN ở server (mất ý nghĩa xác thực tại chip); lưu khoá riêng ở điện thoại hoặc tệp (sao chép là giả mạo được thẻ) | SEC-49 · [[ST SEC-49]]; SEC-44 · [[ST SEC-44]] |
| Hồ sơ và ảnh thẻ | EEPROM, mã hoá AES-128-CBC bằng DK; ảnh không lưu ở server | kiosk hiện ảnh sau khi nhập đúng PIN; không lưu ảnh ở server giảm dữ liệu hình ảnh tập trung | lưu rõ trên thẻ, hoặc cho đọc qua NFC (ai chạm điện thoại vào ví cũng đọc được CCCD, ảnh) | SEC-47 · [[ST SEC-47]]; SEC-52 · [[ST SEC-52]] |
| Số dư ví, sổ cái, lịch sử | PostgreSQL, nguồn chân lý duy nhất | khoá dòng và trigger chỉ ghi thêm chặn tấn công khôi phục trạng thái cũ của thẻ; tập trung việc gỡ liên kết lịch sử đúng hạn | lưu tiền trên thẻ (rollback EEPROM) hoặc trên Android (máy root sửa được) | SEC-35 · [[ST SEC-35]]; SEC-36 · [[ST SEC-36]] |
| Refresh token Android | DataStore, AES-256-GCM, khoá Keystore (StrongBox nếu có, TEE nếu không), tắt sao lưu | giữ phiên tối đa 30 ngày không nhập lại mật khẩu; khoá không xuất được; có thể gắn sinh trắc | SharedPreferences rõ; EncryptedSharedPreferences (Jetpack Security đã ngừng phát triển) | SEC-53 · [[ST SEC-53]]; SEC-54 · [[ST SEC-54]] |
| Access token; token desktop | chỉ RAM | token sống ngắn (15 phút) không sót lại trên đĩa; desktop dùng chung nên người sau không khôi phục được phiên trước | ghi tệp cấu hình hoặc SQLite | SEC-73 · [[ST SEC-73]] |
| Thông tin hiển thị ở kiosk; gợi ý sách Android | chỉ RAM của phiên | kiosk xoá giao diện khi rút thẻ, bấm Kết thúc hoặc 60 giây nhàn rỗi; gợi ý bị xoá khi hết phiên | cache SQLite hay Room cho lịch sử đọc (khó thu hồi khi người dùng tắt ghi lịch sử) | SEC-76 · [[ST SEC-76]]; SEC-70 · [[ST SEC-70]] |
| Mật khẩu | không lưu, chỉ băm Argon2id | băm một chiều; K_admin ở desktop chỉ tồn tại trong RAM lúc ISSUE rồi bị ghi đè | mã hoá đối xứng mật khẩu; lưu K_admin trong bảng card (một vụ lộ DB thành lộ mọi khoá quản trị) | SEC-01 · [[ST SEC-01]]; SEC-18 · [[ST SEC-18]] |
| Cấu hình nhắc hạn | DataStore chỉ giữ số ngày; báo thức giữ tên sách tạm thời | không dùng push của bên thứ ba nên tên sách không rời máy; mặc định ẩn tên ở màn hình khoá | push từ server; lưu cả danh sách sách đang mượn | SEC-68 · [[ST SEC-68]]; SEC-69 · [[ST SEC-69]] |
| Bí mật server | biến môi trường (`.env` bị git bỏ qua) | tách bí mật khỏi mã; khởi động từ chối khoá dưới 32 byte | ghi cứng trong application.yml hoặc commit .env | SEC-33 · [[ST SEC-33]] |

### 2.4. Phương án mã hoá tương ứng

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

Nguồn: `phan-tich` §4.1, §4.2; OWASP Password Storage Cheat Sheet [8]; NIST SP 800-38D [5]. Lưu ý: phan-tich §4.2 xếp ghim chứng chỉ ở mức PARTIAL; EVIDENCE.md xếp SEC-65 là IMPLEMENTED từ khi triển khai (trước đó là KNOWN LIMIT); báo cáo theo EVIDENCE.md.

### 2.5. Đề xuất

**Mã hoá cột CCCD, ngày sinh, số điện thoại (SEC-79 · [[ST SEC-79]]).** Hiện ba cột này lưu rõ. Ràng buộc của mã hiện tại: CCCD có chỉ mục duy nhất (`V1__schema.sql:18`), tìm kiếm của thủ thư khớp toàn chuỗi CCCD hoặc số điện thoại (`MemberRepository.java:31-32`), danh sách che CCCD còn bốn số cuối (SEC-28). Nhóm so sánh ba phương án:

| Tiêu chí | pgcrypto trong PostgreSQL | AES-256-GCM ở ứng dụng | AES-256-GCM và blind index HMAC (đề xuất) |
|---|---|---|---|
| Khi lộ bản sao CSDL hoặc DBA xem | kém: khoá đi qua câu SQL, cấu hình hoặc bộ nhớ tiến trình của máy CSDL | tốt: CSDL chỉ thấy bản mã, khoá nằm ngoài | tốt: hai khoá K_data và K_index nằm ngoài CSDL, lộ một khoá không phá lớp kia |
| Tìm kiếm khớp toàn phần và UNIQUE | quét bảng O(N) hoặc mã hoá tất định (kém an toàn vì lộ sự trùng lặp) | không hỗ trợ trực tiếp vì IV ngẫu nhiên cho bản mã khác nhau | tìm O(1) bằng chỉ mục B-Tree trên blind index; UNIQUE trên blind index |
| Chống dò không gian nhỏ (12 chữ số CCCD, số điện thoại) | thấp nếu mã hoá tất định không khoá bí mật | cao nhất (không có chỉ mục tất định) | cao có kiểm soát: HMAC-SHA256 với K_index bí mật, kẻ chỉ có bản dump không tự dựng bảng tra ngược |
| Xoay khoá | phức tạp ở tầng SQL | dễ: gắn phiên bản khoá vào đầu blob | dễ: blob có tiền tố phiên bản khoá, blind index hỗ trợ hai phiên bản khi chuyển đổi |

Đề xuất: phương án 3 cho CCCD và số điện thoại, AES-256-GCM thuần cho ngày sinh (không cần tìm kiếm). IV 96 bit ngẫu nhiên, thẻ 128 bit, AAD gắn `member.id` để chống tráo bản mã giữa hai dòng (NIST SP 800-38D [5]); blind index theo HMAC (FIPS 198-1 [7]). Đây là đề xuất, chưa có mã. Mã hoá xong vẫn cần phân quyền và kiểm toán (Luật 91 Điều 12 khoản 1).

**Các việc khác khi lên production** (`phan-tich` §5.2, đều chưa làm): thay endpoint nạp tiền dùng cho dev bằng webhook cổng thanh toán có chữ ký HMAC (SEC-78 · [[ST SEC-78]]); bắt TLS cho kết nối CSDL nếu tách khỏi máy chủ ứng dụng (pin chứng chỉ đã cấu hình khi triển khai, SEC-65, SEC-82); tắt profile dev trên máy chủ demo (SEC-104 · [[ST SEC-104]]); chuyển bộ giới hạn tần suất ra kho dùng chung nếu chạy nhiều node (SEC-05, SEC-89). Việc dọn trường người thực hiện, IP và mã thiết bị trong nhật ký kiểm toán theo thời hạn lưu đã làm sau đợt kiểm tra (SEC-94 · [[ST SEC-94]]).

## Chương 3. MÔ HÌNH ĐE DOẠ

Tài sản cần bảo vệ: tài khoản và phiên đăng nhập của thành viên và thủ thư; hồ sơ, ảnh và quyền đăng nhập trên thẻ; số dư ví và sổ cái; dữ liệu cá nhân trong PostgreSQL; bí mật server (khoá JWT, K_master, khoá cổng). Ranh giới tin cậy: thẻ, ứng dụng Android, desktop và kênh mạng đều không đáng tin; chỉ quyết định của server được coi là có hiệu lực (xem sơ đồ ở 1.2). Bảng dưới nối kịch bản với biện pháp; cột biện pháp lấy từ dòng "Threat stopped / standard" của từng SEC-nn.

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

Bảng trên chỉ là các kịch bản chính. Mô hình đầy đủ nằm ở `security/threat-model.md` (bản nháp 3, cập nhật khi triển khai lên máy chủ demo, thêm T48 đến T50 về máy chủ): chín ranh giới tin cậy, tài sản, mười loại kẻ tấn công và từng mối đe doạ theo STRIDE, mỗi dòng có biện pháp, mã SEC và trạng thái Mitigated, Partial, Open hay Accepted, cùng danh sách việc cần làm theo thứ tự. Ba mối còn Open: khoá nạn nhân bằng cách cố ý sai mật khẩu (SEC-04), PIN gõ trên bàn phím máy quầy và kiosk, và CCCD lưu rõ (SEC-79). Threat model này do nhóm tự dựng; chưa có pentest hay chuyên gia đánh giá, đề cương xếp việc đó vào phần cần chuyên gia (Bảng 16). Hai dòng cuối bảng cho thấy giới hạn hiện có: CCCD vẫn đọc được từ bản sao CSDL, và kiểm tra thiết bị ở client chỉ cảnh báo.

## Chương 4. DANH SÁCH TÍNH NĂNG BẢO MẬT

Chương này liệt kê toàn bộ [[N]] cơ chế theo tám nhóm OWASP MASVS v2 [3]. Mỗi dòng ghi chức năng, cách hoạt động, lý do chọn, trạng thái và bằng chứng (tên kiểm thử đã chạy xanh, hoặc dòng mã khi chưa có kiểm thử). Nhóm MASVS được gán theo mục đích của cơ chế; đó là phân loại của nhóm, không phải của OWASP, và nhóm chưa đối chiếu từng cơ chế với mục kiểm soát MASVS hay MASTG. Cột "Vì sao chọn" ghi "chưa ghi" khi mã và đặc tả không nêu lý do; báo cáo không bịa lý do thay cho chúng. Chi tiết đầy đủ nằm ở mục SEC-nn tương ứng trong `security/EVIDENCE.md`.

[[TABLE matrix]]

### 4.1. Xác thực và quản lý phiên (MASVS-AUTH)

Có [[N group=AUTH]] cơ chế: [[N group=AUTH status=VERIFIED]] VERIFIED, [[N group=AUTH status=IMPLEMENTED]] IMPLEMENTED, [[N group=AUTH status=PARTIAL]] PARTIAL, [[N group=AUTH status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=AUTH status=PLANNED]] PLANNED.

[[TABLE feat group=AUTH]]

### 4.2. Lưu trữ dữ liệu (MASVS-STORAGE)

Có [[N group=STORAGE]] cơ chế: [[N group=STORAGE status=VERIFIED]] VERIFIED, [[N group=STORAGE status=IMPLEMENTED]] IMPLEMENTED, [[N group=STORAGE status=PARTIAL]] PARTIAL, [[N group=STORAGE status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=STORAGE status=PLANNED]] PLANNED.

[[TABLE feat group=STORAGE]]

### 4.3. Mật mã (MASVS-CRYPTO)

Có [[N group=CRYPTO]] cơ chế: [[N group=CRYPTO status=VERIFIED]] VERIFIED, [[N group=CRYPTO status=IMPLEMENTED]] IMPLEMENTED, [[N group=CRYPTO status=PARTIAL]] PARTIAL, [[N group=CRYPTO status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=CRYPTO status=PLANNED]] PLANNED.

[[TABLE feat group=CRYPTO]]

### 4.4. Giao tiếp mạng (MASVS-NETWORK)

Có [[N group=NETWORK]] cơ chế: [[N group=NETWORK status=VERIFIED]] VERIFIED, [[N group=NETWORK status=IMPLEMENTED]] IMPLEMENTED, [[N group=NETWORK status=PARTIAL]] PARTIAL, [[N group=NETWORK status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=NETWORK status=PLANNED]] PLANNED.

[[TABLE feat group=NETWORK]]

### 4.5. Tương tác với nền tảng (MASVS-PLATFORM)

Có [[N group=PLATFORM]] cơ chế: [[N group=PLATFORM status=VERIFIED]] VERIFIED, [[N group=PLATFORM status=IMPLEMENTED]] IMPLEMENTED, [[N group=PLATFORM status=PARTIAL]] PARTIAL, [[N group=PLATFORM status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=PLATFORM status=PLANNED]] PLANNED.

[[TABLE feat group=PLATFORM]]

### 4.6. Chất lượng mã và nghiệp vụ phía server (MASVS-CODE)

Có [[N group=CODE]] cơ chế: [[N group=CODE status=VERIFIED]] VERIFIED, [[N group=CODE status=IMPLEMENTED]] IMPLEMENTED, [[N group=CODE status=PARTIAL]] PARTIAL, [[N group=CODE status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=CODE status=PLANNED]] PLANNED.

[[TABLE feat group=CODE]]

### 4.7. Chống dịch ngược và can thiệp (MASVS-RESILIENCE)

Có [[N group=RESILIENCE]] cơ chế: [[N group=RESILIENCE status=VERIFIED]] VERIFIED, [[N group=RESILIENCE status=IMPLEMENTED]] IMPLEMENTED, [[N group=RESILIENCE status=PARTIAL]] PARTIAL, [[N group=RESILIENCE status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=RESILIENCE status=PLANNED]] PLANNED.

[[TABLE feat group=RESILIENCE]]

### 4.8. Quyền riêng tư (MASVS-PRIVACY)

Có [[N group=PRIVACY]] cơ chế: [[N group=PRIVACY status=VERIFIED]] VERIFIED, [[N group=PRIVACY status=IMPLEMENTED]] IMPLEMENTED, [[N group=PRIVACY status=PARTIAL]] PARTIAL, [[N group=PRIVACY status="KNOWN LIMIT"]] KNOWN LIMIT, [[N group=PRIVACY status=PLANNED]] PLANNED.

[[TABLE feat group=PRIVACY]]

## Chương 5. CHI TIẾT TỪNG CƠ CHẾ

Chương này giải thích những cơ chế chính theo nhóm. Bảng ở Chương 4 là danh sách đầy đủ; ở đây là thiết kế và lý do.

### 5.1. Xác thực và phiên đăng nhập (MASVS-AUTH)

**Mật khẩu và chống đoán.** Mật khẩu chỉ lưu dạng băm Argon2id với cấu hình tối thiểu của OWASP (SEC-01 · [[ST SEC-01]]). Sai năm lần trong mười lăm phút thì khoá tên đăng nhập và trả HTTP 423 (SEC-04 · [[ST SEC-04]]); khoá áp dụng cả với email không tồn tại và sai mật khẩu trả cùng lỗi (SEC-02 · [[ST SEC-02]]), nên kẻ tấn công không biết tài khoản có tồn tại. Email lạ vẫn tốn một lần băm giả để thời gian trả lời không lộ (SEC-03 · [[ST SEC-03]], chưa có kiểm thử đo thời gian). Giới hạn tần suất theo IP ở các điểm xác thực (SEC-05 · [[ST SEC-05]]), và sau khi gộp nhánh làm cứng thêm 120 yêu cầu mỗi phút cho mỗi tài khoản đã đăng nhập (SEC-89 · [[ST SEC-89]]). Mật khẩu mới của thành viên dài 8 đến 128 ký tự và bị từ chối khi nằm trong danh sách chặn, là mẫu tầm thường hoặc chứa email hay tên (SEC-90 · [[ST SEC-90]]); mật khẩu một lần do thủ thư cấp theo cùng quy tắc. Độ dài 8 là quyết định của dự án cho buổi demo, thấp hơn 15 ký tự mà NIST SP 800-63B-4 yêu cầu khi mật khẩu là yếu tố duy nhất; rủi ro được chấp nhận vì dò mật khẩu trực tuyến vẫn bị khoá tài khoản, giới hạn tần suất và danh sách chặn hạn chế. Hạn chế đã ghi: khoá theo tên đăng nhập cho phép kẻ xấu khoá nạn nhân mười lăm phút; bộ giới hạn tần suất nằm trong RAM một node.

**Token.** Access token là JWT HS256 sống 15 phút, bộ giải mã chỉ nhận HS256 nên `alg: none` và tráo khoá bị từ chối (SEC-06 · [[ST SEC-06]]; RFC 8725 [10]). Refresh token là chuỗi ngẫu nhiên 256 bit sống 30 ngày, server chỉ lưu SHA-256, xoay vòng mỗi lần dùng, gắn với mã thiết bị; nếu một token đã bị thay thế xuất hiện lại thì server thu hồi cả họ token vì có nghĩa là có bản sao (SEC-07 · [[ST SEC-07]]; RFC 9700 §4.14 [11]). Đợt kiểm tra ghi hạn chế access token còn hiệu lực tối đa 15 phút sau khi khoá tài khoản hoặc đổi mật khẩu. Nhánh làm cứng gộp sau đó đã đóng hạn chế này: mỗi yêu cầu, server tra họ refresh của token bằng một truy vấn có chỉ mục, phiên đã thu hồi thì token bị từ chối ngay (SEC-84 · [[ST SEC-84]]). Token có thêm kiểu `at+jwt` và audience `shelftap-api` để token ký cùng khoá cho mục đích khác không dùng làm access token được (SEC-88 · [[ST SEC-88]]).

**Quản lý phiên.** Thành viên xem mọi phiên đang đăng nhập và kết thúc một phiên hay mọi phiên khác (SEC-85 · [[ST SEC-85]]); mỗi người tối đa 5 phiên, mỗi phiên sống tối đa 90 ngày kể từ lúc đăng nhập (SEC-86 · [[ST SEC-86]]; NIST khuyên tối đa 30 ngày ở AAL1, nên đây là lựa chọn của dự án). Xem lịch sử, đổi quyền riêng tư, kết thúc phiên, tải dữ liệu và xoá tài khoản cần đăng nhập bằng mật khẩu trong 15 phút gần nhất, theo claim `auth_time` (SEC-87 · [[ST SEC-87]]). Nhân viên tạm ngưng một thành viên thì mọi phiên của người đó kết thúc ngay (SEC-91 · [[ST SEC-91]]).

![Vòng đời token trên Android](out/img/vong-doi-token.png)

**Phiên trên Android.** Mỗi lỗi 401 được thử làm mới một lần; nếu server báo `TOKEN_REUSED` ứng dụng xoá kho token, đăng xuất và báo đỏ (SEC-56 · [[ST SEC-56]]). Khoá sinh trắc cho token (SEC-55 · [[ST SEC-55]]) và tự đăng xuất khi không hoạt động (SEC-57 · [[ST SEC-57]]) đã có logic và kiểm thử đơn vị nhưng chưa chạy trên máy có vân tay, nên là PARTIAL. Từ khi gộp nhánh làm cứng, thời điểm thao tác cuối được lưu xuống máy nên tắt hẳn rồi mở lại app không đặt lại bộ đếm 5 phút; phần nối khi mở lạnh chưa chạy trên điện thoại (SEC-96 · [[ST SEC-96]]).

**Đăng nhập bằng thẻ.** Server cấp nonce 32 byte dùng một lần, hiệu lực 60 giây; thẻ ký bằng RSA, server kiểm bằng khoá công khai đã ghi một lần (SEC-14 · [[ST SEC-14]]; SEC-16 · [[ST SEC-16]]). Phiên mở bằng thẻ chỉ chứng minh sở hữu nên bị từ chối khi xem lịch sử hoặc đổi quyền riêng tư cho tới khi đăng nhập mật khẩu (SEC-13 · [[ST SEC-13]]). Chi tiết thẻ ở 5.4.

### 5.2. Lưu trữ và mật mã (MASVS-STORAGE, MASVS-CRYPTO)

Trên Android, refresh token là dữ liệu nhạy cảm duy nhất được lưu xuống đĩa: blob `phiên bản ‖ IV 12 byte ‖ bản mã và thẻ 128 bit`, IV ngẫu nhiên mới mỗi lần mã hoá, gắn AAD; blob bị sửa, sai khoá hoặc sai AAD thì bị từ chối (SEC-53 · [[ST SEC-53]]; AesGcmTest, 6 ca). Khoá AES-256-GCM sinh trong Android Keystore, không xuất được, yêu cầu StrongBox và lùi về TEE nếu thiếu (SEC-54 · [[ST SEC-54]], chưa có kiểm thử tự động vì cần thiết bị). Nhóm tự bọc AES-GCM thay vì dùng EncryptedSharedPreferences vì thư viện này đã bị Google ngừng phát triển, đồng thời cần kiểm soát AAD và bí mật S cho khoá sinh trắc (`phan-tich` §3). Access token chỉ ở RAM; mã thiết bị là UUID ngẫu nhiên (SEC-58 · [[ST SEC-58]]).

Trên server, khoá JWT, K_master, khoá cổng và mật khẩu CSDL lấy từ biến môi trường; thiếu hoặc dưới 32 byte thì server không khởi động, và thông báo chỉ nêu tên biến (SEC-33 · [[ST SEC-33]]). Trên desktop, token chỉ ở RAM (SEC-73 · [[ST SEC-73]]) và bộ đệm APDU chứa PIN hay K_admin bị ghi đè sau khi gửi (SEC-77 · [[ST SEC-77]]). Mật mã trên thẻ ở 5.4.

Điểm hở lớn nhất của nhóm này: CCCD, ngày sinh và số điện thoại lưu rõ trong PostgreSQL (SEC-79 · [[ST SEC-79]]); phương án khắc phục ở mục 2.5. Kết nối từ server tới CSDL mặc định không dùng TLS (`phan-tich` §5.1).

### 5.3. Giao tiếp mạng (MASVS-NETWORK)

Server chỉ phục vụ HTTPS cổng 8443, TLS 1.3 và 1.2, không có cổng HTTP (SEC-34 · [[ST SEC-34]]); trên máy chủ demo, TLS kết thúc ở Caddy với chứng chỉ Let's Encrypt, HTTP được chuyển sang HTTPS, và server chỉ tin header proxy từ Caddy (SEC-101 · [[ST SEC-101]]); ứng dụng Android dùng `RESTRICTED_TLS`, không chuyển hướng, cấm cleartext, bản release chỉ tin CA hệ thống (SEC-66 · [[ST SEC-66]]); desktop kiểm chứng chỉ và hostname, chỉ nhận URL https (SEC-72 · [[ST SEC-72]], có kiểm thử chứng chỉ đúng nhưng sai host bị từ chối). Server thêm HSTS và các header an toàn (SEC-31 · [[ST SEC-31]]). SEC-34 và SEC-66 là IMPLEMENTED vì kiểm thử dùng MockMvc hay máy chủ giả, không mở socket TLS thật; EVIDENCE.md ghi lệnh `openssl s_client` để chứng minh thủ công, chưa chạy trong đợt này.

Ghim chứng chỉ dùng cơ chế SPKI; từ ngày 15/12/2026 CI build mọi bản release với ba pin là ba gốc của Let's Encrypt (ISRG Root X1, X2 và Root YE), và APK tải từ máy chủ demo kết nối được, không lỗi ghim (SEC-65 · [[ST SEC-65]], SEC-82 · [[ST SEC-82]]). Ghim gốc thay vì ghim khoá server để đổi chứng chỉ không làm app đã cài mất kết nối; đổi lại app tin mọi chứng chỉ Let's Encrypt của tên miền, nên máy chủ chỉ được dùng Let's Encrypt. Sau khi gộp nhánh làm cứng, bản release thiếu hai pin khác nhau thì Gradle báo lỗi, và một kiểm thử dựng server TLS cục bộ chứng minh pin đúng thì kết nối, pin sai thì từ chối (SEC-97 · [[ST SEC-97]]); từ Android 16 ứng dụng bật Certificate Transparency (SEC-98 · [[ST SEC-98]], chưa chạy trên máy Android 16). Ngoài ra `phan-tich` §5.1 ghi PIN đi dạng rõ giữa desktop và thẻ qua đầu đọc tiếp xúc PC/SC vì chưa có kênh bảo mật (`card-spec.md:138`); EVIDENCE.md không có mã SEC riêng cho điểm này.

### 5.4. Thẻ thư viện và NFC

![Phân cấp khoá trên thẻ](out/img/khoa-the.png)

PIN sáu số kiểm ngay trong chip, sai ba lần thì thẻ khoá (SEC-44 · [[ST SEC-44]]); PIN không bao giờ tới server (SEC-20 · [[ST SEC-20]]). Hồ sơ và ảnh mã hoá bằng khoá dữ liệu DK; DK chỉ tồn tại dưới hai bản bọc, một bằng khoá suy ra từ PIN (`SHA-256(salt ‖ PIN)`) và một bằng K_admin do server suy ra từ K_master (SEC-48 · [[ST SEC-48]], SEC-18 · [[ST SEC-18]]). Hồ sơ và ảnh chỉ đọc sau khi nhập đúng PIN (SEC-47 · [[ST SEC-47]]). Đổi PIN bọc lại DK trong một giao dịch nên dữ liệu vẫn đọc được (SEC-46 · [[ST SEC-46]]).

Xác thực thẻ dùng cặp khoá RSA-2048 sinh trên chip; chip ký `SHA-256(cardId ‖ nonce)`, khoá riêng không rời chip (SEC-49 · [[ST SEC-49]]). Qua giao tiếp không tiếp xúc applet chỉ nhận ba lệnh (GET STATUS, AUTHENTICATE, GET PUBLIC KEY), lệnh khác trả `6986` nên điện thoại không đọc hay ghi được dữ liệu cá nhân (SEC-52 · [[ST SEC-52]], chưa thử trên thẻ thật vì jCardSim luôn báo giao thức tiếp xúc). Mở khoá và đặt lại PIN cần thủ thư và đáp ứng thách thức bằng K_admin (SEC-19 · [[ST SEC-19]], SEC-50 · [[ST SEC-50]]).

Hạn chế đã ghi: khoá bọc từ PIN là SHA-256 của salt và PIN sáu số, nên nếu dump được nội dung chip thì có thể dò một triệu PIN ngoại tuyến (SEC-48 · [[ST SEC-48]]); ký thẻ không cần PIN và giao thức chưa ngăn chuyển tiếp một nonce còn sống (SEC-14 · [[ST SEC-14]], SEC-49 · [[ST SEC-49]]). Thẻ thật chưa có: chưa có file CAP, chưa thử mã 6986, nội dung EEPROM và thời gian chạy RSA trên phần cứng (SEC-80 · [[ST SEC-80]]).

Sách dùng thẻ ISO 15693: ứng dụng chỉ đọc UID và gửi yêu cầu mượn, không có lệnh ghi hay mật khẩu thẻ sách (SEC-60 · [[ST SEC-60]]); chế độ đọc NFC chỉ bật khi màn hình quét đang mở (SEC-62 · [[ST SEC-62]]).

### 5.5. Phân quyền và nghiệp vụ phía server (MASVS-AUTH, MASVS-CODE)

Route nào không liệt kê thì bị từ chối (SEC-11 · [[ST SEC-11]]); đối tượng của người khác trả 404 chứ không phải 403 để không dò được mã (SEC-12 · [[ST SEC-12]]). Mượn sách là một giao dịch khoá dòng thành viên rồi bản sách theo thứ tự cố định và kiểm chính sách; kiểm thử hai thành viên chạm cùng thẻ sách không thể cùng thắng (SEC-22 · [[ST SEC-22]]; `LoanTest#twoMembersTappingTheSameTagNeverBothWin`). Mỗi lần chạm gửi một `Idempotency-Key`, nên gửi lại sau khi mất câu trả lời không tạo khoản mượn thứ hai; kiểm thử chạy giao dịch song song thật cho mượn, gia hạn, trả và đặt trước (SEC-95 · [[ST SEC-95]]). Ví ghi nợ không âm, mỗi thay đổi một dòng sổ cái (SEC-36 · [[ST SEC-36]]); khoá dòng chống tranh chấp (SEC-37 · [[ST SEC-37]]) và ràng buộc CSDL với trigger chỉ ghi thêm (SEC-38 · [[ST SEC-38]]) chưa có kiểm thử gọi song song hay kiểm thử SQL. Nhật ký kiểm toán chỉ ghi thêm bằng trigger (SEC-26 · [[ST SEC-26]]). Kiểm tra đầu vào dùng Bean Validation, tham số ràng buộc và giới hạn thân yêu cầu 16 KB (SEC-29 · [[ST SEC-29]]); lỗi trả mã ổn định, không lộ chi tiết nội bộ (SEC-30 · [[ST SEC-30]]). Nạp tiền QR đang mô phỏng: endpoint xác nhận chỉ tồn tại ở profile dev (SEC-42 · [[ST SEC-42]]); cổng thanh toán thật là SEC-78 · [[ST SEC-78]].

### 5.6. Nền tảng (MASVS-PLATFORM)

Manifest tắt sao lưu, loại dữ liệu khỏi sao lưu đám mây và chuyển máy, cấm cleartext và chỉ export MainActivity (SEC-61 · [[ST SEC-61]]). `FLAG_SECURE` áp dụng cho cả cửa sổ chứ không chỉ màn hình dữ liệu cá nhân (SEC-63 · [[ST SEC-63]]; README cũ ghi sai điểm này, mục 7.1). Thông báo hạn trả ẩn tên sách ở màn hình khoá và gửi tới receiver không export (SEC-69 · [[ST SEC-69]]). Các cơ chế này là IMPLEMENTED: chứng minh bằng đọc mã và thao tác thủ công trên máy, chưa có kiểm thử tự động.

### 5.7. Chống dịch ngược và can thiệp (MASVS-RESILIENCE)

Bản release bật R8 thu gọn mã và xoá mọi lời gọi `android.util.Log` (SEC-64 · [[ST SEC-64]]; SEC-71 · [[ST SEC-71]]); lệnh grep ghi ở `security/evidence/static-checks.txt` cho thấy mã ứng dụng không có lời gọi Log. Cờ root, emulator, debugger và chữ ký ứng dụng sai được tính và hiện thành biểu ngữ, đồng thời gửi lên server, nhưng chỉ cảnh báo chứ không chặn (SEC-67 · [[ST SEC-67]]). Lý do chỉ cảnh báo: kiểm tra ở client có thể bị bỏ qua trên máy root, nên quyết định cuối cùng luôn ở server. Nhóm không tuyên bố ứng dụng chống được dịch ngược; chưa chạy JADX hay MobSF để kiểm tra (mục 6.3).

### 5.8. Quyền riêng tư (MASVS-PRIVACY)

Thành viên có thể tắt ghi lịch sử; khoản mượn đã trả mất liên kết thành viên sau 365 ngày hoặc ngay khi tắt ghi lịch sử (SEC-27 · [[ST SEC-27]]; `PrivacyTest#retentionUnlinksReturnedLoansAfterTheRetentionPeriod`). Danh sách tìm kiếm của thủ thư che CCCD và chỉ khớp khi nhập đủ (SEC-28 · [[ST SEC-28]]). Nhắc hạn và gợi ý sách tính trên điện thoại, không dùng dịch vụ push của bên thứ ba nên không có dữ liệu mượn nào rời ứng dụng (SEC-68 · [[ST SEC-68]]; SEC-70 · [[ST SEC-70]]). Sau khi gộp nhánh làm cứng, nhật ký kiểm toán cũng mất thông tin ai và ở đâu: ngay khi tắt lịch sử hay xoá tài khoản, và với mọi dòng cũ hơn 365 ngày; lệnh DELETE vẫn bị chặn (SEC-94 · [[ST SEC-94]]). Thành viên tải xuống được mọi dữ liệu server giữ về mình, gồm cả sổ cái ví (SEC-92 · [[ST SEC-92]]), và xoá được tài khoản; server từ chối xoá khi còn sách, còn phạt hoặc ví còn số dư hay đã có giao dịch (SEC-93 · [[ST SEC-93]]). Căn cứ pháp lý của việc gỡ liên kết là Luật 91/2025/QH15 Điều 14 [1]; các trích dẫn cũ trong mã sang một nghị định đã hết hiệu lực đã được thay (SEC-83 · [[ST SEC-83]]).

## Chương 6. KIỂM CHỨNG

### 6.1. Kiểm thử tự động đã chạy

Toàn bộ bộ kiểm thử chạy hai lần ngày 08/12/2026, JDK 21, Gradle 9.4.1, không dùng bộ nhớ đệm: lần đợt kiểm tra ở `main` @ `6da6f4d`, và lần sau khi gộp nhánh làm cứng ở `ed509eb8`. Cột "Log" là tệp trong `security/evidence/test-runs/` (lần sau ở thư mục con `after-merge/`); mỗi tệp có dòng tổng số ca và kết quả, tiếp theo là từng ca.

[[TABLE tests]]

Ở đợt kiểm tra, trong [[T module=desktop field=total]] ca desktop có [[T module=desktop field=skip]] ca giao diện bị bỏ qua vì JRE không có màn hình; nhóm ghi là bỏ qua, không tính là đạt (F-7). Lần chạy sau khi gộp dùng máy có màn hình nên cả [[T run=merge module=desktop field=total]] ca đạt; trạng thái SEC-76 chưa được đánh giá lại theo lần chạy này. Kiểm thử instrumented của Android (cần thiết bị hoặc giả lập) chưa chạy. Mỗi bộ chỉ chạy một lần, không lặp lấy trung vị (đề cương P129 và P130). Dữ liệu dùng trong kiểm thử là dữ liệu giả lập của dự án (đề cương P80).

### 6.2. Kiểm tra thủ công

Đợt này chỉ chạy các lệnh grep tĩnh để chứng minh những điều "không có", ghi ở `security/evidence/static-checks.txt`: không có lời gọi `android.util.Log` trong ứng dụng Android (SEC-64, SEC-71); không có API ghi tệp trong mã chính của desktop (SEC-73); các lệnh log của server không ghi thông tin xác thực hay dữ liệu cá nhân (SEC-33); vị trí dùng `NfcV` và `transceive` ở Android (SEC-60). Với [[N status=IMPLEMENTED]] cơ chế IMPLEMENTED, mục `How it works` trong EVIDENCE.md mô tả cách chứng minh thủ công (ví dụ `openssl s_client -tls1_1` cho SEC-34, chụp màn hình trên máy thật cho SEC-63); những thao tác đó chưa được thực hiện, nên các cơ chế ấy chưa được gọi là đã kiểm chứng.

### 6.3. Công cụ kiểm tra độc lập

Chưa có. Nhóm chưa chạy MobSF, JADX hay MASTG trên bản APK, nên chưa có kết quả độc lập nào để xác minh từng phát hiện và loại cảnh báo sai (đề cương P117, P185; yêu cầu R4 và R8 ở Phụ lục C). Đây là việc số 4 của kế hoạch (Chương 8). Đề cương cũng khuyên quay video demo và chụp sẵn kết quả công cụ (P127); gói hiện có log của ba lệnh demo đã chạy ở `security/presentation/demo-log/` thay cho video, và video chưa được quay.

### 6.4. Đánh giá theo năm tiêu chí của đề cương nhóm

Đề cương nêu năm tiêu chí bảo mật (Bảng 7 sau P115). Bảng dưới đối chiếu từng tiêu chí với cơ chế và trạng thái; bảng "trước và sau" của đề cương không áp dụng vì báo cáo này không so hai phiên bản.

| Tiêu chí | Cơ chế | Trạng thái | Còn thiếu |
|---|---|---|---|
| Bảo vệ token | SEC-53 · [[ST SEC-53]]; SEC-54 · [[ST SEC-54]]; SEC-06 · [[ST SEC-06]]; SEC-07 · [[ST SEC-07]]; SEC-73 · [[ST SEC-73]]; SEC-88 · [[ST SEC-88]] | token lưu mã hoá AES-256-GCM, khoá Keystore; token xoay vòng; token có kiểu và audience; token desktop chỉ ở RAM | khoá Keystore chưa có kiểm thử tự động; khoá sinh trắc (SEC-55 · [[ST SEC-55]]) chưa chạy trên máy có vân tay |
| Quản lý bí mật | SEC-33 · [[ST SEC-33]]; SEC-18 · [[ST SEC-18]]; SEC-77 · [[ST SEC-77]]; SEC-64 · [[ST SEC-64]] | bí mật từ biến môi trường, server từ chối khoá yếu; K_admin suy ra không lưu; R8 xoá Log | chưa quét độc lập tìm bí mật ghi cứng bằng công cụ; chỉ có grep tĩnh (mục 6.2) |
| HTTPS/TLS | SEC-34 · [[ST SEC-34]]; SEC-66 · [[ST SEC-66]]; SEC-72 · [[ST SEC-72]]; SEC-65 · [[ST SEC-65]]; SEC-97 · [[ST SEC-97]] | chỉ TLS ở server, app và desktop; desktop có kiểm thử chứng chỉ sai host; bản release bắt buộc hai pin | pin là gốc Let's Encrypt, không phải khoá server; máy chủ demo kiểm tra bằng tay, chưa có kiểm thử tự động (SEC-82 · [[ST SEC-82]]; SEC-101 · [[ST SEC-101]]) |
| Kiểm tra đầu vào | SEC-29 · [[ST SEC-29]]; SEC-28 · [[ST SEC-28]]; SEC-45 · [[ST SEC-45]]; SEC-30 · [[ST SEC-30]] | Bean Validation, tham số ràng buộc, giới hạn thân 16 KB, che CCCD, định dạng PIN | chưa có kiểm thử bơm dữ liệu độc lập (fuzz) hay quét SQL injection bằng công cụ |
| Quản lý phiên | SEC-07 · [[ST SEC-07]]; SEC-08 · [[ST SEC-08]]; SEC-56 · [[ST SEC-56]]; SEC-15 · [[ST SEC-15]]; SEC-57 · [[ST SEC-57]]; SEC-76 · [[ST SEC-76]]; SEC-84 · [[ST SEC-84]]; SEC-85 · [[ST SEC-85]]; SEC-86 · [[ST SEC-86]]; SEC-87 · [[ST SEC-87]] | xoay vòng, thu hồi cả họ khi tái sử dụng, đăng xuất, thu hồi khi thẻ rời ACTIVE; token chết ngay khi phiên bị thu hồi; danh sách phiên, tối đa 5 phiên, 90 ngày; step-up 15 phút | tự đăng xuất khi không hoạt động chưa kiểm thử phần nối (SEC-57, SEC-96); phiên 90 ngày dài hơn mức NIST khuyên |

## Chương 7. TIẾN ĐỘ: ĐÃ XONG VÀ CHƯA XONG

### 7.1. Đã hoàn thành

[[N status=VERIFIED]] trên [[N]] cơ chế đã kiểm chứng bằng kiểm thử tự động; [[N status=IMPLEMENTED]] cơ chế đã cài đặt, chưa có kiểm thử tự động (danh sách ở Chương 4, lọc theo trạng thái IMPLEMENTED). Số cơ chế theo thành phần và trạng thái xem bảng dưới.

[[TABLE comp]]

Đợt kiểm tra cũng rà lại từng dòng của README bảo mật cũ và ghi tám phát hiện F-1 đến F-8 (`EVIDENCE.md` §Audit findings, §Old README check):

- **F-1:** mã, giao diện và đặc tả từng trích Nghị định 13/2023 đã hết hiệu lực; đã thay bằng Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP (SEC-83 · [[ST SEC-83]]).
- **F-2:** cờ toàn vẹn thiết bị chỉ ghi ở nhật ký đăng nhập (SEC-26 · [[ST SEC-26]]).
- **F-3:** chỉ hộp thoại nạp QR tạm dừng đồng hồ 60 giây của kiosk (SEC-76 · [[ST SEC-76]]).
- **F-4:** FLAG_SECURE áp dụng cho cả cửa sổ chứ không chỉ màn hình dữ liệu cá nhân (SEC-63 · [[ST SEC-63]]).
- **F-5:** ví chưa có kiểm thử cho ràng buộc CSDL, trigger và khoá dòng (SEC-38 · [[ST SEC-38]]).
- **F-6:** chưa cấu hình pin chứng chỉ (SEC-65 · [[ST SEC-65]]); đã đóng khi triển khai ngày 15/12/2026.
- **F-7:** [[T module=desktop field=skip]] ca desktop bị bỏ qua và Android instrumented chưa chạy.
- **F-8:** dịch vụ gợi ý sách tính trên máy chưa có trong README cũ (SEC-70 · [[ST SEC-70]]).

Sau đợt kiểm tra, nhánh làm cứng (theo bản rà chuẩn `security/standards-check.md`) được gộp và thêm [[N batch=merge]] cơ chế SEC-84 đến SEC-99: [[N batch=merge status=VERIFIED]] VERIFIED, [[N batch=merge status=IMPLEMENTED]] IMPLEMENTED, [[N batch=merge status=PARTIAL]] PARTIAL (`EVIDENCE.md` §Addendum). Threat model được viết lại thành bản nháp 2 theo bản gộp (`security/threat-model.md`).

### 7.2. Đang thực hiện

Các cơ chế PARTIAL: ví khoá dòng chống tranh chấp (SEC-37 · [[ST SEC-37]]; thiếu kiểm thử gọi song song vào CSDL thật); khoá sinh trắc cho token (SEC-55 · [[ST SEC-55]]; chưa chạy trên điện thoại có vân tay); tự đăng xuất khi không hoạt động (SEC-57 · [[ST SEC-57]]; phần nối trong MainActivity chưa có kiểm thử); giới hạn không hoạt động giữ qua lần tắt app (SEC-96 · [[ST SEC-96]]; chưa chạy trên điện thoại). Tổng: [[N status=PARTIAL]] PARTIAL.

### 7.3. Chưa thực hiện

[[N status=PLANNED]] mục PLANNED, chưa có mã: webhook cổng thanh toán thật (SEC-78 · [[ST SEC-78]]); mã hoá cột CCCD, ngày sinh, số điện thoại (SEC-79 · [[ST SEC-79]]); thẻ thật với file CAP và thử trên phần cứng (SEC-80 · [[ST SEC-80]]); chức năng quản trị (SEC-81 · [[ST SEC-81]]). Chứng chỉ TLS, pin và máy chủ (SEC-82 · [[ST SEC-82]]) đã làm khi triển khai ngày 15/12/2026; máy chủ demo còn một hạn chế đã biết: chạy profile dev, có nút nạp tiền giả lập (SEC-104 · [[ST SEC-104]]), và bản sao lưu nằm trên cùng máy, chưa thử khôi phục (SEC-103 · [[ST SEC-103]]). Ngoài ra chưa quét độc lập bằng MobSF và JADX, chưa quay video demo, chưa đối chiếu MASTG và MASWE từng cơ chế. CI và Dependabot (SEC-99 · [[ST SEC-99]]) đã chạy trên GitHub từ ngày 15/12/2026: job server, Android và triển khai đạt; job Dependency graph lỗi vì repo chưa bật dependency graph. Desktop chưa có nút báo mất thẻ và tạm ngưng thành viên dù API server đã có (`threat-model.md` T36, T46).

### 7.4. Hạn chế đã biết

Tám hạn chế chính (`EVIDENCE.md` §Known limits and gaps), nêu thẳng để không có tuyên bố an toàn tuyệt đối:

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

Về SEC-79: cơ chế mã hoá cột CCCD, ngày sinh, số điện thoại chưa được xây nên EVIDENCE.md ghi SEC-79 là PLANNED, còn việc ba cột đó đang lưu rõ trong PostgreSQL là hạn chế đã biết (KNOWN LIMIT trong `phan-tich` §5.1); hai cách ghi cùng đúng, vì một bên nói về cơ chế chưa có và bên kia nói về dữ liệu đang chưa được bảo vệ.

Hạn chế "access token còn hiệu lực tối đa 15 phút sau khi khoá hoặc đổi mật khẩu" của đợt kiểm tra đã được đóng sau đó (SEC-84 · [[ST SEC-84]]), nên không còn trong bảng.

![Số cơ chế theo thành phần và trạng thái](out/img/tien-do.png)

## Chương 8. KẾ HOẠCH TIẾP THEO

Kế hoạch có bảy việc, xếp theo thứ tự ưu tiên; mỗi việc gắn với một khoảng trống ở Chương 7 hoặc một mối đe doạ trong `security/threat-model.md`. Thứ tự: việc 1 đóng khoảng trống dữ liệu ở mức mã hiện có; việc 2 đóng hai khe hở của máy chủ demo; việc 3 chỉ cần giao diện desktop vì API đã có; việc 4 và 5 cho kết quả độc lập và biến IMPLEMENTED, PARTIAL thành kiểm chứng được; việc 6 và 7 cần hạ tầng bên ngoài (cổng thanh toán, thẻ thật) nên xếp sau.

| Thứ tự | Việc | Gắn với | Kết quả cần có để coi là xong |
|---|---|---|---|
| 1 | Mã hoá cột CCCD, ngày sinh, số điện thoại bằng AES-256-GCM và blind index | SEC-79 · [[ST SEC-79]]; phan-tich §5.2 | kiểm thử chứng minh bản sao CSDL không chứa CCCD rõ; tìm kiếm và UNIQUE vẫn đúng |
| 2 | Máy chủ demo: tắt profile dev; sao lưu ra ngoài máy và tập khôi phục | SEC-104 · [[ST SEC-104]]; SEC-103 · [[ST SEC-103]]; threat-model T50 | server không còn nút nạp tiền giả lập; một lần khôi phục từ bản sao ngoài máy chạy được |
| 3 | Desktop: nút báo mất thẻ và tạm ngưng thành viên | SEC-15 · [[ST SEC-15]]; SEC-91 · [[ST SEC-91]]; threat-model T36, T46 | thủ thư báo mất thẻ hay tạm ngưng từ giao diện, có kiểm thử giao diện |
| 4 | Quét độc lập bằng MobSF và JADX trên APK release đang phát hành, xác minh từng phát hiện | đề cương R4, R8 | bảng phát hiện đã xác minh, loại cảnh báo sai |
| 5 | Kiểm thử song song cho ví; chạy test instrumented, test giao diện desktop; bật dependency graph | SEC-37 · [[ST SEC-37]]; SEC-55 · [[ST SEC-55]]; SEC-76 · [[ST SEC-76]]; SEC-99 · [[ST SEC-99]] | các cơ chế PARTIAL lên VERIFIED hoặc ghi lý do không lên được; mọi job CI xanh |
| 6 | Webhook cổng thanh toán thật có chữ ký HMAC | SEC-78 · [[ST SEC-78]] | kiểm thử chữ ký sai bị từ chối, xác nhận hai lần chỉ cộng một lần |
| 7 | Thẻ thật (file CAP, thử contactless trên phần cứng); chức năng quản trị | SEC-80 · [[ST SEC-80]]; SEC-81 · [[ST SEC-81]] | mã 6986 và thời gian RSA đo trên thẻ thật; màn hình và endpoint quản trị có kiểm thử |

Mốc thời gian: {{NHÓM: nhóm chốt ngày cho từng việc}}

## TÀI LIỆU THAM KHẢO

1. Luật Bảo vệ dữ liệu cá nhân số 91/2025/QH15. https://vbpl.vn/van-ban/chi-tiet/luat-bao-ve-du-lieu-ca-nhan-so-91-2025-qh15--179252
2. Nghị định số 356/2025/NĐ-CP quy định chi tiết một số điều và biện pháp thi hành Luật Bảo vệ dữ liệu cá nhân. https://vbpl.vn/van-ban/chi-tiet/nghi-dinh-so-356-2025-nd-cp-quy-dinh-chi-tiet-mot-so-dieu-va-bien-phap-thi-hanh-luat-bao-ve-du-lieu-ca-nhan--187276
3. OWASP Mobile Application Security Verification Standard (MASVS) v2. https://mas.owasp.org/MASVS/
4. OWASP Mobile Application Security Testing Guide (MASTG). https://mas.owasp.org/MASTG/
5. NIST SP 800-38D, Recommendation for Block Cipher Modes of Operation: Galois/Counter Mode (GCM). https://csrc.nist.gov/pubs/sp/800/38/d/final
6. NIST SP 800-38A, Recommendation for Block Cipher Modes of Operation: Methods and Techniques. https://csrc.nist.gov/pubs/sp/800/38/a/final
7. NIST FIPS 198-1, The Keyed-Hash Message Authentication Code (HMAC). https://csrc.nist.gov/pubs/fips/198-1/final
8. OWASP Password Storage Cheat Sheet. https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
9. OWASP Application Security Verification Standard (ASVS) 4.0.3. https://github.com/OWASP/ASVS/tree/v4.0.3/4.0/en
10. RFC 8725, JSON Web Token Best Current Practices. https://www.rfc-editor.org/rfc/rfc8725
11. RFC 9700, Best Current Practice for OAuth 2.0 Security. https://www.rfc-editor.org/rfc/rfc9700
12. RFC 8017, PKCS #1: RSA Cryptography Specifications Version 2.2. https://www.rfc-editor.org/rfc/rfc8017
13. Tài liệu của dự án (trong kho mã, ở main @ 6da6f4d và bản gộp `ed509eb8`): `security/EVIDENCE.md`, `security/threat-model.md`, `security/standards-check.md`, `security/phan-tich-du-lieu-ma-hoa.md`, `SPEC.md`, `smart-card/card-spec.md`, `server/API.md`, `CLAUDE.md`.

## PHỤ LỤC

### Phụ lục A. Bảng SEC-nn đầy đủ

Chỉ mục [[N]] cơ chế theo mã. Bảng chức năng, cách hoạt động, lý do và bằng chứng của từng cơ chế nằm ở Chương 4; chi tiết gốc, kèm path:line, nằm ở `security/EVIDENCE.md`.

[[TABLE secs]]

### Phụ lục B. Lệnh chạy kiểm thử

Môi trường: `main` @ `6da6f4d` (đợt kiểm tra) và `ed509eb8` (sau khi gộp), JDK 21, Gradle 9.4.1 qua wrapper, Docker cho Testcontainers; ngày chạy 08/12/2026 (`CLAUDE.md` §Commands). Log đầy đủ: `security/evidence/test-runs/{card,server,desktop,android}.txt` và `security/evidence/test-runs/after-merge/`; lệnh grep tĩnh: `security/evidence/static-checks.txt`.

```
./gradlew :card:test :server:test :desktop:test      # thẻ, server (cần Docker), desktop
cd android && ./gradlew testDebugUnitTest            # Android, kiểm thử đơn vị
./gradlew :card:test --rerun --tests 'shelftap.card.LibraryCardAppletTest.threeWrongPinsBlockTheCard'
```

Ba lệnh demo (một ca thẻ, lớp AesGcmTest của Android, một ca server), kèm kết quả đã ghi, nằm ở `security/presentation/PLAYBOOK.md` §6 và `security/presentation/demo-log/`. Hạn chế môi trường: mỗi bộ chạy một lần ở mỗi mốc; ở đợt kiểm tra, kiểm thử giao diện desktop bị bỏ qua vì không có màn hình; kiểm thử instrumented của Android chưa chạy.

### Phụ lục C. Đối chiếu yêu cầu của đề cương nhóm

Mã R1 đến R12 là các yêu cầu liệt kê trong `security/presentation/README.md` §Yêu cầu của giảng viên, mỗi mã có trích dẫn đoạn hoặc bảng trong đề cương.

| Yêu cầu | Nội dung | Chương báo cáo | Slide | Trạng thái |
|---|---|---|---|---|
| R1 | Bảng số liệu, ảnh công cụ và video demo | 6, bảng ở Chương 1 và 4 | 2, 11, 18, 19 | một phần: chưa có video, có log lệnh đã chạy |
| R2 | Không điền số liệu dự kiến như kết quả đo | toàn bộ | toàn bộ | đáp ứng: số đếm lấy từ EVIDENCE.md và log |
| R3 | Năm tiêu chí: token, bí mật, HTTPS/TLS, đầu vào, phiên | 6.4 | 12 đến 14, 16 | đáp ứng; không có bảng trước và sau |
| R4 | Không dựa riêng vào cảnh báo MobSF; xác minh từng phát hiện | 6.3, 8 | 22 | chưa làm |
| R5 | Quay trước video và chụp sẵn kết quả công cụ | 6.3 | 19; PLAYBOOK §6 | một phần: có log dự phòng, chưa có video |
| R6 | Chỉ dữ liệu giả lập và ứng dụng của nhóm | 1.3, 6.1 | 19 | đáp ứng |
| R7 | MASVS tám nhóm làm cấu trúc chính; MASTG, MASWE đối chiếu | 4, 5 | 11 đến 17 | một phần: chưa đối chiếu MASTG và MASWE từng cơ chế |
| R8 | AI không tự kết luận an toàn; có công cụ độc lập; không tuyên bố tuyệt đối | 1.4, 2.2, 7.4 | 3, 6, 23 | một phần: chưa có công cụ độc lập |
| R9 | Lưu lịch sử prompt AI và thay đổi mã | | | ngoài phạm vi gói này |
| R10 | Nói rõ giới hạn: pentest, pháp lý, backend | 1.3, 7.4 | 20, 21, D3 | đáp ứng |
| R11 | Ghi môi trường chạy để tái lập | 6.1, Phụ lục B | 18, D4 | một phần: mỗi bộ chạy một lần |
| R12 | Sản phẩm cuối: báo cáo, kết quả kiểm thử, slide, video | toàn bộ | toàn bộ | một phần: thiếu video và lịch sử prompt |
