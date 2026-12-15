# PLAYBOOK — bộ thuyết trình bảo mật ShelfTap, từ bằng chứng đến buổi trình bày

Đọc tệp này trước khi viết, cắt, sửa hay trình bày bất kỳ phần nào của bộ thuyết trình bảo mật. Thư mục: `security/presentation/`. Cách làm theo `optimization/study/PLAYBOOK.md` (một nguồn Markdown cho mỗi sản phẩm, mọi con số có hồ sơ, giới hạn nói một lần và nói thẳng), rút gọn cho một báo cáo tiến độ.

## 1. Câu chuyện trong một đoạn

ShelfTap là ứng dụng thư viện NFC, và từ ngày 15/12/2026 server của nó chạy thật trên Internet. Bài kể chuyện bảy kẻ tấn công lần lượt thử phá server đó: kẻ đoán mật khẩu, kẻ nhặt được token, kẻ ngồi cùng Wi-Fi, người nhặt được thẻ, thành viên sửa app để mượn chùa, người cầm điện thoại không phải của mình, và kẻ nhắm thẳng vào máy chủ. Mỗi kẻ là một nhóm cơ chế theo OWASP MASVS, có lớp chặn, bằng chứng và khe hở còn lại. Kẻ thứ tám, người có bản sao cơ sở dữ liệu, vẫn thắng vì CCCD, ngày sinh, số điện thoại còn lưu rõ (SEC-79, kế hoạch việc số 1). Tỷ số nói ở đầu và cuối: nhóm theo dõi [[N]] cơ chế bảo mật trong `security/EVIDENCE.md`: [[N status=VERIFIED]] đã kiểm chứng bằng kiểm thử tự động, [[N status=IMPLEMENTED]] đã cài đặt chưa có kiểm thử tự động, [[N status=PARTIAL]] làm một phần, [[N status="KNOWN LIMIT"]] hạn chế đã biết, [[N status=PLANNED]] mới lên kế hoạch; [[N batch=merge]] cơ chế (SEC-84 đến SEC-99) do nhánh làm cứng thêm sau đợt kiểm tra, [[N batch=deploy]] cơ chế (SEC-100 đến SEC-104) thêm khi triển khai. Dữ liệu được kiểm kê thành [[PT sec=all]] mục, phân loại theo Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP. Chưa có quét MobSF hay JADX, chưa có video demo, chưa thử trên thẻ thật.

## 2. Sản phẩm và cách build

| Nguồn (sửa ở đây) | Sinh ra | Dùng để |
|---|---|---|
| `BAO-CAO-TIEN-DO.md` | `out/BaoCao-TienDo-BaoMat.docx` | báo cáo tiến độ nộp cho giảng viên |
| `SLIDES.md` | `out/Slide-BaoMat.pptx` | slide trình chiếu; ghi chú người trình bày lấy từ `KICH-BAN.md` |
| `KICH-BAN.md` | `out/KichBan-ThuyetTrinh-BaoMat.docx` | lời nói từng slide, hỏi đáp, checklist |
| `PLAYBOOK.md` | `out/PLAYBOOK.md` (bản đã thay số đếm) | thứ tự trình bày, demo, quy tắc, checklist; đọc bản trong `out/` khi trình bày |
| `diagrams.py` | `out/img/*.png` | bốn sơ đồ vẽ bằng Pillow, build sinh lại mỗi lần |
| `co-che.tsv` | (đầu vào) | thành phần và nhóm MASVS của từng SEC-nn |
| `demo-log/` | (đã ghi) | kết quả các lệnh demo đã chạy, dùng làm dự phòng |
| `demo-khoa-tai-khoan.sh` | | demo bước 3: sáu lần đăng nhập sai vào server demo |
| `anh/` | | ảnh chụp server demo cho slide 2 |

```
python3 security/presentation/build.py                 # build vào out/
python3 security/presentation/build.py --pdf           # thêm bước chuyển PDF bằng LibreOffice vào out/pdf/ để kiểm tra hiển thị
python3 security/presentation/build.py --strict --pdf  # bản cuối: chỉ còn chỗ trống NHÓM, mọi SEC-nn có trong EVIDENCE.md
python3 security/presentation/build.py --check         # bảng thời lượng có khớp SLIDES.md không (không ghi gì)
python3 security/presentation/build.py outline         # in đề cương nhóm kèm số đoạn, để soát trích dẫn
```

