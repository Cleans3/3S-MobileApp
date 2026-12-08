# PLAYBOOK — bộ thuyết trình bảo mật ShelfTap, từ bằng chứng đến buổi trình bày

Đọc tệp này trước khi viết, cắt, sửa hay trình bày bất kỳ phần nào của bộ thuyết trình bảo mật. Thư mục: `security/presentation/`. Cách làm theo `optimization/study/PLAYBOOK.md` (một nguồn Markdown cho mỗi sản phẩm, mọi con số có hồ sơ, giới hạn nói một lần và nói thẳng), rút gọn cho một báo cáo tiến độ.

## 1. Câu chuyện trong một đoạn

ShelfTap là ứng dụng thư viện NFC; phần bảo mật theo nguyên tắc ứng dụng chỉ yêu cầu, server quyết định. Nhóm theo dõi [[N]] cơ chế bảo mật trong `security/EVIDENCE.md`: [[N status=VERIFIED]] đã kiểm chứng bằng kiểm thử tự động, [[N status=IMPLEMENTED]] đã cài đặt chưa có kiểm thử tự động, [[N status=PARTIAL]] làm một phần, [[N status="KNOWN LIMIT"]] hạn chế đã biết, [[N status=PLANNED]] mới lên kế hoạch; [[N batch=merge]] cơ chế trong số đó (SEC-84 đến SEC-99) do nhánh làm cứng thêm sau đợt kiểm tra. Mối đe doạ được liệt kê đầy đủ ở `security/threat-model.md`. Dữ liệu được kiểm kê thành [[PT sec=all]] mục, phân loại theo Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP, mỗi loại có nơi lưu và phương án mã hoá kèm lý do chọn và loại. Một khoảng trống cần nói thẳng: CCCD, ngày sinh, số điện thoại còn lưu rõ trong PostgreSQL (SEC-79, kế hoạch việc số 1). Chưa có quét MobSF hay JADX, chưa có video demo, chưa thử trên thẻ thật.

## 2. Sản phẩm và cách build

| Nguồn (sửa ở đây) | Sinh ra | Dùng để |
|---|---|---|
| `BAO-CAO-TIEN-DO.md` | `out/BaoCao-TienDo-BaoMat.docx` | báo cáo tiến độ nộp cho giảng viên |
| `SLIDES.md` | `out/Slide-BaoMat.pptx` | slide trình chiếu; ghi chú người trình bày lấy từ `KICH-BAN.md` |
| `KICH-BAN.md` | `out/KichBan-ThuyetTrinh-BaoMat.docx` | lời nói từng slide, hỏi đáp, checklist |
| `PLAYBOOK.md` | `out/PLAYBOOK.md` (bản đã thay số đếm) | thứ tự trình bày, demo, quy tắc, checklist; đọc bản trong `out/` khi trình bày |
| `diagrams.py` | `out/img/*.png` | bốn sơ đồ vẽ bằng Pillow, build sinh lại mỗi lần |
| `co-che.tsv` | (đầu vào) | thành phần và nhóm MASVS của từng SEC-nn |
| `demo-log/` | (đã ghi) | kết quả ba lệnh demo đã chạy, dùng làm dự phòng |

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
6. **Phần chưa xong được nói rõ như phần đã xong.** Slide 20, 21 và D3 là bắt buộc, không cắt khi thiếu giờ.
7. **Khi EVIDENCE.md đổi**, chạy lại build: số trên slide, kịch bản và báo cáo tự đổi theo. Chỉ phải sửa tay những câu chữ nói về trạng thái cụ thể (ví dụ danh sách ba cơ chế PARTIAL ở slide 20).
8. **Chỉ dữ liệu giả lập và ứng dụng của nhóm** khi demo (đề cương P80, R6).

## 4. Đường đi của một con số

