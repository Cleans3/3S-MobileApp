# Kịch bản demo báo cáo tiến độ (môn Thẻ thông minh)

Thời lượng đề xuất: 12–15 phút demo + 5–10 phút hỏi đáp. **Toàn bộ chạy trên thẻ ảo** (jCardSim); dự án không dùng thẻ thật. Nguồn: `card-spec.md`, `card/.../LibraryCardApplet.java`, `lab/lab3/smart-card/README.md` §5.

---

## A. Thẻ ảo là gì và dùng như thế nào

**Thẻ ảo** là chương trình jCardSim chạy ngay trong ứng dụng desktop. Nó nạp **đúng applet thật** (`LibraryCardApplet`, cùng mã sẽ chạy trên thẻ Java Card) và nhận **đúng các lệnh APDU** như thẻ thật. Với ứng dụng, thẻ ảo và thẻ thật trông giống nhau; chỉ khác là "thẻ" nằm trong bộ nhớ máy tính thay vì trong con chip.

Cách dùng (không cần đầu đọc, không cài thêm gì):

1. Chạy `.\gradlew.bat :desktop:run`. Mặc định app dùng thẻ ảo (`SHELFTAP_CARD=sim`).
2. Trên màn hình có **thanh "Giả lập"** với ba nút, thay cho thao tác tay với thẻ:

| Nút | Tương đương ngoài đời |
|---|---|
| **Thẻ trắng mới** | Lấy một thẻ mới, chưa ghi gì, đặt vào tay |
| **Đặt thẻ vào** | Cắm / chạm thẻ vào đầu đọc |
| **Lấy thẻ ra** | Rút thẻ khỏi đầu đọc |

3. Thẻ trắng phải được **phát hành** (thủ thư đăng nhập → tab "Phát hành thẻ" → chọn thành viên, ảnh, thành viên nhập PIN hai lần). Sau đó thẻ có hồ sơ, ảnh, PIN và khóa RSA.

**Lưu ý quan trọng khi demo:**
- **Thẻ ảo chỉ sống trong lúc app đang chạy.** Tắt app là mất thẻ (server vẫn nhớ thẻ đã phát hành). Mở lại app thì làm lại: Thẻ trắng mới → phát hành thẻ mới. Nên **không tắt app** giữa buổi báo cáo.
- Chỉ có **một thẻ ảo** trong mỗi lần chạy. Bấm "Thẻ trắng mới" là **xóa thẻ cũ**.
- Khi hỏi "sao không thẻ thật?": thầy cô không cần quan tâm, vì applet và lệnh APDU giống hệt; thẻ thật chỉ cần thêm bước đóng gói (file CAP) và nạp, không đổi mã.
- Muốn xem giao diện khi server hỏng: `SHELFTAP_API=fake` (dữ liệu giả, vẫn dùng thanh Giả lập).

---

## B. Giải thích cấu trúc thẻ bằng lời dễ hiểu (4–5 phút, nói trước khi demo)

Hình dung thẻ là **một tủ giữ đồ nhỏ có thủ kho**. Máy tính không mở tủ trực tiếp được, chỉ gửi "phiếu yêu cầu" (APDU) cho thủ kho, thủ kho trả lời bằng "phiếu trả lời". Mỗi phiếu có một mã lệnh (INS) cho biết yêu cầu gì (kiểm PIN, đọc hồ sơ, ký...).

### B1. APDU thường hay mở rộng?

**APDU thường** = phiếu **nhỏ**, tối đa **255 byte** dữ liệu. **APDU mở rộng** = phiếu **to**, tới hàng nghìn byte, gửi một lần.

**Dự án dùng APDU thường.** Giải thích:

- Phiếu nhỏ chạy được ở mọi nơi: đầu đọc cắm USB cũng như chạm NFC bằng điện thoại. Phiếu to chỉ chạy ổn trên một số loại thẻ/giao thức.
- Những thứ lớn hơn 255 byte thì **cắt thành nhiều phiếu nhỏ**, giống gửi bộ hồ sơ dày bằng nhiều phong bì:
  - **Chữ ký RSA-2048** dài 256 byte → trả làm 2 phiếu 128 byte (`80 60 00 00` rồi `80 60 01 00`).
  - **Ảnh** tối đa 8 KB → ghi 240 byte một lần (`PHOTO WRITE`, kèm vị trí ghi), đọc cũng 240 byte một lần (`PHOTO READ`). Khoảng 35 phiếu cho một ảnh.
  - **Hồ sơ** ≤ 192 byte → vừa một phiếu.
- Có thêm một lý do thực tế: bộ giả lập jCardSim bị lỗi khi trả đúng 256 byte, nên cắt đôi cũng là cách tránh lỗi.

**Nếu thầy hỏi "sao không dùng APDU mở rộng cho ảnh cho nhanh":** APDU mở rộng gửi cả ảnh một lần (như ví dụ `receiveBytes` trên lớp) nên ít phiếu hơn. Nhưng nó cần thẻ và đầu đọc hỗ trợ, và bộ giả lập không đảm bảo mô phỏng đúng. Ảnh chỉ đọc/ghi lúc phát hành và lúc đăng nhập kiosk, ~35 phiếu mất chưa tới một giây, nên chưa cần. Nếu sau này cần nhanh hơn, đổi sang mở rộng chỉ ảnh hưởng chỗ gửi ảnh.

### B2. Đối tượng "liên tục" và "tạm thời"

Hai loại bộ nhớ của thẻ:

| | **Liên tục** (EEPROM) | **Tạm thời** (RAM) |
|---|---|---|
| Rút thẻ thì | **Còn nguyên** | **Mất sạch** |
| Ví dụ đời thường | Cuốn sổ ghi chép trong tủ | Mẩu giấy nháp trên bàn |
| Ghi có chậm không | Chậm, và ghi được số lần hữu hạn | Nhanh |

Cái gì để ở đâu trong applet, và vì sao:

- **Liên tục**: số thẻ (`cardId`), bộ đếm PIN sai, hồ sơ và ảnh (đã mã hóa), cặp khóa RSA, hai bản bọc khóa. *Vì phải còn sau khi rút thẻ.*
- **Tạm thời**: cờ "đã nhập đúng PIN", challenge của thủ thư, bộ đệm tính RSA, và **khóa giải mã đang dùng**. *Vì không được còn sau khi rút thẻ.* Nhờ đó, rút thẻ ra là phiên làm việc chấm dứt: ai cầm thẻ lên lần sau phải nhập lại PIN.

Quy tắc khi viết applet: **mọi đối tượng tạo sẵn một lần ở constructor (lúc cài applet)**, không tạo mới khi đang xử lý lệnh. Lý do: Java Card 2.2.2 **không dọn rác**, đối tượng đã tạo trong EEPROM tồn tại mãi, nên tạo thêm mỗi lệnh sẽ đầy bộ nhớ.

**Giao dịch (transaction)** — liên quan bài 3: Thẻ có thể bị rút giữa lúc đang ghi. `beginTransaction ... commitTransaction` bảo đảm **ghi xong cả nhóm hoặc không ghi gì**. Ví dụ đổi PIN phải sửa hai chỗ (PIN và bản bọc khóa); nếu rút thẻ giữa chừng mà chỉ sửa một chỗ thì thẻ hỏng. Trong giao dịch, hai chỗ được sửa như một. **Bẫy:** giao dịch chỉ hoàn tác được dữ liệu **liên tục**; dữ liệu tạm thời và biến cục bộ không hoàn tác (bài 3). Vì thế cờ phiên (tạm thời) không nằm trong giao dịch.

### B3. PIN dùng làm khóa mã hóa như thế nào (đã làm xong)