Không sửa tệp trong `out/` bằng tay; sửa nguồn rồi build lại. Cần python-docx, python-pptx, markdown-it-py, Pillow; chuyển PDF cần LibreOffice.

## 3. Quy tắc để con số đáng tin

1. **Không có số nào không có hồ sơ.** Mọi khẳng định về cơ chế bảo mật trích mã SEC-nn trong `security/EVIDENCE.md`; mọi khẳng định về dữ liệu, phân loại, nơi lưu trữ và mã hoá trích mục trong `security/phan-tich-du-lieu-ma-hoa.md`. Hai tệp đó giữ path:line, kiểm thử và log; bộ thuyết trình chỉ trích mã, không chép lại bằng chứng.
2. **Căn cứ bên ngoài phải là văn bản gốc**: luật hiện hành là Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP (Nghị định 13/2023/NĐ-CP đã hết hiệu lực từ 01/01/2026 nên không dùng làm căn cứ), chuẩn (OWASP MASVS v2, NIST SP 800-38D, RFC) kèm điều khoản và URL (slide D2).
3. **Số đếm không gõ tay.** Số cơ chế, số ca kiểm thử, số mục dữ liệu và trạng thái cạnh mã SEC-nn dùng macro hai ngoặc vuông (N, T, PT, ST, TABLE); build.py tính từ EVIDENCE.md, `security/evidence/test-runs/*.txt` và bảng kiểm kê. build.py dừng nếu một SEC-nn không có trong EVIDENCE.md hoặc trạng thái viết cạnh nó sai.
4. **Trạng thái nói đúng tên.** VERIFIED là "đã kiểm chứng bằng kiểm thử tự động"; IMPLEMENTED là "đã cài đặt, chưa có kiểm thử tự động"; PARTIAL, PLANNED, KNOWN LIMIT nói rõ phần thiếu. Không làm tròn IMPLEMENTED thành VERIFIED.
5. **Không tuyên bố tuyệt đối.** Không nói "an toàn tuyệt đối", "đã tuân thủ pháp luật", "không còn lỗ hổng" (đề cương nhóm Bảng 16, README.md R8). Cách phân loại pháp lý là cách đọc của nhóm, không phải tư vấn pháp lý.
6. **Phần chưa xong được nói rõ như phần đã xong.** Slide 19, 22, 23 và D3 là bắt buộc, không cắt khi thiếu giờ. Mỗi slide kẻ tấn công (11 đến 17) giữ dòng khe hở của nó.
7. **Khi EVIDENCE.md đổi**, chạy lại build: số trên slide, kịch bản và báo cáo tự đổi theo. Chỉ phải sửa tay những câu chữ nói về trạng thái cụ thể (ví dụ danh sách cơ chế PARTIAL ở slide 22).
8. **Chỉ dữ liệu giả lập và ứng dụng của nhóm** khi demo (đề cương P80, R6). Demo trên server demo dùng email bịa, không đăng nhập sai vào tài khoản mẫu.
9. **Kể chuyện, không đọc bảng.** Bảng trên slide để thầy cô đọc; lời nói chỉ nêu điều kẻ tấn công muốn, cái chặn nó và khe hở. Mỗi phần kết bằng một câu nối sang phần sau (KICH-BAN.md §Cách kể).

## 4. Đường đi của một con số

```
mã nguồn @ main 6da6f4d ──► kiểm thử + log (security/evidence/) ──► security/EVIDENCE.md (SEC-01..SEC-83, trạng thái)
nhánh làm cứng gộp ──► test-runs/after-merge/ ─────────────────► EVIDENCE.md §Addendum (SEC-84..SEC-99)
triển khai 15/12/2026 ──► kiểm tra tay trên server demo ─────────► EVIDENCE.md §Addendum 2 (SEC-100..SEC-104)
                                                                          │
security/phan-tich-du-lieu-ma-hoa.md (kiểm kê dữ liệu, Luật 91 và NĐ 356, nơi lưu, mã hoá)
                                                                          │
                                                                          ▼
              BAO-CAO-TIEN-DO.md · SLIDES.md · KICH-BAN.md · PLAYBOOK.md  ──build.py──►  out/*.docx, out/*.pptx, out/PLAYBOOK.md (+ out/pdf/)
```