```
mã nguồn @ main 6da6f4d ──► kiểm thử + log (security/evidence/) ──► security/EVIDENCE.md (SEC-01..SEC-83, trạng thái)
nhánh làm cứng gộp ──► test-runs/after-merge/ ─────────────────► EVIDENCE.md §Addendum (SEC-84..SEC-99)
                                                                          │
security/phan-tich-du-lieu-ma-hoa.md (kiểm kê dữ liệu, Luật 91 và NĐ 356, nơi lưu, mã hoá)
                                                                          │
                                                                          ▼
              BAO-CAO-TIEN-DO.md · SLIDES.md · KICH-BAN.md · PLAYBOOK.md  ──build.py──►  out/*.docx, out/*.pptx, out/PLAYBOOK.md (+ out/pdf/)
```

build.py kiểm tra mỗi lần chạy: tiêu đề và mốc thời gian trong KICH-BAN.md khớp SLIDES.md; mọi SEC-nn được trích có trong EVIDENCE.md; mọi slide có dòng Nguồn; không có địa chỉ e-mail; Nghị định 13 chỉ xuất hiện trên dòng nói rõ nó đã hết hiệu lực.

## 5. Thứ tự trình bày

Năm phần: A Mở đầu, B Dữ liệu và lưu trữ, C Tính năng bảo mật (nhóm theo OWASP MASVS), D Bằng chứng và tiến độ, E Kết thúc. Bảng dưới do build.py sinh từ SLIDES.md.

<!-- TIMING:START -->
<!-- generated by build.py from SLIDES.md; edit SLIDES.md, not this table -->

| Slide | Phần | Tiêu đề | Thời lượng | Mốc |
|---|---|---|---|---|
| 1 |  | Bảo mật ứng dụng di động ShelfTap | 20 giây | 0:00–0:20 |
| 2 | A · Mở đầu | Nội dung và tiến độ tổng quát | 40 giây | 0:20–1:00 |
| 3 | A · Mở đầu | Phạm vi và cách kiểm chứng | 40 giây | 1:00–1:40 |
| 4 | B · Dữ liệu và lưu trữ | ShelfTap: ai giữ dữ liệu nào | 50 giây | 1:40–2:30 |
| 5 | B · Dữ liệu và lưu trữ | Các loại dữ liệu trong đề tài | 50 giây | 2:30–3:20 |
| 6 | B · Dữ liệu và lưu trữ | Phân loại theo Luật 91/2025/QH15 và NĐ 356/2025/NĐ-CP | 50 giây | 3:20–4:10 |
| 7 | B · Dữ liệu và lưu trữ | Nơi lưu trữ: chọn gì, loại gì | 60 giây | 4:10–5:10 |
| 8 | B · Dữ liệu và lưu trữ | Mã hoá theo từng loại dữ liệu | 60 giây | 5:10–6:10 |
| 9 | B · Dữ liệu và lưu trữ | Mã hoá cột CCCD, ngày sinh, số điện thoại: so sánh phương án | 45 giây | 6:10–6:55 |
| 10 | B · Dữ liệu và lưu trữ | Mối đe doạ chính và biện pháp tương ứng | 50 giây | 6:55–7:45 |
| 11 | C · Tính năng bảo mật | Danh sách tính năng bảo mật theo nhóm MASVS | 50 giây | 7:45–8:35 |
| 12 | C · Tính năng bảo mật · MASVS-AUTH | Xác thực và phiên đăng nhập (MASVS-AUTH) | 75 giây | 8:35–9:50 |
| 13 | C · Tính năng bảo mật · MASVS-STORAGE, CRYPTO | Lưu trữ và mật mã trên thiết bị (MASVS-STORAGE, CRYPTO) | 60 giây | 9:50–10:50 |
| 14 | C · Tính năng bảo mật · MASVS-NETWORK | Giao tiếp mạng (MASVS-NETWORK) | 50 giây | 10:50–11:40 |
| 15 | C · Tính năng bảo mật · MASVS-AUTH, CRYPTO, PLATFORM | Thẻ thư viện và NFC | 55 giây | 11:40–12:35 |
| 16 | C · Tính năng bảo mật · MASVS-AUTH, CODE | Server quyết định: phân quyền, nghiệp vụ, ví | 60 giây | 12:35–13:35 |
| 17 | C · Tính năng bảo mật · MASVS-PLATFORM, RESILIENCE, PRIVACY | Nền tảng, chống can thiệp và quyền riêng tư | 55 giây | 13:35–14:30 |
| 18 | D · Bằng chứng và tiến độ | Kiểm chứng: kiểm thử đã chạy | 60 giây | 14:30–15:30 |
| 19 | D · Bằng chứng và tiến độ | Demo | 120 giây | 15:30–17:30 |
| 20 | D · Bằng chứng và tiến độ | Đã xong, chưa xong | 60 giây | 17:30–18:30 |
| 21 | D · Bằng chứng và tiến độ | Phát hiện từ đợt kiểm tra | 55 giây | 18:30–19:25 |
| 22 | D · Bằng chứng và tiến độ | Kế hoạch tiếp theo | 55 giây | 19:25–20:20 |
| 23 | E · Kết thúc | Kết luận | 30 giây | 20:20–20:50 |
| **23** | | **Tổng phần chính** | **20:50** | |

