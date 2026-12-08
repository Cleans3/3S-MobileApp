# Kiểm thử chạy lại sau khi gộp nhánh làm cứng

Ngày chạy: 08/12/2026. Mốc mã nguồn: `ed509eb8` trên nhánh `claude/kind-shannon-0e111b`, tức `main` @ `d68dd2a` đã gộp nhánh làm cứng bảo mật (SEC-84 đến SEC-99 trong `security/EVIDENCE.md`, mục Addendum). Các tệp ở thư mục cha (`../card.txt` …) là lần chạy của đợt kiểm tra ở `main` @ `6da6f4d`; để nguyên, không ghi đè.

Môi trường: Windows 11, JDK 21, Gradle 9.4.1 qua wrapper, Docker cho Testcontainers. Máy có màn hình, nên 7 ca giao diện desktop (`KioskFlowTest`, `FxmlLoadTest`) bị bỏ qua ở đợt kiểm tra thì lần này đã chạy.

| Bộ | Lệnh | Số ca | Đạt | Lỗi | Bỏ qua |
|---|---|---|---|---|---|
| card | `./gradlew :card:test --rerun --no-build-cache` | 17 | 17 | 0 | 0 |
| server | `./gradlew :server:test --rerun --no-build-cache` | 198 | 198 | 0 | 0 |
| desktop | `./gradlew :desktop:test --rerun --no-build-cache` | 162 | 162 | 0 | 0 |
| android | `cd android && ./gradlew testDebugUnitTest --rerun --no-build-cache` | 167 | 167 | 0 | 0 |

Mỗi tệp gồm output của Gradle, dòng `EXIT`, rồi danh sách từng ca lấy từ `build/test-results/**/*.xml` ngay sau lần chạy (dòng `total N pass N fail N error N skip N` đứng đầu danh sách). Tên thư mục người dùng Windows trong đường dẫn cache Gradle được thay bằng `<user>`.

Chưa chạy: kiểm thử instrumented của Android (cần điện thoại hoặc emulator). Trạng thái của các dòng SEC không được đánh giá lại theo lần chạy này. Ví dụ, SEC-76 vẫn là IMPLEMENTED dù `KioskFlowTest` nay đã chạy xanh.
