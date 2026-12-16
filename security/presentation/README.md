# Bộ thuyết trình bảo mật ShelfTap: báo cáo tiến độ

Ngày 08/12/2026, cập nhật 15/12/2026 · Chủ đề: bảo mật ứng dụng di động · Mốc mã nguồn: `main` @ `6da6f4d` (đợt kiểm tra), `ed509eb8` (sau khi gộp nhánh làm cứng) và bản triển khai lên máy chủ demo (15/12/2026, `EVIDENCE.md` §Addendum 2)

Thư mục này chứa nguồn Markdown và công cụ sinh ra ba sản phẩm cho buổi báo cáo tiến độ môn bảo mật ứng dụng di động: báo cáo viết (.docx), slide (.pptx) và kịch bản lời nói (.docx). Mọi con số lấy từ `security/EVIDENCE.md` (cơ chế SEC-nn, trạng thái, kiểm thử) và `security/phan-tich-du-lieu-ma-hoa.md` (dữ liệu, phân loại pháp lý, nơi lưu trữ, mã hoá); bảng mối đe doạ đầy đủ ở `security/threat-model.md`. Gói này không có mã nguồn ứng dụng, không sửa tệp nào ngoài `security/presentation/`.

## Sản phẩm

| Nguồn (chỉ sửa ở đây) | Sinh ra (không sửa tay) | Dùng để |
|---|---|---|
| `BAO-CAO-TIEN-DO.md` | `out/BaoCao-TienDo-BaoMat.docx` | báo cáo tiến độ nộp cho giảng viên |
| `SLIDES.md` | `out/Slide-BaoMat.pptx` | slide; ghi chú người trình bày lấy từ `KICH-BAN.md` |
| `KICH-BAN.md` | `out/KichBan-ThuyetTrinh-BaoMat.docx` | lời nói từng slide, hỏi đáp |
| `PLAYBOOK.md` | `out/PLAYBOOK.md` (bản đã thay số đếm) | thứ tự trình bày, demo từng lệnh, hỏi đáp, checklist; đọc bản trong `out/` khi trình bày |
| `co-che.tsv` | dữ liệu cho build.py | tên tiếng Việt, thành phần và nhóm MASVS của từng SEC-nn |
| `co-che-chi-tiet.tsv` | dữ liệu cho build.py | cách hoạt động và lý do chọn (tiếng Việt) của từng SEC-nn, lấy từ EVIDENCE.md; bảng Chương 4 của báo cáo |
| `diagrams.py` | `out/img/*.png` | sơ đồ luồng dữ liệu, khoá trên thẻ, vòng đời token, biểu đồ tiến độ |
| `demo-log/*.txt` | | kết quả các lệnh demo đã chạy thật, dùng làm phương án dự phòng |
| `demo-khoa-tai-khoan.sh` | | demo bước 3: sáu lần đăng nhập sai vào máy chủ demo bằng một email bịa |
| `anh/` | | ảnh chụp máy chủ demo cho slide 2 |
| `build.py` | `out/*.docx`, `out/*.pptx`, `out/pdf/` | công cụ sinh và kiểm tra |

## Cách build

```
python3 security/presentation/build.py                 # sinh docx, pptx, sơ đồ vào out/
python3 security/presentation/build.py --strict --pdf  # bản cuối: chỉ được còn chỗ trống NHÓM; chuyển PDF bằng LibreOffice
python3 security/presentation/build.py --check         # bảng thời lượng có khớp SLIDES.md không
python3 security/presentation/build.py outline         # in đề cương nhóm kèm số đoạn Pnn để soát trích dẫn
```

Cần `python-docx`, `python-pptx`, `markdown-it-py`, `Pillow` và LibreOffice (`soffice`). `build.py` tính mọi số đếm từ `EVIDENCE.md`, `co-che.tsv` và các log trong `security/evidence/test-runs/` qua macro hai ngoặc vuông (`N` đếm cơ chế, `T` đếm ca kiểm thử, `PT` đếm mục dữ liệu, `ST` trạng thái, `TABLE` bảng). `N batch=audit` đếm SEC-01 đến SEC-83 của đợt kiểm tra, `N batch=merge` đếm các dòng phụ lục do nhánh làm cứng thêm, `N batch=deploy` đếm SEC-100 đến SEC-104 của lần triển khai; `T run=merge …` đọc log trong `test-runs/after-merge/`, không ghi `run` là lần chạy của đợt kiểm tra; trong nguồn Markdown không gõ tay số đếm. Mỗi lần chạy kiểm tra: mọi SEC-nn được trích có trong EVIDENCE.md; trạng thái viết cạnh mã (ví dụ `SEC-04 · VERIFIED`) khớp EVIDENCE.md; mỗi slide có dòng `Nguồn:`; không có địa chỉ e-mail; không dòng nào trích Nghị định 13/2023 mà không nói nghị định đó đã hết hiệu lực.

## Yêu cầu của giảng viên