build.py kiểm tra mỗi lần chạy: tiêu đề và mốc thời gian trong KICH-BAN.md khớp SLIDES.md; mọi SEC-nn được trích có trong EVIDENCE.md; mọi slide có dòng Nguồn; không có địa chỉ e-mail; Nghị định 13 chỉ xuất hiện trên dòng nói rõ nó đã hết hiệu lực.

## 5. Thứ tự trình bày

Năm phần: A Mở đầu (server đang chạy, tỷ số, luật chơi), B Dữ liệu và lưu trữ (kho báu), C Tính năng bảo mật (bảy kẻ tấn công và kẻ thứ tám, nhóm theo OWASP MASVS), D Bằng chứng và tiến độ, E Kết thúc (tỷ số cuối). Bảng dưới do build.py sinh từ SLIDES.md.

<!-- TIMING:START -->
<!-- generated by build.py from SLIDES.md; edit SLIDES.md, not this table -->

| Slide | Phần | Tiêu đề | Thời lượng | Mốc |
|---|---|---|---|---|
| 1 |  | Bảy cách tấn công một thư viện | 20 giây | 0:00–0:20 |
| 2 | A · Mở đầu | Server này đang chạy, ngay lúc này | 45 giây | 0:20–1:05 |
| 3 | A · Mở đầu | Tỷ số trước, giải thích sau | 45 giây | 1:05–1:50 |
| 4 | A · Mở đầu | Một luật chơi duy nhất | 40 giây | 1:50–2:30 |
| 5 | B · Dữ liệu và lưu trữ | Kho báu nằm ở đâu | 50 giây | 2:30–3:20 |
| 6 | B · Dữ liệu và lưu trữ | Trong kho báu có gì | 45 giây | 3:20–4:05 |
| 7 | B · Dữ liệu và lưu trữ | Luật nói gì về kho báu | 45 giây | 4:05–4:50 |
| 8 | B · Dữ liệu và lưu trữ | Cất ở đâu: chọn gì, loại gì | 50 giây | 4:50–5:40 |
| 9 | B · Dữ liệu và lưu trữ | Khoá bằng gì | 50 giây | 5:40–6:30 |
| 10 | C · Tính năng bảo mật | Bảy kẻ tấn công | 40 giây | 6:30–7:10 |
| 11 | C · Tính năng bảo mật · MASVS-AUTH | Kẻ số 1: đoán mật khẩu | 60 giây | 7:10–8:10 |
| 12 | C · Tính năng bảo mật · MASVS-AUTH, STORAGE, CRYPTO | Kẻ số 2: nhặt được token | 60 giây | 8:10–9:10 |
| 13 | C · Tính năng bảo mật · MASVS-NETWORK | Kẻ số 3: ngồi cùng Wi-Fi quán cà phê | 50 giây | 9:10–10:00 |
| 14 | C · Tính năng bảo mật · MASVS-AUTH, CRYPTO | Kẻ số 4: nhặt được thẻ thư viện | 50 giây | 10:00–10:50 |
| 15 | C · Tính năng bảo mật · MASVS-AUTH, CODE | Kẻ số 5: sửa app để mượn chùa | 60 giây | 10:50–11:50 |
| 16 | C · Tính năng bảo mật · MASVS-PLATFORM, RESILIENCE, PRIVACY | Kẻ số 6: cầm điện thoại không phải của mình | 50 giây | 11:50–12:40 |
| 17 | C · Tính năng bảo mật · MASVS-CODE, NETWORK, STORAGE | Kẻ số 7: nhắm thẳng vào máy chủ | 50 giây | 12:40–13:30 |
| 18 | C · Tính năng bảo mật | Bảng tỷ số theo MASVS | 35 giây | 13:30–14:05 |
| 19 | C · Tính năng bảo mật · MASVS-STORAGE, PRIVACY | Kẻ số 8, chưa có gì chặn: bản sao cơ sở dữ liệu | 50 giây | 14:05–14:55 |
| 20 | D · Bằng chứng và tiến độ | Bằng chứng: kiểm thử đã chạy | 50 giây | 14:55–15:45 |
| 21 | D · Bằng chứng và tiến độ | Demo: tấn công thật | 120 giây | 15:45–17:45 |
| 22 | D · Bằng chứng và tiến độ | Đã xong, chưa xong | 60 giây | 17:45–18:45 |
| 23 | D · Bằng chứng và tiến độ | Phát hiện từ đợt kiểm tra | 45 giây | 18:45–19:30 |
| 24 | D · Bằng chứng và tiến độ | Kế hoạch tiếp theo | 50 giây | 19:30–20:20 |
| 25 | E · Kết thúc | Tỷ số cuối | 30 giây | 20:20–20:50 |
| **25** | | **Tổng phần chính** | **20:50** | |

