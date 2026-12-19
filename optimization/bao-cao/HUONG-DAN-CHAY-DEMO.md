# Hướng dẫn chạy script demo `demo-shelftap.ps1`

Script ở thư mục gốc repo. Script dùng để demo trước giảng viên và đo lại các số trong Chương 3 của báo cáo
(`BaoCao-ToiUu-GiaoDien-BoNho-BaoMat.docx` trong thư mục này). Slide thuyết trình là `SlideThuyetTrinh-ToiUu.pptx`.

Script **chỉ cài app lên emulator** (`emulator-*`), không bao giờ cài lên điện thoại thật.

## 1. Cần có trên máy

| Thành phần | Dùng cho |
|---|---|
| Windows, **PowerShell 7** (`pwsh`). Có thể mở bằng Windows PowerShell 5.1: script tự chuyển sang `pwsh` | Chạy script |
| JDK 21, Git | Build server, chạy test |
| Android SDK (`ANDROID_HOME`, hoặc mặc định `%LOCALAPPDATA%\Android\Sdk`) với emulator và một AVD | Phần giao diện, các phép đo Android |
| Docker Desktop | PostgreSQL cho server dev và cho các test server (Testcontainers) |
| `server/.env` (chép từ `server/.env.example`, điền đủ) | Server dev |
| `curl.exe`, Python 3 | Mục ETag và so sánh FTS4 trên laptop |

Báo cáo đo trên AVD `lowend36`: Android 16, 2 GB RAM, máy cấu hình thấp.

## 2. Cấu hình riêng của máy: `demo.env`

```powershell
Copy-Item demo.env.example demo.env
```

Mở `demo.env` và điền các dòng sau. File này không được commit.

| Biến | Ý nghĩa | Để trống thì |
|---|---|---|
| `SHELFTAP_DEMO_API_BASE` | Địa chỉ server demo có danh mục thật, dùng cho mục ETAG | Mục ETAG ghi "BỎ QUA" |
| `SHELFTAP_DEMO_APK_DIR` | Thư mục chứa `demo-stream.apk` (app bản demo, đã bỏ `FLAG_SECURE`) | Không cài được app demo ở phần giao diện |
| `SHELFTAP_DEMO_AVD` | AVD cho phần demo giao diện | Dùng `shelftap-demo-a` |
| `SHELFTAP_DEMO_CH3_AVD` | AVD cho các phép đo Chương 3 | Dùng `lowend36` |
| `SHELFTAP_DEMO_OUT_DIR` | Nơi lưu kết quả đo | `optimization\report\do-lai-ch3` |

Biến môi trường cùng tên sẽ được ưu tiên hơn giá trị trong file.

## 3. Chạy nhanh

```powershell
.\demo-shelftap.ps1                # mở menu, chọn số
.\demo-shelftap.ps1 -Part status   # kiểm tra Docker, emulator, APK, server
.\demo-shelftap.ps1 -Help          # mọi tham số
```

**Chạy tất cả bằng một lệnh** (khoảng 35–40 phút). Script tự bật Docker, emulator và server, đo hết Chương 3 theo thứ tự, rồi mở bảng tổng hợp:

```powershell
.\demo-shelftap.ps1 -Part ch3all -Before -LiveLog
```

Trong menu, lệnh này là mục `[9]`. `-LiveLog` in từng dòng của Gradle và adb ngay khi có. `-Before` đo thêm bản "trước khi sửa" cho A2 và TRIGRAM.

## 4. Các phần demo (`-Part`)

| Phần | Làm gì |
|---|---|
| `ui` | Mở trang so sánh, bật server dev, cài app demo và chạy các kịch bản giao diện trên emulator |
| `security` | Chạy các nhóm test bảo mật của server |
| `race` | Mượn và trả cùng lúc: bỏ khóa bản ghi thì test lỗi, có khóa thì đạt (mục 3.7.2) |
| `bench` | Đo chi phí của các bộ lọc bảo mật (mục 3.7.3) |
| `ch3` | Đo lại từng mục của Chương 3, xem mục 5 |
| `ch3all` | Đo hết Chương 3 bằng một lệnh |
| `resize` | Đổi cỡ màn hình emulator (gập, mở, ba màn...) để thử tay |
| `install-stream` | Cài app demo (bỏ `FLAG_SECURE`) lên emulator |
| `restore` | Sau khi đo: bật lại server dev và cài lại app demo |
| `fallback-all` | Mở video quay sẵn, dùng khi không có Docker hoặc emulator |

## 5. Đo lại Chương 3 (`-Part ch3 -Measure <mã>`)

