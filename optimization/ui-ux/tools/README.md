# Công cụ quay video trước và sau

Quay mỗi chức năng của app thành một video 5 đến 7 giây, cho bản đầu (tag `ui-baseline`) và bản mới (`opt/ui-ux`), ở 8 cỡ màn của emulator, rồi dựng báo cáo `../report/README.md` và trang `../report/compare.html`. Kết quả và cách đọc ở [../report/README.md](../report/README.md).

| File | Làm gì |
|---|---|
| `record_steps.py` | `prepare` (đặt cỡ màn, cài và mở app, tự đăng nhập), `list`, `stats` (lượt đo không quay), `step` (quay một clip và kiểm nó ngay), `restore` (trả emulator về cỡ gốc) |
| `summarize.py` | bảng số đo từng cỡ màn và trung vị qua các cỡ (`--json` cho máy đọc) |
| `report_content.py` | chữ của báo cáo cho từng chức năng: bản đầu, bản mới, mã nguồn chính, thư viện, vì sao, hiệu năng; bảng thuật ngữ |
| `make_report.py` | dựng `../report/README.md` và `../report/compare.html` (`--artifact <file>` ghi thêm bản để đăng lên trang riêng tư) |
| `clip_sheet.html` | tờ ảnh 9 khung của mỗi clip để kiểm bằng mắt: `?src=/report/video/<cỡ>/<bản>/<clip>.mp4,...` |
| `serve_clips.py` | server tĩnh `127.0.0.1:8125` có hỗ trợ tua video, gốc là `optimization/ui-ux` |

## Bản quay

Hai APK kiểu `measure` dựng từ worktree tạm (không phải mã trong repo), mỗi bản đổi đúng những chỗ sau:

1. Comment dòng `window.setFlags(... FLAG_SECURE ...)` trong `MainActivity.kt`; đổi `SecureFlagPolicy.SecureOn` thành `Inherit` (cờ này làm video ra màn đen).
2. `src/measure/res/raw/dev_ca.crt` (chứng chỉ của server dev) và `src/measure/res/xml/network_security_config.xml` tin nó, để emulator gọi được `https://10.0.2.2:8443/`.
3. Chỉ bản đầu: thêm kiểu build `measure` (copy của bản mới) với `applicationIdSuffix = ".base"`.
4. Chỉ bản mới: `private const val ANDROID_17 = 36` trong `EffectTier.kt` để ép tầng Đầy đủ trên emulator Android 16.

Dựng: `gradlew :app:assembleMeasure -Pshelftap.apiBaseUrl=https://10.0.2.2:8443/`. Không cài các APK này lên máy thật của ai và không phát hành chúng.

## Quay một cỡ màn

Cần: emulator đang chạy (tỉ lệ hoạt ảnh 1), server dev và PostgreSQL chạy, mật khẩu của thành viên thử trong `server/.env` (công cụ đọc lúc chạy, không ghi ra đâu).

```
python record_steps.py prepare --serial emulator-5554 --window foldopen --build now --apk <apk>
python record_steps.py stats foldopen now                 # số đo, không quay
python record_steps.py step foldopen now book-open        # một clip; in PASS hoặc FAIL kèm lý do
python record_steps.py restore --serial emulator-5554
python make_report.py
```

`prepare` từ chối đổi cỡ màn trên máy không phải emulator. Mã thoát của `step`: 0 PASS, 1 FAIL, 2 lỗi, 3 bỏ qua (có lý do trong file `.json`).
