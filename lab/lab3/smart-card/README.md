Ngày: 02/12/2026 — Môn: Smart card

# Lab 3: Lưu thông sách (Kiosk xác thực thẻ C7 + Quầy thủ thư mượn / trả & tiền phạt)

- **Tài liệu nguồn:** `SPEC.md` (§3.3, §4, §6, §8), `server/API.md`, `smart-card/card-spec.md` (§5, §8, §9), `smart-card/mo-ta-bai-toan.md`, `security/README.md`
- **Thành phần chạy:** applet `card/` (không đổi APDU, chạy trong jCardSim), ứng dụng desktop JavaFX `desktop/`, server Spring Boot `server/`, PostgreSQL

## 1. Phạm vi bổ sung

1. **Kiosk tự phục vụ (`Kiosk` → `Phiên thẻ`):**
   - Đúng thứ tự `SPEC.md` §3.3: C8 (`GET STATUS`) → C7 (`POST /api/cards/{cardId}/challenge`, thẻ ký `cardId ‖ nonce`, `POST /api/cards/{cardId}/auth`) → PIN (C2) → hồ sơ + ảnh (C5, C10) + sách đang mượn & tiền phạt.
   - Thẻ giả hoặc đã thu hồi bị chặn ở bước C7 với thông báo **"Thẻ không hợp lệ hoặc đã bị thu hồi, gặp thủ thư."** và **không hỏi PIN**.
   - Bảng **Sách đang mượn** (tô đỏ quá hạn, nút **Gia hạn**), dòng **"Tiền phạt chưa trả: X đ"** (không có số dư theo `SPEC.md` §8), nút **Quét sách để mượn** và **Trả sách**.
   - Bấm **Kết thúc**, **Rút thẻ / cắm lại** hay thay thẻ trắng đều gọi `MemberSession.logout()` (xóa token trong RAM + `POST /api/auth/logout`) và xóa sạch bảng.
2. **Thủ thư (`Thủ thư` → `Thành viên`, `Sửa hồ sơ trên thẻ`, `Mượn / trả`):**
   - Màn **Thành viên** và **Sửa hồ sơ trên thẻ** hiển thị thêm khối **Sách đang mượn** và **Tiền phạt chưa trả** kèm tổng tiền và nút **Ghi nhận đã thu** (`POST /api/fines/{fineId}/pay`).
   - Màn **Mượn / trả** thay thế khung tĩnh: tìm/chọn thành viên để **Quét sách để mượn** (`POST /api/desk/loans`), và khối **Trả sách** (`POST /api/desk/returns`) hiện kết quả + tiền phạt quá hạn nếu có.
3. **Đầu đọc tag sách (`shelftap.desktop.tag`):**
   - `SimulatedTagReader` (mặc định): hộp thoại chọn từ 24 tag mẫu (`sample-tags.txt`, sao từ `V100__dev_catalog.sql`, desktop không đọc DB) hoặc gõ tay, kiểm tra `^[0-9A-F]{16}$`.
   - `PcscTagReader` (`SHELFTAP_TAG=pcsc`): gửi `FF CA 00 00 00` qua `javax.smartcardio`, giữ nguyên thứ tự byte theo `server/API.md`.

## 2. Lệnh chạy

Mở hai cửa sổ terminal ở thư mục gốc repo (`E:\3S-MobileApp`): một cho server, một cho desktop.

### PowerShell

```powershell
# Cửa sổ 1: nạp server/.env vào biến môi trường, rồi chạy server ở profile dev
Get-Content server\.env | Where-Object { $_ -match '^\s*[A-Z_]+=' } | ForEach-Object {
    $k, $v = $_ -split '=', 2
    Set-Item "env:$($k.Trim())" $v.Trim()
}
.\gradlew.bat :server:bootRun "--args=--spring.profiles.active=dev"

# Cửa sổ 2: ứng dụng desktop (thẻ giả lập jCardSim, đầu đọc tag giả lập, server thật)
.\gradlew.bat :desktop:run
```

### Git Bash

```bash
# Cửa sổ 1
set -a; . server/.env; set +a
./gradlew :server:bootRun --args='--spring.profiles.active=dev'

# Cửa sổ 2
./gradlew :desktop:run
```

### Chạy thử giao diện không cần server / PostgreSQL

```powershell
$env:SHELFTAP_API = "fake"; .\gradlew.bat :desktop:run
```

```bash
SHELFTAP_API=fake ./gradlew :desktop:run
```

Nhớ bỏ biến (`Remove-Item env:SHELFTAP_API` trong PowerShell) khi quay lại chạy với server thật.

### Biến môi trường của desktop

| Biến | Giá trị | Ý nghĩa |
|---|---|---|
| `SHELFTAP_CARD` | `sim` (mặc định), `pcsc`, `fake` | Nguồn thẻ thư viện Java Card |
| `SHELFTAP_TAG` | `sim` (mặc định), `pcsc` | Nguồn đầu đọc tag sách (`SHELFTAP_TAG_READER` lọc tên đầu đọc PC/SC) |
| `SHELFTAP_API` | `http` (mặc định), `fake` | Server thật qua HTTPS hoặc bản giả lập trong bộ nhớ |
| `SHELFTAP_API_URL` | mặc định `https://localhost:8443` | Địa chỉ HTTPS của server |
| `SHELFTAP_API_CERT` | mặc định `server/dev-tls/shelftap-dev.crt` | Chứng chỉ dev tin cậy thêm (giữ nguyên kiểm tra TLS + hostname) |