```powershell
.\demo-shelftap.ps1 -Part ch3 -Measure list            # xem danh sách
.\demo-shelftap.ps1 -Part ch3 -Measure ETAG,FTS,UNIT    # chạy vài mục
.\demo-shelftap.ps1 -Part ch3 -Measure A2,TRIGRAM -Before
```

| Mã | Mục báo cáo | Cần | Đo gì |
|---|---|---|---|
| `A2` | 3.3.1 | emulator | Số lần vẽ lại của hiệu ứng `riseIn` (21 → 1) |
| `B1D2` | 3.4.2, 3.6.3 | emulator | Bộ nhớ khi giải mã ảnh bìa; số truy vấn khi gõ tìm kiếm (debounce) |
| `PSS` | 3.4.1 | emulator + server | RAM sau 200 lần vuốt danh mục |
| `APK` | 3.5 | laptop (~10 phút) | Kích thước APK khi bật và tắt R8 |
| `STARTUP` | 3.5, Bảng 3.6 | emulator (~20 phút) | Thời gian khởi động, có và không có Baseline Profile |
| `FTS` | 3.6.1 | laptop + emulator | Tìm kiếm offline FTS4 so với LIKE trên 100.000 sách |
| `TRIGRAM` | 3.6.2 | Docker | Tìm kiếm trên server trước và sau chỉ mục trigram |
| `ETAG` | 3.6.4 | mạng | Số byte khi không nén, khi nén gzip và khi trả 304 |
| `SECURITY` | 3.7.1, Bảng 3.10 | Docker | 101 ca test bảo mật |
| `RACE` | 3.7.2 | Docker | Race test mượn và trả đồng thời |
| `COST` | 3.7.3 | Docker | Chi phí kiểm tra phiên và khóa bản ghi |
| `SCROLL` | 3.8.2, Bảng 3.14 | emulator + server | Tỷ lệ khung trễ khi cuộn danh mục |
| `UNIT` | 3.3.3, 3.4.3 | laptop | Unit test giao diện và bộ nhớ |
| `GHI` | 3.3, 3.4.1 | không | In lại số đã đo trên điện thoại thật |

Cách script đo:

- Code đo lấy từ commit `62c49874`, commit báo cáo đã dùng (đổi bằng `-Ref`). Script dựng code này trong một worktree tạm, nên thư mục làm việc không bị sửa.
- Server của commit đó chạy trên một database riêng là `shelftap_ch3`, được thêm sách tổng hợp cho đủ 100.000 đầu sách.
- Kết quả từng lần chạy nằm trong `SHELFTAP_DEMO_OUT_DIR\<thời gian>\`, gồm `tong-hop.csv`, `tong-hop.html` và `log-day-du.txt`. Mỗi dòng được chấm KHỚP, CÙNG XU HƯỚNG, ĐẠT MỤC TIÊU, XEM LẠI hoặc XEM SỐ.

## 6. Lưu ý khi chia sẻ màn hình

- Mặc định, **mọi bản app script cài lên emulator đều đã bỏ `FLAG_SECURE`**, nên Teams không bị đen. Việc sửa chỉ làm trong worktree tạm; bản phát hành vẫn giữ cờ. Muốn đo đúng bản phát hành thì thêm `-KeepSecureFlag`.
- `FLAG_SECURE` chỉ chặn chụp và ghi màn hình, không làm đổi số đo hiệu năng.
- Bàn phím ảo của emulator được tắt trong lúc đo. Riêng D2 vẫn hiện khoảng 18 giây, vì test bấm vào ô tìm kiếm.

## 7. Lỗi hay gặp

| Hiện tượng | Cách xử lý |
|---|---|
| App báo "Can't reach the server" sau khi đo | `.\demo-shelftap.ps1 -Part restore` để bật lại server dev và cài lại app demo. Từ nay script tự làm việc này khi đo xong |
| Lỗi cú pháp lạ khi chạy bằng Windows PowerShell 5.1 | Cài PowerShell 7 (`winget install Microsoft.PowerShell`); script sẽ tự chuyển sang |
| "Docker Desktop chua chay" | Bật Docker Desktop. `ch3all` tự bật và chờ tối đa 3 phút |
| "Chua co emulator-* dang chay" | Mở AVD trong Android Studio, hoặc chạy `ch3all` để script tự mở `SHELFTAP_DEMO_CH3_AVD` |
| Số trên emulator khác số trên điện thoại | Bình thường: emulator chậm hơn nhiều. Báo cáo chỉ so sánh tương đối (trước và sau) trên cùng một máy |