Ý tưởng: **dữ liệu trên thẻ được khóa bằng một chìa riêng (DK), và chìa DK được cất trong hộp mà chỉ PIN mới mở được.**

Từng bước, bằng ví dụ:

1. Khi phát hành thẻ, thẻ tự sinh một chìa ngẫu nhiên 16 byte tên **DK**. DK **không bao giờ ra khỏi thẻ**.
2. Hồ sơ và ảnh được mã hóa bằng DK (AES-128). Trên thẻ chỉ lưu bản đã mã hóa; ai đọc trộm bộ nhớ chỉ thấy chuỗi vô nghĩa.
3. Thẻ cất DK vào "hộp": lấy PIN trộn với một chuỗi ngẫu nhiên `salt` rồi băm (SHA-256) ra một chìa phụ `KEK`, rồi dùng KEK khóa DK lại. Kết quả lưu trên thẻ là `wrapPin`. Chính PIN thì thẻ giữ trong đối tượng `OwnerPIN` (để so sánh và đếm số lần sai; bộ nhớ này thẻ không cho đọc ra). Server và app **không lưu** PIN.
4. Khi thành viên nhập PIN: thẻ tính lại KEK từ PIN vừa nhập, mở hộp lấy DK, đặt DK vào RAM, rồi giải mã hồ sơ/ảnh. PIN sai thì không mở được và thẻ trừ một lần thử (còn 3 lần).
5. Rút thẻ: RAM mất, DK mất. Lần sau lại phải nhập PIN.

Thủ thư khóa / mở khóa chủ động và đặt lại PIN khi thành viên quên: có **một hộp thứ hai** `wrapAdmin`, khóa DK bằng chìa riêng của thẻ do server giữ (`K_admin`). Thủ thư không biết chìa đó; họ nhờ server trả lời một câu đố (challenge) mà thẻ đưa ra, thẻ kiểm tra đúng thì bật quyền quản trị (`adminOk`). Sau đó thủ thư có thể:
- **Khóa thẻ (`SET LOCK 01`)**: bật cờ `locked = 1` trên thẻ (chặn nhập PIN không trừ lượt) và đặt `BLOCKED` trên server.
- **Mở khóa thẻ (`SET LOCK 00`)**: xóa cờ `locked = 0` và gọi `pin.resetAndUnblock()` trong một giao dịch — khôi phục 3 lượt thử và **giữ nguyên PIN cũ**, không bắt đặt PIN mới.
- **Đặt lại PIN (`RESET PIN`)**: chỉ dùng khi thành viên **quên PIN**, nhập PIN mới hai lần. Mỗi lần dùng quyền quản trị, server đều ghi nhật ký (`CARD_ADMIN_AUTH`, `CARD_STATUS`).

**Thành thật về giới hạn:** bọc DK bằng PIN chỉ có ý nghĩa khi applet đang chạy. Nếu kẻ xấu bóc con chip ra đọc bộ nhớ trực tiếp, PIN chỉ có 1 triệu khả năng nên dò ra được. Mọi thẻ dùng PIN ngắn đều có giới hạn này; thẻ thật bù bằng chip chống bóc.

### B4. Thẻ chứng minh "tôi là thẻ thật" như thế nào (RSA)

Khi phát hành, thẻ sinh một **cặp khóa RSA**: khóa bí mật nằm trong thẻ, không bao giờ ra ngoài; khóa công khai gửi cho server lưu. Khi cần kiểm tra: server gửi một số ngẫu nhiên dùng một lần (nonce), thẻ **ký** số đó bằng khóa bí mật, server kiểm chữ ký bằng khóa công khai. Chữ ký đúng nghĩa là đúng cái thẻ đã phát hành (không thể chép lại, vì nonce mỗi lần khác). Bước này làm **trước khi hỏi PIN** để thành viên không nhập PIN vào thẻ giả.

---

## C. Demo trực tiếp (8–10 phút)