Slide dự phòng (không tính giờ): D1 Thành phần và trạng thái, D2 Căn cứ pháp lý và chuẩn, D3 Hạn chế đã biết, D4 Lệnh chạy kiểm thử, D5 Đối chiếu yêu cầu của đề cương.
<!-- TIMING:END -->

**Phân công** (tên là chỗ trống của nhóm; mỗi người nói khoảng một phần tư thời lượng).

| Người nói | Slide | Mốc | Chuyển lượt |
|---|---|---|---|
| Người 1: {{NHÓM: tên}} | 1 đến 6 (mở đầu, loại dữ liệu, phân loại pháp lý) | 0:00–4:10 | "Phần tiếp theo là nơi lưu trữ và mã hoá" |
| Người 2: {{NHÓM: tên}} | 7 đến 11 (nơi lưu, mã hoá, mối đe doạ, ma trận MASVS) | 4:10–8:35 | "Bạn X sẽ đi qua từng nhóm tính năng" |
| Người 3: {{NHÓM: tên}} | 12 đến 17 (AUTH, STORAGE, NETWORK, thẻ, server, nền tảng) | 8:35–14:30 | "Bạn Y sẽ nói về bằng chứng và chạy demo" |
| Người 4: {{NHÓM: tên}} | 18 đến 23 (kiểm thử, demo, đã xong chưa xong, kế hoạch, kết luận) | 14:30–20:50 | mời đặt câu hỏi |

Người 4 gõ lệnh demo (slide 19). Người 1 giữ máy dự phòng đã mở sẵn `demo-log/` và `EVIDENCE.md`. Mỗi người tự trả lời câu hỏi thuộc phần mình; câu hỏi chéo thì chuyển cho người nói phần đó theo bảng slide trong câu trả lời ở KICH-BAN.md.

**Nếu phải rút gọn.** Đọc gọn các slide 6, 9, 10, 14 và 17 (mỗi slide nói khoảng 25 đến 30 giây thay vì 45 đến 50 giây): tiết kiệm khoảng 1:40, còn khoảng 18 phút. Không được rút gọn slide 3 (trạng thái nghĩa là gì), 18, 20 và 21 (phần chưa làm). Nếu chỉ còn mười phút: nói slide 1, 2, 3, 4, 8, 12, 18, 19 (chạy bước 1 và bước 3), 20, 22, 23.

## 6. Demo

Mục tiêu: mỗi bước chạy một kiểm thử tự động thật, chứng minh một cơ chế VERIFIED, rồi mở đúng dòng SEC trong `security/EVIDENCE.md` để thấy trạng thái. Đề cương nhóm khuyên quay video trước (README.md R5); gói này chưa có video, dự phòng là kết quả đã chạy trong `demo-log/`. Chỉ dùng dữ liệu giả lập: thẻ mô phỏng (jCardSim), cơ sở dữ liệu thử trong Docker, ứng dụng của nhóm.