## 3. Kịch bản demo từng bước

| Bước | Thao tác | Kết quả mong đợi |
|---|---|---|
| 1. Phát hành thẻ | Đăng nhập thủ thư (`librarian`). Tab **Thủ thư** → **Phát hành thẻ**: chọn `Nguyễn Văn An`, chọn ảnh, nhập PIN `482913` hai lần, bấm **Phát hành thẻ** | Thẻ `ACTIVE`, khóa công khai RSA-2048 được đăng ký lên server (`audit_log`: `CARD_ISSUE`, `CARD_KEY`). Bấm **Rút thẻ / cắm lại** |
| 2. Kiosk: xác thực thẻ C7 + PIN | Tab **Kiosk** → **Phiên thẻ**: bấm **Bắt đầu phiên (xác thực thẻ)**, sau đó nhập PIN `482913` | C8 → challenge → thẻ ký C7 → server cấp token `MEMBER` (`amr=card`) trong RAM. Đúng PIN hiện hồ sơ, ảnh, bảng **Sách đang mượn** (trống) và **"Tiền phạt chưa trả: 0 đ"** |
| 3. Kiosk: mượn, gia hạn, lỗi sách | Bấm **Quét sách để mượn** → chọn `00000000000104E0` (*Truyện Kiều*). Thử mượn lại chính tag đó hoặc `00000000000B04E0` (*Chí Phèo* thanh lý). Bấm **Gia hạn** trên dòng sách vừa mượn, rồi bấm **Gia hạn** lần 2 | Lần 1 mượn thành công, hiện trong bảng **Sách đang mượn**. Mượn trùng / sách thanh lý hiện lỗi tiếng Việt `COPY_NOT_AVAILABLE`. Gia hạn lần 1 cộng thêm 14 ngày; lần 2 nút tắt / báo `RENEWAL_NOT_ALLOWED` |
| 4. Thủ thư xem sách đang mượn | Tab **Thủ thư** → **Thành viên** (chọn `Nguyễn Văn An`) hoặc **Sửa hồ sơ trên thẻ** (đọc thẻ) | Hiện đúng cuốn *Truyện Kiều* trong khối **Sách đang mượn** (`audit_log` có `MEMBER_LOANS_VIEW`) và **Tiền phạt chưa trả: 0 đ** (`MEMBER_FINES_VIEW`) |
| 5. Kiosk: trả sách & kết thúc | Quay lại **Kiosk** → **Phiên thẻ**: bấm **Trả sách** → chọn `00000000000104E0`. Sau đó bấm **Kết thúc** | Sách biến mất khỏi bảng **Sách đang mượn** (`LOAN_RETURN`). Bấm **Kết thúc** gọi `POST /api/auth/logout`, xóa token khỏi RAM và xóa sạch bảng/hồ sơ |
| 6. Quầy thủ thư: mượn & trả | Tab **Thủ thư** → **Mượn / trả**: tìm `Nguyễn Văn An`, bấm **Quét sách để mượn** → chọn `00000000000C04E0` (*Clean Code*). Sau đó ở khối **Trả sách**, bấm **Quét sách để trả** → chọn `00000000000C04E0` | Mượn thành công hiện trong bảng sách đang mượn (`LOAN_OUT`). Trả thành công hiện tên sách, mã vạch, giờ trả và mục Tiền phạt (`Không có` nếu đúng hạn) |
| 7. Tiền phạt chưa trả & thu phạt | (Chế độ `fake`: chọn `Võ Minh Đức` có sẵn khoản phạt 5.000 đ; hoặc trên server thật tạo khoản phạt quá hạn) Thử mượn sách khi còn nợ phạt → bấm **Ghi nhận đã thu** | Bị chặn với thông báo **"Bạn còn tiền phạt chưa trả, vui lòng thanh toán tại quầy."** (`UNPAID_FINE`). Sau khi thủ thư bấm **Ghi nhận đã thu** (`FINE_PAY`), tổng tiền phạt về `0 đ` và mượn lại được bình thường |
| 8. Chặn thẻ thu hồi trước khi hỏi PIN | Phát hành thẻ mới cho cùng thành viên (thẻ cũ bị `REVOKED`), hoặc đổi trạng thái thẻ sang `REVOKED`. Ở Kiosk bấm **Bắt đầu phiên (xác thực thẻ)** | Hiện **"Thẻ không hợp lệ hoặc đã bị thu hồi, gặp thủ thư."** và **ô/bàn phím PIN vẫn bị khóa (không hỏi PIN)** |

## 4. Câu lệnh kiểm tra nhanh trong `psql`

```sql
select id, member_id, copy_id, out_at, due_at, returned_at, renewals
from loan order by out_at desc limit 10;

select id, member_id, loan_id, amount_vnd, assessed_at, paid_at
from fine order by assessed_at desc limit 10;

select id, at, actor_type, actor_id, action, target, outcome
from audit_log
where action in ('CARD_AUTH', 'MEMBER_LOANS_VIEW', 'MEMBER_FINES_VIEW', 'LOAN_OUT', 'LOAN_RENEW', 'LOAN_RETURN', 'FINE_PAY')
order by id desc limit 20;
```