Dùng thành viên `an.nguyen@shelftap.test`, PIN `482913`. Chi tiết và kết quả mong đợi: `lab/lab3/smart-card/README.md` §5.

| # | Làm gì | Nói gì / chỉ gì |
|---|---|---|
| 1 | Mở app: màn chờ "Mời đặt thẻ thư viện vào đầu đọc" | Không cần đăng nhập, giống ATM |
| 2 | Thanh Giả lập: **Thẻ trắng mới** → **Đăng nhập thủ thư** → tab **Phát hành thẻ**, chọn thành viên, ảnh, nhập PIN hai lần | Các lệnh: ISSUE, ghi hồ sơ, ghi ảnh từng khối, đọc khóa công khai gửi server. PIN do thành viên tự nhập, thủ thư không biết (mục B3) |
| 3 | Đăng xuất → màn chờ → **Đặt thẻ vào** | Kiosk tự chạy: đọc trạng thái, rồi thẻ ký RSA (mục B4). Chưa hỏi PIN |
| 4 | Nhập PIN `482913` | Thẻ mở "hộp" lấy DK, giải mã hồ sơ và ảnh, hiện lên màn hình (mục B3) |
| 5 | Mượn / trả sách bằng tag, gia hạn | Tag sách là loại khác, không dùng APDU; server quyết định cho mượn |
| 6 | **Nạp tiền bằng QR** 100.000 đ → "Giả lập đã chuyển khoản" | Tiền ở ví trên server, thẻ không giữ tiền. QR là giả lập |
| 7 | Dùng `psql` đặt `fee_paid_until` về hôm qua, **Lấy thẻ ra** → **Đặt thẻ vào** | Phí thường niên tự trừ từ số dư; không đủ thì chặn mượn |
| 8 | Trả tiền phạt bằng số dư | Có hộp thoại xác nhận |
| 9 | **Đặt thẻ vào**, nhập **sai PIN 3 lần** (hoặc thủ thư chủ động bấm **Khóa thẻ** ở tab **Khóa / mở khóa thẻ**) | Thẻ khóa (`6983`), server ghi `BLOCKED`, kiosk từ chối ngay trước khi hỏi PIN |
| 10 | Thủ thư bấm **Mở khóa thẻ** (tab **Khóa / mở khóa thẻ**) | Câu đố challenge → server trả lời → `SET LOCK 00` mở khóa, khôi phục 3 lượt thử và **giữ nguyên PIN cũ** (không cần nhập PIN mới); chỉ dùng **Đặt lại PIN** khi quên PIN |
| 11 | Để yên 60 giây hoặc **Lấy thẻ ra** | Phiên tự kết thúc |

Nếu hết giờ: giữ 1–4, 9, 10 (phần thẻ thông minh), bỏ 5–8.

Cuối buổi, trong `psql`: sổ ví khớp số dư; `audit_log` có `CARD_ISSUE`, `CARD_AUTH`, `CARD_ADMIN_AUTH`; không cột nào lưu PIN. Lệnh có sẵn ở `lab/lab3/smart-card/README.md` §5 "Lệnh psql".

---

## D. Đã làm và giới hạn của bản demo (nói thẳng)

**Đã làm:** applet đầy đủ C1–C10 + `SET LOCK` chủ động (24 test jCardSim), mã hóa bằng PIN với IV cố định toàn `0x00` và đệm toàn `0x00`, RSA chứng minh thẻ, giao dịch khi đổi PIN và mở khóa, kiosk, ví, phí thường niên, giao diện phẳng không gradient, nhật ký kiểm toán.

**Giới hạn (vì dùng thẻ ảo):**
- Thẻ ảo mất khi tắt app; phải phát hành lại mỗi lần chạy.
- jCardSim luôn báo "contact", nên quy tắc "qua NFC chỉ cho vài lệnh" chỉ có trong mã, **không kiểm chứng được** trong demo.
- PIN đi rõ giữa máy tính và thẻ (chưa có kênh bảo mật SCP03).
- Chưa đo thời gian sinh RSA và dung lượng EEPROM trên chip thật, vì không có chip thật.
- Hết phiên 60 giây và hộp thoại xác nhận phạt chưa có test tự động; đã chạy tay.