**Chuẩn bị (làm trước buổi trình bày, một lần, trên máy trình bày).** Máy cần JDK 21, Docker daemon đang chạy, và Android SDK cho bước 2 (root build không cần SDK, `android/` cần). Chạy cả ba lệnh một lượt để Gradle tải sẵn phụ thuộc; sau đó mỗi lệnh chạy nhanh. Đặt cửa sổ terminal ở thư mục gốc kho mã. Kiểm tra nhanh:

```
java -version                 # JDK 21
docker info > /dev/null && echo docker ok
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

### Bước 3. Server: năm lần sai thì khoá tài khoản (SEC-04 · [[ST SEC-04]])

Thư mục: gốc kho mã. Cần Docker (Testcontainers khởi động PostgreSQL). Thời gian: khoảng 10 giây (log: 10,2 giây). Trong lúc chờ, nói về hạn chế của cơ chế này (khoá theo tên đăng nhập, slide 12).

```
./gradlew :server:test --rerun --tests 'shelftap.server.AuthTest.fiveFailuresLockTheAccountForTheWindow' --console=plain && grep -h -E '<testsuite |<testcase ' server/build/test-results/test/TEST-shelftap.server.AuthTest.xml | sed -E 's/ (timestamp|hostname|time)="[^"]*"//g'
```

Kết quả mong đợi (cuối đầu ra):

```
BUILD SUCCESSFUL in 10s
<testsuite name="shelftap.server.AuthTest" tests="1" skipped="0" failures="0" errors="0">
  <testcase name="fiveFailuresLockTheAccountForTheWindow()" classname="shelftap.server.AuthTest"/>