Slide dự phòng (không tính giờ): D1 Thành phần và trạng thái, D2 Căn cứ pháp lý và chuẩn, D3 Hạn chế đã biết, D4 Lệnh chạy kiểm thử, D5 Đối chiếu yêu cầu của đề cương.
<!-- TIMING:END -->

**Phân công** (tên là chỗ trống của nhóm; mỗi người nói khoảng một phần tư thời lượng).

| Người nói | Slide | Mốc | Chuyển lượt |
|---|---|---|---|
| Người 1: {{NHÓM: tên}} | 1 đến 7 (server đang chạy, tỷ số, luật chơi, kho báu, luật pháp) | 0:00–4:50 | "Biết kho báu ở đâu rồi, giờ xem nó được cất và khoá thế nào" |
| Người 2: {{NHÓM: tên}} | 8 đến 12 (cất ở đâu, khoá bằng gì, bảy kẻ tấn công, kẻ số 1 và 2) | 4:50–9:10 | "Kẻ số ba thì không cần mật khẩu hay token, chỉ cần ngồi gần bạn" |
| Người 3: {{NHÓM: tên}} | 13 đến 19 (kẻ số 3 đến 8, bảng tỷ số MASVS) | 9:10–14:55 | "Nói thì dễ. Bạn X sẽ cho xem bằng chứng, và tấn công thật" |
| Người 4: {{NHÓM: tên}} | 20 đến 25 (kiểm thử, demo, đã xong chưa xong, phát hiện, kế hoạch, tỷ số cuối) | 14:55–20:50 | mời đặt câu hỏi |

Người 4 gõ lệnh demo (slide 21). Người 1 giữ máy dự phòng đã mở sẵn `demo-log/` và `EVIDENCE.md`. Mỗi người tự trả lời câu hỏi thuộc phần mình; câu hỏi chéo thì chuyển cho người nói phần đó theo bảng slide trong câu trả lời ở KICH-BAN.md.

**Nếu phải rút gọn.** Đọc gọn các slide 6, 7, 9, 16 và 18 (mỗi slide nói khoảng 25 giây): tiết kiệm khoảng 1:40, còn khoảng 19 phút. Không được rút gọn slide 4 (luật chơi và trạng thái), 19, 20, 22 và 23 (bằng chứng và phần chưa làm). Nếu chỉ còn mười phút: nói slide 1, 2, 3, 4, 5, 10, 11, 15, 19, 21 (chỉ bước 3), 22, 25.

## 6. Demo

Mục tiêu: ba lần tấn công thật, mỗi lần đúng một kẻ tấn công đã kể. Bước 1 và 2 chạy kiểm thử tự động chứng minh một cơ chế VERIFIED; bước 3 tấn công chính server demo trên Internet. Sau mỗi bước mở đúng dòng SEC trong `security/EVIDENCE.md`. Đề cương nhóm khuyên quay video trước (README.md R5); gói này chưa có video, dự phòng là kết quả đã chạy trong `demo-log/`. Chỉ dùng dữ liệu giả lập: thẻ mô phỏng (jCardSim), ứng dụng của nhóm, và một email bịa trên server demo.

**Cách diễn.** Trước bước 1, hỏi khán giả "lần thứ ba có gì khác?" rồi mới chạy. Ở bước 3, đọc to từng dòng kết quả và dừng một nhịp trước dòng thứ sáu.

**Chuẩn bị (làm trước buổi trình bày, một lần, trên máy trình bày).** Máy cần JDK 21, Android SDK cho bước 2 (root build không cần SDK, `android/` cần), `curl` và mạng tới server demo cho bước 3. Chạy bước 1 và 2 một lượt để Gradle tải sẵn phụ thuộc; sau đó mỗi lệnh chạy nhanh. Đặt cửa sổ terminal ở thư mục gốc kho mã. Kiểm tra nhanh:

```
java -version                 # JDK 21
curl -s -o /dev/null -w "%{http_code}\n" https://103-188-242-182.sslip.io/actuator/health   # 200
git rev-parse --short HEAD    # ghi lại; log demo ghi nhận ở main @ 6da6f4d
```

Mỗi lệnh gồm hai phần: chạy ca kiểm thử với `--rerun` (không dùng bộ nhớ đệm), rồi in dòng kết quả từ tệp XML của Gradle.

### Bước 1. Thẻ: ba PIN sai thì khoá thẻ (SEC-44 · [[ST SEC-44]])

Thư mục: gốc kho mã. Thời gian: khoảng 2 giây (log: 1,5 giây).

```
./gradlew :card:test --rerun --tests 'shelftap.card.LibraryCardAppletTest.threeWrongPinsBlockTheCard' --console=plain && grep -h -E '<testsuite |<testcase ' card/build/test-results/test/TEST-shelftap.card.LibraryCardAppletTest.xml | sed -E 's/ (timestamp|hostname|time)="[^"]*"//g'
```

Kết quả mong đợi (cuối đầu ra):

```
BUILD SUCCESSFUL in 1s
<testsuite name="shelftap.card.LibraryCardAppletTest" tests="1" skipped="0" failures="0" errors="0">
  <testcase name="threeWrongPinsBlockTheCard()" classname="shelftap.card.LibraryCardAppletTest"/>
```

Nói: ca này gửi ba PIN sai vào applet trên thẻ mô phỏng và kiểm tra thẻ bị khoá. Sau đó mở dòng SEC: `grep -n -A12 '^### SEC-44' security/EVIDENCE.md`.

Dự phòng: `cat security/presentation/demo-log/demo1-card-pin.txt` (thoát 0, 1 ca, ngày 08/12/2026).

### Bước 2. Android: AES-256-GCM từ chối bản mã bị sửa (SEC-53 · [[ST SEC-53]])

Thư mục: `android/`. Thời gian: khoảng 2 giây khi đã có bộ nhớ đệm Gradle (log: 1,9 giây); lần đầu trên máy mới có thể lâu hơn nhiều.

```
cd android && ./gradlew testDebugUnitTest --rerun --tests 'shelftap.android.security.AesGcmTest' --console=plain && grep -h -E '<testsuite |<testcase ' app/build/test-results/testDebugUnitTest/TEST-shelftap.android.security.AesGcmTest.xml | sed -E 's/ (timestamp|hostname|time)="[^"]*"//g'; cd ..
```

Kết quả mong đợi (cuối đầu ra): `BUILD SUCCESSFUL` và một dòng `<testsuite name="shelftap.android.security.AesGcmTest" tests="6" skipped="0" failures="0" errors="0">` với sáu dòng `<testcase`: `blobIsVersionIvCiphertextAndEveryEncryptionUsesAFreshIv`, `aChangedBlobIsRejected`, `rejectsABlobThatIsNotOurs`, `roundTrips`, `packAndUnpackAreInverse`, `aDifferentKeyOrAadIsRejected`.

Nói: dừng ở ca `aChangedBlobIsRejected`: bản mã bị sửa thì bị từ chối. Phần khoá Keystore không xuất được (SEC-54 · [[ST SEC-54]]) chưa có kiểm thử tự động; nói rõ. Mở dòng SEC: `grep -n -A12 '^### SEC-53' security/EVIDENCE.md`.

Dự phòng: `cat security/presentation/demo-log/demo2-android-aesgcm.txt` (thoát 0, 6 ca).

### Bước 3. Server demo: sáu lần sai thì khoá tài khoản (SEC-04 · [[ST SEC-04]])

Thư mục: gốc kho mã. Cần mạng tới server demo. Thời gian: khoảng 3 giây.

```
bash security/presentation/demo-khoa-tai-khoan.sh
```

Script đăng nhập sai sáu lần vào cùng một email bịa, mới cho mỗi lần chạy (`ke-doan-mat-khau-<giờ phút giây>@shelftap.test`), nên không khoá tài khoản của ai. Kết quả mong đợi:

```
Lần 1: HTTP 401 "code":"INVALID_CREDENTIALS"
...
Lần 5: HTTP 401 "code":"INVALID_CREDENTIALS"
Lần 6: HTTP 423 "code":"ACCOUNT_LOCKED"
```

Nói: email này không tồn tại mà vẫn bị khoá y như email thật, nên kẻ tấn công không dò được email nào có tài khoản (SEC-02 · [[ST SEC-02]]). Cơ chế đã kiểm chứng bằng kiểm thử `AuthTest#fiveFailuresLockTheAccountForTheWindow`; đây là cùng cơ chế chạy trên máy chủ thật. Mở dòng SEC: `grep -n -A12 '^### SEC-04' security/EVIDENCE.md`.

Giới hạn tần suất theo IP là 20 yêu cầu đăng nhập mỗi phút (SEC-05 · [[ST SEC-05]]): mỗi lần chạy dùng 6, nên không chạy quá ba lần trong một phút (kể cả lúc tập), nếu không sẽ thấy 429 thay vì 423.

Dự phòng: `cat security/presentation/demo-log/demo4-live-lockout.txt` (server demo, 15/12/2026, lần 6 trả 423). Nếu không có mạng: chạy kiểm thử của cùng cơ chế (cần Docker, khoảng 10 giây):

```
./gradlew :server:test --rerun --tests 'shelftap.server.AuthTest.fiveFailuresLockTheAccountForTheWindow' --console=plain && grep -h -E '<testsuite |<testcase ' server/build/test-results/test/TEST-shelftap.server.AuthTest.xml | sed -E 's/ (timestamp|hostname|time)="[^"]*"//g'
```

hoặc mở `demo-log/demo3-server-lockout.txt` (thoát 0, 1 ca). Trên ổ NTFS, lần chạy đầu có thể báo `java.io.IOException: Unable to delete directory '.../server/build/test-results/test/binary'`: chạy lại đúng lệnh đó.

### Nếu demo hỏng

| Tình huống | Làm |
|---|---|
| bước 3 trả 429 `RATE_LIMITED` | đã chạy quá ba lần trong một phút; nói "đây là giới hạn tần suất theo IP, kẻ số 1 gặp lớp chặn thứ hai", chờ một phút hoặc mở `demo-log/demo4-live-lockout.txt` |
| bước 3 không kết nối được (mạng phòng chặn) | bật điểm phát Wi-Fi của điện thoại, hoặc mở `demo-log/demo4-live-lockout.txt` |
| một lệnh lỗi hoặc treo quá 30 giây | Ctrl+C, nói "lệnh này cần môi trường đầy đủ", mở tệp `demo-log/` tương ứng: có lệnh, đầu ra, mã thoát và ngày chạy |
| lệnh kiểm thử dự phòng của bước 3 báo `java.io.IOException: Unable to delete directory` | chạy lại đúng lệnh một lần (lỗi khoá tệp trên ổ NTFS) |
| cả ba lệnh hỏng | mở `security/evidence/test-runs/{card,server,desktop,android}.txt`: dòng đầu có `total N pass N fail N error N skip N`, phía dưới là từng ca; nói đây là kết quả chạy ngày 08/12/2026 ở main @ 6da6f4d; bản chạy sau khi gộp nằm ở `test-runs/after-merge/` |
| máy không mở được terminal | dùng slide 20 (bảng kiểm thử) và D4 (lệnh chạy) |

Không bao giờ nói kết quả dự phòng là kết quả chạy trực tiếp: nói "đây là kết quả đã chạy trước, ghi ngày giờ ở đầu tệp".

## 7. Hỏi đáp

Danh sách đầy đủ câu hỏi dự kiến và câu trả lời có nguồn nằm ở `KICH-BAN.md` §Câu hỏi dự kiến. Mười một câu hay gặp nhất, để nhớ nhanh:

| Câu hỏi | Trả lời ngắn | Slide, nguồn |
|---|---|---|
| Chưa quét MobSF, JADX sao? | chưa làm, là việc số 4; nay có APK release trên server demo để quét, sẽ xác minh từng phát hiện | 24, D5; R4, R8 |
| VERIFIED có nghĩa là an toàn? | không: chỉ là có mã và kiểm thử tự động xanh cho một hành vi cụ thể | 4, 25; Bảng 16 |
| CCCD lưu rõ sao không mã hoá? | đúng, SEC-79 PLANNED; đề xuất AES-256-GCM và blind index HMAC | 19, 24; phan-tich §5.2 |
| Vì sao tiền không nằm trên thẻ? | thẻ có thể bị khôi phục trạng thái cũ; server là nguồn chân lý | 8, 15; SPEC.md §8 |
| PIN sáu số có dò được không? | thẻ khoá sau ba lần sai; nhưng dump chip thì dò được ngoại tuyến (SEC-48) | 14, D3 |
| Máy root thì sao? | chỉ cảnh báo; server quyết định | 16, D3; SEC-67 |
| Sao slide nhắc Nghị định 13? | mã từng trích (F-1), đã hết hiệu lực; đã thay bằng Luật 91 và NĐ 356 (SEC-83) | 7, 23; NĐ 356 Điều 42 |
| Số trên slide lấy ở đâu? | build.py đếm từ EVIDENCE.md và test-runs | D1, D4; README.md |
| Đăng xuất rồi token còn dùng được không? | không, từ khi gộp nhánh làm cứng: phiên bị thu hồi thì token bị từ chối ngay (SEC-84) | 12, 23 |
| Ghim chứng chỉ đã làm chưa? | đã làm từ 15/12/2026: ghim ba gốc Let's Encrypt; cái giá là máy chủ chỉ được dùng Let's Encrypt | 13, D3; SEC-65, SEC-97 |
| Server công khai có an toàn không? | chỉ dữ liệu mẫu; SSH chỉ bằng khoá, DB không mở; nhưng đang chạy chế độ dev (SEC-104) | 17, 22 |

Nguyên tắc trả lời:

- Trả lời bằng mã SEC-nn và trạng thái của nó; mở D1 nếu cần bảng đầy đủ.
- Câu hỏi về điều chưa làm: nói thẳng là chưa làm, trỏ tới slide 22 và 24.
- Câu hỏi ngoài phạm vi (pentest, xác nhận pháp lý, backend production): nói rõ đó là giới hạn của đợt này, đúng như đề cương xếp loại (README.md R10).
- Không biết thì nói không biết và ghi lại câu hỏi; không đoán.

## 8. Checklist

**Khi EVIDENCE.md hoặc phân tích dữ liệu đổi**
- [ ] `security/EVIDENCE.md` và `security/phan-tich-du-lieu-ma-hoa.md` đã được alpha xác nhận.
- [ ] `build.py --strict --pdf` thoát 0; chỉ còn chỗ trống NHÓM.
- [ ] Đọc lại các câu nói về trạng thái cụ thể (slide 11 đến 19, 22, 23, 24, D3 và các câu tương ứng trong KICH-BAN.md, BAO-CAO-TIEN-DO.md).
- [ ] Chạy lại các lệnh demo, ghi đè `demo-log/` nếu kết quả đổi.

**Trước buổi trình bày**
- [ ] Nhóm đã điền chỗ trống NHÓM: bìa (thành viên, lớp, giảng viên, ngày), slide 24 (ngày từng việc), bảng phân công mục 5.
- [ ] Bấm giờ một lượt đầy đủ, gồm demo: phần chính 20:50.
- [ ] Chạy thử ba lệnh demo trên máy trình bày; server demo mở được từ mạng của phòng.
- [ ] Mở sẵn `security/EVIDENCE.md` (dòng SEC-44, SEC-53, SEC-04), `demo-log/` và trang server demo (slide 2).
- [ ] Mang bản PDF của slide (`out/pdf/Slide-BaoMat.pdf`) phòng khi máy chiếu không mở được pptx; slide chạy được khi không có mạng (slide 2 có ảnh chụp sẵn).
- [ ] Mỗi người đọc lại phần Lưu ý của slide mình nói trong KICH-BAN.md.

**Trong buổi trình bày**
- [ ] Nói trạng thái đúng tên; không nói "an toàn tuyệt đối".
- [ ] Nói rõ khi chuyển sang kết quả dự phòng.
- [ ] Ghi lại câu hỏi giảng viên đã hỏi.

**Sau buổi trình bày**
- [ ] Thêm câu hỏi mới vào KICH-BAN.md §Câu hỏi dự kiến cho lần sau.