---

## E. Câu hỏi giả định và gợi ý trả lời

**APDU**
1. *Sao không dùng APDU mở rộng?* Mục B1.
2. *Sao chữ ký chia hai lần?* 256 byte vượt 255, cắt đôi cho vừa APDU thường.
3. *`6986` là gì?* Lệnh bị cấm qua NFC: điện thoại không phát hành thẻ, không đọc hồ sơ, không thử PIN. (Chỉ có trong mã, không thử được trên thẻ ảo.)

**Đối tượng liên tục / tạm thời**
4. *Sao cờ "đã nhập PIN" để ở RAM?* Để rút thẻ là mất phiên (mục B2).
5. *Sao không tạo đối tượng khi chạy lệnh?* Không có dọn rác, tạo là tồn tại mãi (mục B2).
6. *Dùng tham số `install` làm gì?* Chỉ để đăng ký tên (AID) của applet; chưa có cấu hình riêng.

**Giao dịch**
7. *Rút thẻ lúc đổi PIN thì sao?* Hoặc cả PIN và bản bọc khóa cùng đổi, hoặc cùng giữ nguyên. Bộ đếm PIN sai bị trừ **trước** khi so sánh, nên không rút thẻ đúng lúc để được thử thêm.
8. *Giao dịch hoàn tác được cờ phiên không?* Không, chỉ hoàn tác dữ liệu liên tục (bài 3).
9. *Ghi ảnh dở thì sao?* Mỗi lần bắt đầu ghi ảnh mới sẽ xóa ảnh cũ; ảnh chỉ đọc được khi đã ghi đủ, và phải ghi đúng thứ tự vị trí.

**Mã hóa**
10. *PIN 6 số có dò được không?* Qua lệnh thì không: sai 3 lần thẻ khóa. Chỉ bóc chip mới dò được (mục B3).
11. *Sao lưu `wrapPin` bằng AES-ECB, còn hồ sơ và ảnh mã hóa ra sao?* `wrapPin` chỉ bọc một khối ngẫu nhiên 16 byte (DK) nên ECB không lộ quy luật. Hồ sơ và ảnh dùng AES-128-CBC với **IV cố định 16 byte `0x00` (`ZERO_IV`)** và đệm toàn `0x00` đến bội số 16 byte (theo góp ý giảng viên không dùng chuỗi ngẫu nhiên làm phần đệm); các giá trị ngẫu nhiên bảo mật thực sự (DK, salt của PIN, challenge C4, nonce C7, cặp khóa RSA) vẫn giữ nguyên. Rủi ro đã ghi rõ trong `security/README.md`: cùng một hồ sơ trên cùng một thẻ cho cùng một bản mã, nhưng hai thẻ khác nhau có DK khác nhau nên không lộ nội dung.
12. *PIN có lưu không?* Server và app không lưu. Thẻ giữ PIN trong `OwnerPIN` (không đọc ra được, có bộ đếm 3 lần) cùng salt và bản bọc khóa.
13. *Mất thẻ?* Server đặt thẻ `REVOKED` hoặc `BLOCKED`; kiosk dừng ngay ở bước ký RSA, trước khi hỏi PIN.
14. *Thủ thư đọc được hồ sơ không?* Không tự đọc được: cần PIN thành viên. Thủ thư chỉ có đường mở khóa/ đặt PIN, mỗi lần đều ghi nhật ký.