Nguồn: `optimization/study/De_cuong_AI_Coding_UI_UX_Hieu_nang_Bao_mat_ban_mo_rong.docx` (đề cương nhóm do giảng viên duyệt). `build.py outline` in từng đoạn kèm số Pnn dùng ở cột nguồn. Phần bảo mật của đề cương là mục VI.2 (P115–P117), mục VII (P125–P127), mục VIII (P128–P133) và mục 6–7 của phần mở rộng (P166–P171). Đề cương viết cho chủ đề rộng hơn (AI Coding); bảng dưới chỉ lấy các yêu cầu áp dụng cho báo cáo tiến độ bảo mật.

| # | Yêu cầu | Nguồn trong đề cương | Gói này đáp ứng ở đâu | Trạng thái |
|---|---|---|---|---|
| R1 | Trình bày có bảng số liệu, ảnh công cụ và video demo | P48 | bảng ở slide 3, 18, 20; demo ở slide 21 (gồm một lần tấn công máy chủ demo thật), `demo-log/` | một phần: chưa có video, có log lệnh đã chạy |
| R2 | Không điền số liệu dự kiến như thể là kết quả đo | P114 | mọi số lấy từ `EVIDENCE.md` và log chạy thật | đáp ứng |
| R3 | Đánh giá bảo mật theo năm tiêu chí: bảo vệ token, quản lý bí mật, HTTPS/TLS, kiểm tra đầu vào, quản lý phiên | Bảng 7 (sau P115) | BAO-CAO §6.4 và slide 11–13, 15 | đáp ứng; bảng trước/sau của đề cương không áp dụng vì báo cáo này không so hai phiên bản |
| R4 | Không dựa riêng vào số cảnh báo của MobSF; xác minh từng phát hiện, loại bỏ false positive | P117, P185 | chưa có kết quả MobSF trong đợt kiểm tra; ghi là việc cần làm ở slide 24 | chưa làm |
| R5 | Quay trước video thao tác và chụp sẵn kết quả công cụ để tránh mất thời gian khi trình diễn | P127 | `PLAYBOOK.md` §6 (phương án dự phòng), `demo-log/` | một phần: nhóm quay video trước buổi trình bày |
| R6 | Chỉ dùng dữ liệu giả lập và ứng dụng do nhóm tự tạo | P80, P171 | dữ liệu demo là dữ liệu kiểm thử của dự án; không thao tác trên hệ thống khác | đáp ứng |
| R7 | Dùng OWASP MASVS (tám nhóm) làm cấu trúc chính; MASTG để kiểm thử, MASWE để đối chiếu điểm yếu | P167 | slide 10–18: bảy kẻ tấn công, mỗi kẻ là một hoặc vài nhóm MASVS; `co-che.tsv` gán nhóm | đáp ứng một phần: chưa đối chiếu MASTG test case và MASWE từng cơ chế |
| R8 | Không để AI vừa sửa mã vừa tự kết luận là an toàn; cần công cụ độc lập và kiểm tra thủ công; không tuyên bố bảo mật tuyệt đối | P132, P133; Bảng 16 | kết luận trạng thái chỉ dựa trên kiểm thử đã chạy; `PLAYBOOK.md` §3 | đáp ứng một phần: chưa có công cụ độc lập (MobSF, JADX), xem R4 |
| R9 | Lưu lịch sử prompt AI và thay đổi mã nguồn để tái hiện | P131 | không thuộc `security/`; gói này không chứa lịch sử prompt | ngoài phạm vi gói này |
| R10 | Nói rõ phần AI và đánh giá tự động không bảo đảm: threat model đầy đủ, tuân thủ pháp lý, pentest, xác nhận phía backend | Bảng 16 (các hàng cuối), P171 | slide 19, 22, 23 và D3; dòng khe hở ở mỗi slide kẻ tấn công; hỏi đáp trong KICH-BAN.md | đáp ứng |
| R11 | Ghi môi trường chạy và dùng cùng điều kiện để tái lập | P129, P130 | slide 20, D4: commit, JDK 21, Gradle 9.4.1, lệnh và log | đáp ứng một phần: mỗi bộ kiểm thử chạy một lần, không lặp lấy trung vị |
| R12 | Sản phẩm cuối: báo cáo, mã nguồn, dữ liệu đo, kết quả kiểm thử bảo mật, lịch sử prompt, slide, video | P139 | báo cáo, slide, kịch bản, log kiểm thử trong `security/evidence/` | một phần: thiếu video và lịch sử prompt |

## Quy ước chỗ trống

Chỗ trống là `{{NHÓM: nội dung cần điền}}`. Chỉ cho phép loại này, vì nhóm chưa biết tên thành viên, lớp, giảng viên và ngày trình bày. Mọi chỗ khác đã điền; `build.py --strict` báo lỗi nếu còn `{{…}}` không bắt đầu bằng `NHÓM`. Trong pptx và docx chỗ trống tô nổi bật để dễ thấy. Không đưa e-mail hay thông tin cá nhân vào gói.

## Định dạng kế thừa

Đo từ hai tệp tiền lệ và dùng trong `build.py`:

| | `TieuLuan-ToiUu-Android.docx` (báo cáo) | `Script-ThuyetTrinh.docx` (kịch bản) |
|---|---|---|
| Khổ giấy, lề trái/phải/trên/dưới | A4, 3,0 / 2,0 / 2,0 / 2,0 cm | A4, 2,5 / 2,0 / 2,0 / 2,0 cm |
| Phông và cỡ chữ | Times New Roman 13 | Times New Roman 13 |
| Giãn dòng | 1,3 | 1,25 |
| Tiêu đề 1 và 2 | 16 và 14 đậm, đen (tiêu đề 1 căn giữa) | 16 và 14 đậm, xanh 1E46D1 |

Slide: 16:9, thanh màu xanh 1E46D1 bên trái, tiêu đề 30 pt, dòng `Nguồn:` nhỏ ở chân. Cách tổ chức (một nguồn Markdown cho mỗi sản phẩm, mọi con số có hồ sơ, giới hạn nói một lần và nói thẳng) theo `optimization/study/PLAYBOOK.md`.

## Ngân sách thời gian

Tiền lệ: `optimization/archive/presentation-script.md` có 2.342 từ lời nói cho 19 phút 30 giây (dòng 19), tức khoảng 120 từ mỗi phút; `build.py` dùng 120 từ/phút và cảnh báo khi lời nói của một slide dài hơn thời lượng quá 15%. Đề cương gợi ý phần trình diễn khoảng 10 phút (P125); báo cáo tiến độ này dài hơn vì phải đủ các phần giảng viên yêu cầu (dữ liệu, tính năng, bằng chứng, đã làm và chưa làm, kế hoạch). Bảng thời lượng nằm trong `KICH-BAN.md` và `PLAYBOOK.md`, do `build.py` sinh từ `SLIDES.md`.

## Từ vựng

| Từ | Nghĩa trong gói này |
|---|---|
| VERIFIED | có mã nguồn (path:line) và kiểm thử tự động chạy xanh trong đợt kiểm tra |
| IMPLEMENTED | có mã nguồn, chưa có kiểm thử tự động; EVIDENCE.md ghi cách chứng minh thủ công |
| PARTIAL | đã làm một phần, ghi phần thiếu |
| PLANNED | có trong đặc tả hoặc tài liệu, chưa có mã |
| KNOWN LIMIT | đã làm, còn hạn chế đã ghi nhận |
| SEC-nn | mã cơ chế bảo mật, định nghĩa duy nhất trong `security/EVIDENCE.md` |
| MASVS | OWASP Mobile Application Security Verification Standard v2, https://mas.owasp.org/MASVS/ |
| ASVS | OWASP Application Security Verification Standard 4.0.3, dùng cho phần server |
| C7, C4 | lệnh trong `smart-card/card-spec.md`: C7 là thách thức-đáp ứng để xác thực thẻ bằng khoá RSA, C4 là xác thực quản trị bằng khoá K_admin |
| IDOR | truy cập đối tượng của người khác bằng cách đổi mã định danh |

Nhóm MASVS trên slide là cách nhóm của nhóm thuyết trình theo mục đích của từng cơ chế (cột cuối của `co-che.tsv`), dựa trên định nghĩa tám nhóm của MASVS. Chỉ các mã kiểm soát MASVS ghi trong từng mục của `EVIDENCE.md` mới là trích dẫn chuẩn cho cơ chế đó. MASVS viết cho ứng dụng di động; với server, thẻ và desktop EVIDENCE.md trích ASVS 4.0.3 và tài liệu của dự án.

## Giới hạn của gói

- Chưa có video demo và chưa có công cụ quét độc lập (MobSF, JADX): đề cương yêu cầu (R4, R5, R8).
- Tên thành viên, lớp, giảng viên, ngày: để trống có chủ đích (`{{NHÓM}}`).
- Căn cứ pháp lý đọc từ văn bản trên vbpl.vn do orchestrator lưu; ánh xạ điều khoản vào cơ chế là cách đọc của nhóm, chưa có ý kiến pháp lý (xem `EVIDENCE.md` finding F-1).
- Gói được sinh ở `main` @ `6da6f4d`, rồi cập nhật cho bản gộp nhánh làm cứng (`ed509eb8`, SEC-84 đến SEC-99) và cho lần triển khai lên máy chủ demo (15/12/2026, SEC-100 đến SEC-104). Ngày 15/12/2026 bài nói được viết lại theo mạch "bảy kẻ tấn công" (25 slide chính, cùng 20:50). SEC-01 đến SEC-83 không được kiểm tra lại ở bản gộp. Khi EVIDENCE.md đổi, chạy lại `build.py`; số đếm và bảng tự cập nhật, câu văn thì phải đọc lại.
- Từ lần cập nhật 15/12/2026, PDF trong `out/pdf/` được xuất bằng `build.py --pdf` (LibreOffice).
- Sau khi sửa `security/EVIDENCE.md` (thêm hay bỏ một SEC-nn), phải thêm dòng tương ứng vào `co-che.tsv` và `co-che-chi-tiet.tsv`, rồi chạy `build.py --check`; build dừng nếu hai bên lệch.