```

Đầu ra còn có vài dòng nhật ký INFO của Spring/Hikari lúc tắt; không phải lỗi. Lỗi đã gặp ở lần chạy thử đầu tiên trên ổ NTFS: `java.io.IOException: Unable to delete directory '.../server/build/test-results/test/binary'` (Gradle không xoá được thư mục kết quả cũ vì ổ đang khoá tệp). Cách xử lý: **chạy lại đúng lệnh đó**; lần chạy lại thành công (`BUILD SUCCESSFUL in 10s`). Nên chạy thử một lần trước buổi trình bày để lần chạy trước mặt giảng viên là lần chạy lại. Mở dòng SEC: `grep -n -A12 '^### SEC-04' security/EVIDENCE.md`.

Dự phòng: `cat security/presentation/demo-log/demo3-server-lockout.txt` (thoát 0, 1 ca).

### Nếu demo hỏng

| Tình huống | Làm |
|---|---|
| bước 3 báo `java.io.IOException: Unable to delete directory '.../server/build/test-results/test/binary'` | chạy lại đúng lệnh một lần (lỗi khoá tệp trên ổ NTFS, lần chạy lại qua); nếu lỗi lặp lại thì dùng dòng tiếp theo |
| một lệnh lỗi hoặc treo quá 30 giây | Ctrl+C, nói "lệnh này cần môi trường đầy đủ", mở tệp `demo-log/` tương ứng: có lệnh, đầu ra, mã thoát và ngày chạy |
| Docker không chạy (bước 3) | bỏ lệnh trực tiếp, mở `demo-log/demo3-server-lockout.txt` |
| cả ba lệnh hỏng | mở `security/evidence/test-runs/{card,server,desktop,android}.txt`: dòng đầu có `total N pass N fail N error N skip N`, phía dưới là từng ca; nói đây là kết quả chạy ngày 08/12/2026 ở main @ 6da6f4d; bản chạy sau khi gộp nằm ở `test-runs/after-merge/` |
| máy không mở được terminal | dùng slide 18 (bảng kiểm thử) và D4 (lệnh chạy) |

Không bao giờ nói kết quả dự phòng là kết quả chạy trực tiếp: nói "đây là kết quả đã chạy trước, ghi ngày giờ ở đầu tệp".

## 7. Hỏi đáp

Danh sách đầy đủ câu hỏi dự kiến và câu trả lời có nguồn nằm ở `KICH-BAN.md` §Câu hỏi dự kiến. Chín câu hay gặp nhất, để nhớ nhanh:

| Câu hỏi | Trả lời ngắn | Slide, nguồn |
|---|---|---|
| Chưa quét MobSF, JADX sao? | chưa làm, là việc số 4; sẽ quét rồi xác minh từng phát hiện, không dựa riêng vào cảnh báo | 22, D5; R4, R8 |
| VERIFIED có nghĩa là an toàn? | không: chỉ là có mã và kiểm thử tự động xanh cho một hành vi cụ thể | 3, 23; Bảng 16 |
| CCCD lưu rõ sao không mã hoá? | đúng, SEC-79 PLANNED; đề xuất AES-256-GCM và blind index HMAC | 9, 22; phan-tich §5.2 |
| Vì sao tiền không nằm trên thẻ? | thẻ có thể bị khôi phục trạng thái cũ; server là nguồn chân lý | 7, 16; SPEC.md §8 |
| PIN sáu số có dò được không? | thẻ khoá sau ba lần sai; nhưng dump chip thì dò được ngoại tuyến (SEC-48) | 15, D3 |
| Máy root thì sao? | chỉ cảnh báo; server quyết định | 17, D3; SEC-67 |
| Sao slide nhắc Nghị định 13? | mã từng trích (F-1), đã hết hiệu lực; đã thay bằng Luật 91 và NĐ 356 (SEC-83) | 6, 21; NĐ 356 Điều 42 |
| Số trên slide lấy ở đâu? | build.py đếm từ EVIDENCE.md và test-runs | D1, D4; README.md |
| Đăng xuất rồi token còn dùng được không? | không, từ khi gộp nhánh làm cứng: phiên bị thu hồi thì token bị từ chối ngay (SEC-84) | 12, 21 |

Nguyên tắc trả lời:

- Trả lời bằng mã SEC-nn và trạng thái của nó; mở D1 nếu cần bảng đầy đủ.
- Câu hỏi về điều chưa làm: nói thẳng là chưa làm, trỏ tới slide 20 và 22.
- Câu hỏi ngoài phạm vi (pentest, xác nhận pháp lý, backend production): nói rõ đó là giới hạn của đợt này, đúng như đề cương xếp loại (README.md R10).
- Không biết thì nói không biết và ghi lại câu hỏi; không đoán.

## 8. Checklist

**Khi EVIDENCE.md hoặc phân tích dữ liệu đổi**
- [ ] `security/EVIDENCE.md` và `security/phan-tich-du-lieu-ma-hoa.md` đã được alpha xác nhận.
- [ ] `build.py --strict --pdf` thoát 0; chỉ còn chỗ trống NHÓM.
- [ ] Đọc lại các câu nói về trạng thái cụ thể (slide 20, 21, 22, D3 và các câu tương ứng trong KICH-BAN.md, BAO-CAO-TIEN-DO.md).
- [ ] Chạy lại ba lệnh demo, ghi đè `demo-log/` nếu kết quả đổi.

**Trước buổi trình bày**
- [ ] Nhóm đã điền chỗ trống NHÓM: bìa (thành viên, lớp, giảng viên, ngày), slide 22 (ngày từng việc), bảng phân công mục 5.
- [ ] Bấm giờ một lượt đầy đủ, gồm demo: phần chính 20:50.
- [ ] Chạy thử ba lệnh demo trên máy trình bày, Docker đang chạy.
- [ ] Mở sẵn `security/EVIDENCE.md` (dòng SEC-44, SEC-53, SEC-04) và `demo-log/`.
- [ ] Mang bản PDF của slide (`out/pdf/Slide-BaoMat.pdf`) phòng khi máy chiếu không mở được pptx; slide chạy được khi không có mạng.
- [ ] Mỗi người đọc lại phần Lưu ý của slide mình nói trong KICH-BAN.md.

**Trong buổi trình bày**
- [ ] Nói trạng thái đúng tên; không nói "an toàn tuyệt đối".
- [ ] Nói rõ khi chuyển sang kết quả dự phòng.
- [ ] Ghi lại câu hỏi giảng viên đã hỏi.

**Sau buổi trình bày**
- [ ] Thêm câu hỏi mới vào KICH-BAN.md §Câu hỏi dự kiến cho lần sau.