**Bài thực hành 5 (đối tượng dùng chung giữa applet)**
15. *Có dùng Shareable Interface không?* Chưa, vì hiện chỉ có một applet. Sẽ dùng nếu tách thành nhiều applet cần chia sẻ dữ liệu.
16. *Sao tiền không để trên thẻ?* Tiền trên thẻ phải chống sao chép thẻ và chống đưa số dư cũ trở lại; ví trên server có sổ giao dịch chỉ thêm dòng, đối chiếu được.

**Về dự án**
17. *Sao không có thẻ thật?* Dự án chạy trên thẻ ảo; applet và lệnh giống thẻ thật. Dùng thẻ thật sau này cần đóng gói applet và nạp vào thẻ, rồi đo lại vài thông số mục D.
18. *Dùng thẻ NTAG215 được không?* NTAG215 là thẻ nhớ, không có CPU để chạy applet, không khóa PIN, không ký RSA; chỉ làm tag sách mô phỏng, không thay thẻ thành viên.

---

## F. Checklist sáng báo cáo

- [ ] Server + PostgreSQL chạy, `psql` mở sẵn
- [ ] Đã chạy thử các bước 1–11 một lần
- [ ] **Không tắt app** sau khi phát hành thẻ (thẻ ảo mất khi tắt)
- [ ] Dữ liệu: thành viên chưa có thẻ, PIN `482913`
- [ ] Mở sẵn `card-spec.md` §2, §5 và phần khai báo trường của applet
- [ ] Phương án dự phòng: `SHELFTAP_API=fake`

---

## G. Bản đồ mã nguồn: tác vụ nào nằm ở đâu

Tất cả code applet nằm trong **một file**: [card/src/main/java/shelftap/card/LibraryCardApplet.java](../card/src/main/java/shelftap/card/LibraryCardApplet.java) (số dòng ở dưới là của file này). Test: `card/src/test/java/shelftap/card/LibraryCardAppletTest.java`.

| Tác vụ | Hàm / dòng | Phía gọi (desktop) |
|---|---|---|
| Khai báo `ZERO_IV`, đối tượng liên tục / tạm thời | dòng 67–106 | – |
| Cấp phát trong constructor, `install` | 108–126 | `desktop/.../card/JcardsimCardService.java` (cài applet vào thẻ ảo) |
| Bảng phân lệnh theo INS, chặn NFC | `process` 147–181 | `desktop/.../card/Apdu.java` (mã INS), `ApduCardService.java` |
| **Phát hành thẻ, sinh khóa** | `issue` 204–234 | `ApduCardService.issue` (dòng 52), `ui/flow/CardFlows.issue` (dòng 82) |
| **Mã hóa bằng PIN** | `deriveKek` 294, `wrapDataKeyUnderPin` 286, `checkPin` 256 | `ApduCardService.verifyPin` (dòng 68) |
| Đổi PIN trong một giao dịch | `setPin` 273–283 | `ApduCardService.changePin` (dòng 74) |
| **Khóa / mở khóa chủ động & đặt lại PIN (C4)** | `getChallenge` 313, `adminAuth` 322, `resetPin` 347, `setLock` 355 | `CardFlows.java` (`lockCard` 170, `unlockCard` 191, `unlock` 213); `ApduCardService.setLock` (111); server `CardCrypto.java` |
| Mã hóa / đọc hồ sơ (IV cố định `ZERO_IV`) | `readProfile` 379, `updateProfile` 390 | `ApduCardService` 116–121, `ProfileTlv`, `Padding` |
| Ghi / đọc ảnh theo khối (IV cố định `ZERO_IV`) | `photoBegin` 405, `photoWrite` 415, `photoRead` 437 | `ApduCardService.writePhoto` (147), `readPhoto` (126) |
| Ký RSA chứng minh thẻ (C7) | `authenticate` 467, `getPublicKey` 511 | `ApduCardService.authenticate` (176); server kiểm: `server/.../card/CardCrypto.java` dòng 59 |

### G1. Phát hành thẻ: khóa được sinh ra như thế nào (`issue`, dòng 204–234)

```java
rsaKeys.genKeyPair();                              // 207: cặp RSA-2048, khóa bí mật không bao giờ ra khỏi thẻ
Util.arrayCopy(buf, off, cardId, 0, ID_LEN);       // 209: số thẻ 8 byte (do server đặt)
adminKey.setKey(buf, pinOff + PIN_LEN);            // 210: K_admin 16 byte do server gửi, thẻ cất lại
random.generateData(salt, 0, BLOCK);               // 211: salt ngẫu nhiên 16 byte
random.generateData(scratch, S_KEY, BLOCK);        // 212: DK = 16 byte ngẫu nhiên (khóa dữ liệu)
dataKey.setKey(scratch, S_KEY);                    // 213: DK nạp vào khóa tạm (RAM)
aesEcb.init(adminKey, Cipher.MODE_ENCRYPT);
aesEcb.doFinal(scratch, S_KEY, BLOCK, wrapAdmin, 0);   // 214-215: wrapAdmin = AES(K_admin, DK)
wrapDataKeyUnderPin(buf, pinOff);                  // 216: tính wrapPin (xem G2)
pin.update(buf, pinOff, PIN_LEN);                  // 217: ghi PIN vào OwnerPIN
Util.arrayCopy(scratch, 0, wrapPin, 0, BLOCK);     // 218: lưu wrapPin
state = STATE_ACTIVE;                              // 222: bật thẻ (điểm "chốt": ghi một byte)
```

Điểm nên nói:
- Việc **chậm nhất (sinh RSA) làm trước** (dòng 206–207). Nếu thẻ bị rút giữa chừng thì `state` vẫn `BLANK` và gửi lại ISSUE là xong, không cần giao dịch.
- Thẻ chỉ nhận ISSUE khi còn là thẻ trắng (dòng 197), nên không thể phát hành đè lên thẻ đã dùng.
- DK sinh ngẫu nhiên **bên trong thẻ** (`random.generateData`), không ai ngoài thẻ biết. Trên thẻ chỉ có hai bản bọc: `wrapPin` và `wrapAdmin`.
- Cuối hàm (dòng 224) xóa sạch vùng nháp `scratch` để DK không còn trong RAM.
- Phía server, `K_admin` do `CardCrypto.java` dòng 28–35 suy ra: `HMAC-SHA256(K_master, "ShelfTap-admin" ‖ cardId)`, lấy 16 byte đầu, không lưu. Server đưa K_admin cho desktop **một lần duy nhất** lúc phát hành (`CardFlows.java` dòng 104–110: gửi cho thẻ rồi xóa số 0).

### G2. Mã hóa bằng PIN (dòng 256–300)

Tạo chìa phụ KEK từ PIN (dòng 294–300):

```java
private void deriveKek(byte[] buf, short pinOff) {
    sha256.reset();
    sha256.update(salt, 0, BLOCK);                      // trộn salt trước
    sha256.doFinal(buf, pinOff, PIN_LEN, scratch, 0);   // rồi PIN: SHA-256(salt ‖ PIN)
    kek.setKey(scratch, 0);                             // dùng 16 byte đầu làm khóa AES
    Util.arrayFillNonAtomic(scratch, 0, 32, (byte) 0);  // xóa nháp
}
```

Khóa DK lại bằng KEK (dòng 276–281): `wrapPin = AES-ECB(KEK, DK)`.

Mở hộp khi nhập PIN (`checkPin`, dòng 247–261):

```java
if (pin.getTriesRemaining() == 0) ISOException.throwIt(SW_PIN_BLOCKED);          // hết lượt: 6983
if (!pin.check(buf, off, PIN_LEN))                                               // so PIN, trừ một lượt
    ISOException.throwIt((short) (SW_WRONG_PIN | pin.getTriesRemaining()));      // sai: 63Cx
deriveKek(buf, off);                                // tính lại KEK từ PIN vừa nhập
aesEcb.init(kek, Cipher.MODE_DECRYPT);
aesEcb.doFinal(wrapPin, 0, BLOCK, scratch, S_KEY);  // mở hộp wrapPin ra DK
dataKey.setKey(scratch, S_KEY);                     // DK vào khóa tạm (RAM)
```

Sau đó `readProfile` (dòng 379–388) và `photoRead` (dòng 437–459) dùng `dataKey` để giải mã AES-CBC với IV cố định `ZERO_IV` (`00`×16, dòng 67–69). Hồ sơ lưu chỉ gồm bản mã (không lưu IV kèm theo, `updateProfile` dòng 390–401); phía máy tính đệm toàn `0x00` đến bội số 16 byte (`Padding.java`).

Vì `dataKey` và `kek` là khóa **tạm thời** (dòng 114–115: `TYPE_AES_TRANSIENT_DESELECT`), rút thẻ là mất; `clearSession` (dòng 136–145) xóa thêm khi chọn lại applet.

Đổi PIN (`setPin`, dòng 273–283): lấy DK đang nạp, bọc lại dưới PIN mới, rồi

```java
JCSystem.beginTransaction();
pin.update(buf, off, PIN_LEN);                       // PIN mới
Util.arrayCopy(scratch, 0, wrapPin, 0, BLOCK);       // bản bọc mới
locked = 0;                                          // xóa cờ khóa nếu có
JCSystem.commitTransaction();                        // cả nhóm cùng đổi hoặc cùng không đổi
```

### G3. Thủ thư khóa / mở khóa chủ động và đặt lại PIN (dòng 313–375)

- `getChallenge` (dòng 313): thẻ sinh 16 byte ngẫu nhiên, dùng được một lần.
- Desktop gửi challenge cho server (`HttpLibraryApi.adminResponse` → `POST /api/cards/{id}/admin-response`); server tính `AES(K_admin, challenge)` trả về.
- `adminAuth` (dòng 322): thẻ tự tính lại `AES(adminKey, challenge)` rồi so từng byte; đúng thì mở `wrapAdmin` ra DK, đặt cờ `adminOk`. So sánh không dừng sớm (cộng dồn `diff`) để tránh lộ thông tin qua thời gian.
- `setLock` (dòng 355–375, `80 2A P1 00`): `P1=01` đặt `locked = 1` và `pin.reset()`; `P1=00` đặt `locked = 0` và gọi `pin.resetAndUnblock()` trong một `JCSystem` transaction (khôi phục 3 lượt thử, **giữ nguyên PIN cũ**, không cần đặt PIN mới).
- `resetPin` (dòng 347): chỉ dùng khi quên PIN; đặt PIN mới bằng `setPin` ở trên, bộ đếm sai về 3.

### G4. Chứng minh thẻ thật bằng RSA (dòng 467–510)

Thẻ tính `SHA-256(cardId ‖ nonce)`, dựng khối chuẩn PKCS#1 v1.5 (`00 01 FF…FF 00 ‖ DigestInfo ‖ hash`), ký bằng khóa bí mật RSA (`rsaRaw.doFinal`), trả 128 byte đầu; 128 byte sau lấy ở lệnh `80 60 01 00`. Server kiểm bằng `SHA256withRSA` (`CardCrypto.java` dòng 59–67) với khóa công khai đã lưu lúc phát hành (`getPublicKey`, dòng 511–530).

### G5. Cách chứng minh khi thầy hỏi "chạy thử cho xem"

- Chạy test của thẻ: `.\gradlew.bat :card:test` (24 test, gồm khóa/mở khóa chủ động `SET LOCK`, IV cố định cho bản mã xác định, ba lần sai PIN thì khóa, đổi PIN, đặt lại PIN, chữ ký RSA kiểm được).
- Chạy một test: `.\gradlew.bat :card:test --tests 'shelftap.card.LibraryCardAppletTest.threeWrongPinsBlockTheCard'`.
