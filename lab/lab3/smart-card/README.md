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
| `SHELFTAP_API_PINS` | danh sách `sha256/<base64>` cách nhau bằng dấu phẩy, cùng định dạng với app Android | Ghim khóa công khai (SPKI) của chứng chỉ máy chủ, áp thêm lên kiểm tra TLS thường. Không đặt thì không ghim. Một mục sai định dạng làm app không khởi động (không bao giờ lặng lẽ tắt ghim). Dùng chứng chỉ dev cùng với pin thì pin cũng phải là của chứng chỉ dev |
| `SHELFTAP_DESK_IDLE_MINUTES` | 1 đến 240, mặc định 15 | Máy quầy tự khóa sau chừng này phút không thao tác; mở khóa bằng cách nhập lại mật khẩu |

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

## 5. Kiosk kiểu ATM và ví

Phần này bổ sung và thay thế cách dùng tab **Kiosk** ở các mục trên: ứng dụng không còn tab **Kiosk**; máy mở thẳng màn chờ kiosk và phiên thành viên bắt đầu khi đặt thẻ vào, kết thúc khi lấy thẻ ra. Thiết kế ở `smart-card/mo-ta-bai-toan.md` §7, §8.5, §9.3; hợp đồng API ở `server/API.md` (ví, nạp QR, `POST /api/cards/{cardId}/blocked`); cơ chế bảo mật ở `security/README.md`.

### Biến môi trường thêm

| Biến | Giá trị | Ý nghĩa |
|---|---|---|
| `SHELFTAP_MODE` | `kiosk` (mặc định), `desk` | `kiosk`: mở thẳng màn chờ **"Mời đặt thẻ thư viện vào đầu đọc"**, không cần đăng nhập và **không có nút đăng nhập thủ thư** (thủ thư dùng máy chạy `desk`). `desk`: mở thẳng màn đăng nhập thủ thư như trước. Giá trị khác báo lỗi khi khởi động |

### Lệnh chạy

Server dùng đúng các lệnh ở mục 2 (profile `dev`; lần chạy đầu Flyway áp `V2__wallet.sql`, profile `dev` đã bật `out-of-order` nên áp được cả khi CSDL dev đã có `V100`).

```powershell
# Kiosk (mặc định), server thật
.\gradlew.bat :desktop:run

# Chỉ giao diện, không cần server / PostgreSQL
$env:SHELFTAP_API = "fake"; .\gradlew.bat :desktop:run

# Máy quầy thủ thư: vào thẳng màn đăng nhập
$env:SHELFTAP_MODE = "desk"; .\gradlew.bat :desktop:run
Remove-Item env:SHELFTAP_MODE, env:SHELFTAP_API
```

```bash
./gradlew :desktop:run
SHELFTAP_API=fake ./gradlew :desktop:run
SHELFTAP_MODE=desk ./gradlew :desktop:run
```

Thanh **Giả lập** (**Đặt thẻ vào**, **Lấy thẻ ra**, **Thẻ trắng mới**) thay cho cắm/rút thẻ vật lý, chỉ hiện khi dùng thẻ giả lập. Nút cuối thanh chuyển thẻ giả lập giữa quầy thủ thư và kiosk trong cùng một tiến trình: **Sang kiosk** ở khung thủ thư, **Về máy thủ thư** ở các màn kiosk. Cần nút này vì jCardSim giữ thẻ trong bộ nhớ của một tiến trình (kiosk khởi động riêng luôn có thẻ trắng) và kiosk không có đăng nhập thủ thư; mỗi lần chuyển, mọi phiên kết thúc trước và kiosk vẫn hỏi PIN. Với đầu đọc thật (`SHELFTAP_CARD=pcsc`) thanh này ẩn, kiosk là máy riêng (`SHELFTAP_MODE=kiosk`).

### Dữ liệu demo

- **Chế độ `fake`:** `Nguyễn Văn An` (STUDENT) có sẵn 20.000 đ trong ví; `Phạm Thu Dung` (PUBLIC) có phí thường niên đã quá hạn từ hôm qua và số dư 0 đ; `Võ Minh Đức` có khoản phạt 5.000 đ chưa trả. Mỗi lần mở app là một dữ liệu mới.
- **Server thật (profile `dev`):** `Demo Member` (`member@shelftap.test`, PUBLIC) có 20.000 đ, phí còn hạn 1 năm. Năm thành viên mẫu `an.nguyen@shelftap.test`, `binh.tran@shelftap.test`, `cuong.le@shelftap.test` (STAFF), `dung.pham@shelftap.test`, `duc.vo@shelftap.test` có số dư 0 đ và phí còn hạn 1 năm. Phí thường niên: STUDENT 50.000 đ, STAFF 0 đ, PUBLIC 100.000 đ. Thành viên cần có thẻ đã phát hành (bước 1) mới dùng được kiosk.

### Kịch bản demo từng bước

Ví dụ dùng thành viên `an.nguyen@shelftap.test` (PIN `482913`). Ở chế độ `fake` làm các bước giống nhau, bỏ qua phần `psql`.

| Bước | Thao tác | Kết quả mong đợi |
|---|---|---|
| 1. Thẻ trắng → phát hành | Chạy `SHELFTAP_MODE=desk`, đăng nhập thủ thư. Bấm **Thẻ trắng mới** nếu thẻ trong đầu đọc chưa trắng. Vào tab **Phát hành thẻ**, chọn `Nguyễn Văn An`, chọn ảnh, nhập PIN hai lần, bấm **Phát hành thẻ**. Bấm **Sang kiosk** (thanh **Giả lập**). Nếu máy chạy mặc định (kiosk, thẻ trắng), bấm **Về máy thủ thư** rồi đăng nhập trước | Thẻ `ACTIVE`; `audit_log` có `CARD_ISSUE`, `CARD_KEY`. Thủ thư bị đăng xuất, máy sang màn chờ kiosk, thẻ vẫn trong đầu đọc |
| 2. Đặt thẻ vào | Thẻ đã trong đầu đọc nên kiosk tự đọc (muốn làm lại thì bấm **Lấy thẻ ra** rồi **Đặt thẻ vào**). Nhập PIN `482913` | Tự chạy C8 → C7 (không bấm gì), rồi hiện ô PIN. Đúng PIN: màn thành viên hiện hồ sơ, **Số dư**, dòng hạn phí thường niên, khối **Cần thanh toán** (không nợ thì ghi "Không có khoản nào cần thanh toán."). `audit_log` có `CARD_AUTH` |
| 3. Nạp tiền bằng QR | Bấm **Nạp tiền bằng QR** → chọn `100.000 đ` (hoặc gõ số khác trong khoảng 10.000 đến 2.000.000) → **Tạo mã QR** → **Giả lập đã chuyển khoản** | Hộp thoại hiện mã QR và đồng hồ đếm ngược 10 phút, rồi báo đã nhận tiền; **Số dư** tăng 100.000 đ. **Lịch sử giao dịch** có dòng `TOPUP_QR` |
| 4. Phí đến hạn | Trong `psql` (xem bên dưới) đặt `fee_paid_until` về hôm qua, đảm bảo số dư của thành viên còn dưới 50.000 đ (ví dụ thành viên mới, số dư 0), lấy thẻ ra rồi đặt vào, nhập PIN. Bấm **Quét sách để mượn** và chọn một tag | Dòng hạn phí tô đỏ. Mượn bị chặn: **"Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách"** (`MEMBERSHIP_FEE_DUE`); **Trả sách** vẫn dùng được |
| 5. Nạp tiền → tự trừ phí | Nạp QR 100.000 đ như bước 3 | Server tự trừ 50.000 đ phí (STUDENT), `fee_paid_until` dời thêm 1 năm, **Lịch sử giao dịch** có `ANNUAL_FEE` (-50.000). Bấm **Quét sách để mượn** lại: mượn được |
| 6. Thanh toán tiền phạt | Tạo khoản phạt quá hạn (chế độ `fake`: dùng `Võ Minh Đức` có sẵn 5.000 đ; server thật: để một khoản mượn quá hạn rồi trả sách). Ở khối **Cần thanh toán** bấm **Trả hết từ số dư** (số dư thiếu thì nút là **Nạp đúng … để trả**, mở mã QR đúng số còn thiếu) | Đủ số dư: hộp thoại **xác nhận** số tiền và số dư còn lại. Bấm đồng ý: các khoản biến mất khỏi bảng, **Số dư** giảm, lịch sử có `FINE_PAYMENT`, `audit_log` có `FINE_PAY` outcome `OK_BALANCE`. Bấm huỷ: không có gì thay đổi. Thiếu số dư: nạp QR xong thì server trừ luôn các khoản nợ |
| 7. Sai PIN 3 lần, không thủ thư | Đảm bảo **không** có thủ thư đăng nhập (đang ở màn chờ). Đặt thẻ vào, nhập sai PIN 3 lần | Hiện "Thẻ bị khóa vì nhập sai PIN 3 lần, vui lòng gặp thủ thư." `card.status` trong CSDL là `BLOCKED`; `audit_log` có `CARD_STATUS` với `actor_type` thành viên (`MEMBER`). Thủ thư mở khóa như lab 2 |
| 8. Hết phiên và lấy thẻ ra | Vào màn thành viên, để yên 60 giây. Lần khác: bấm **Lấy thẻ ra**. Lần khác nữa: bấm **Kết thúc** | 15 giây cuối hiện "Phiên tự kết thúc sau N giây". Cả ba cách đều hiện "Phiên đã kết thúc, vui lòng lấy thẻ" khoảng 3 giây, xóa sạch hồ sơ và bảng, rồi về màn chờ; token bị xóa khỏi RAM và `POST /api/auth/logout` được gọi |
| 9. Ví của thủ thư, nạp tiền mặt | **Đăng nhập thủ thư** → tab **Thành viên** (hoặc **Mượn / trả**), chọn thành viên. Ở khối **Ví** nhập `50000` → **Nạp tiền mặt** → xác nhận | Số dư tăng, bảng giao dịch có `TOPUP_CASH`; nếu phí đang đến hạn thì có thêm `ANNUAL_FEE`. `audit_log` có `WALLET_CASH_TOPUP` và `MEMBER_WALLET_VIEW` |

### Lệnh `psql` dùng khi demo

```sql
-- Bước 4: làm phí thường niên đến hạn (số dư nên dưới mức phí của loại thành viên để thấy mượn bị chặn)
update member set fee_paid_until = current_date - 1 where email = 'an.nguyen@shelftap.test';

-- Số dư và hạn phí hiện tại
select email, member_type, balance_vnd, fee_paid_until from member order by email;

-- Giao dịch ví mới nhất
select m.email, w.kind, w.amount_vnd, w.balance_after, w.at
from wallet_tx w join member m on m.id = w.member_id order by w.at desc limit 20;

-- Kiểm tra sổ khớp số dư: không được trả dòng nào
select m.email, m.balance_vnd, coalesce(sum(w.amount_vnd), 0) as ledger_sum
from member m left join wallet_tx w on w.member_id = m.id
group by m.id, m.email, m.balance_vnd
having m.balance_vnd <> coalesce(sum(w.amount_vnd), 0);

-- Sổ chỉ thêm dòng: lệnh này phải báo lỗi "wallet_tx is append-only"
update wallet_tx set amount_vnd = 0 where id = (select id from wallet_tx limit 1);

-- Lệnh nạp QR
select id, member_id, amount_vnd, status, created_at, expires_at, paid_at from topup order by created_at desc limit 10;

-- Trạng thái thẻ sau khi sai PIN 3 lần
select card_id, status from card order by issued_at desc limit 5;

-- Audit: phí thường niên, nạp tiền, trả phạt bằng số dư, khóa thẻ do thành viên báo
select id, at, actor_type, action, target, outcome from audit_log
where action in ('ANNUAL_FEE', 'WALLET_TOPUP_CREATE', 'WALLET_QR_TOPUP', 'WALLET_CASH_TOPUP', 'MEMBER_WALLET_VIEW', 'FINE_PAY', 'CARD_STATUS')
order by id desc limit 30;
```

Kết quả mong đợi: truy vấn "kiểm tra sổ khớp số dư" trả 0 dòng (tổng `wallet_tx.amount_vnd` theo từng thành viên bằng `member.balance_vnd`); `audit_log` có `ANNUAL_FEE`, `WALLET_CASH_TOPUP`, `FINE_PAY` với outcome `OK_BALANCE` và `CARD_STATUS` với actor là thành viên (`MEMBER`).

### Giới hạn của bản demo

- Mã QR chứa chuỗi giả lập (`SHELFTAP-TOPUP|<mã>|<số tiền>`), không phải VietQR; nút **Giả lập đã chuyển khoản** gọi `POST /api/dev/topups/{id}/confirm`, chỉ có ở profile `dev`. Bản thật cần webhook của cổng thanh toán ký HMAC.
- Hết phiên 60 giây và hộp thoại xác nhận thanh toán do desktop xử lý, chưa có test tự động; kiểm tra bằng tay theo bước 6 và 8.

## Thủ thư: danh mục, tiền phạt, báo cáo, quản trị

Chế độ `fake` (`SHELFTAP_API=fake SHELFTAP_MODE=desk`): đăng nhập `librarian` / `fake-librarian-pass` hoặc `admin` / `fake-admin-pass`. Các tab mới tải dữ liệu khi được mở lần đầu.

| Tab | Việc làm được | Ghi chú |
|---|---|---|
| **Danh mục sách** | Tìm đầu sách (tên, tác giả, ISBN, chủ đề); thêm, sửa, xóa đầu sách; chọn đầu sách để xem, thêm, sửa bản sao (mã vạch, tag NFC, kệ, trạng thái). Nút **Đọc tag** trong form bản sao dùng đầu đọc tag (`SHELFTAP_TAG`) | Chỉ xóa được đầu sách chưa có bản sao nào. Không đổi trạng thái bản sao sang không cho mượn khi đang có người mượn |
| **Tiền phạt** | Danh sách phạt của mọi thành viên (lọc Chưa thu / Đã thu / Tất cả, phân trang), **Ghi nhận đã thu** tiền mặt | Cùng khoản phạt hiện ở tab **Thành viên** |
| **Báo cáo** | Sách quá hạn; sách mượn nhiều và thành viên mượn nhiều trong N ngày qua (1 đến 365 ngày, 1 đến 100 dòng) | Thành viên tắt lưu lịch sử đọc không được tính vào báo cáo thành viên |
| **Quản trị** (chỉ vai trò ADMIN, theo `GET /api/staff/me`) | Tài khoản nhân viên: thêm, đổi vai trò, khóa, đặt lại mật khẩu (8 đến 128 ký tự); xem quy định mượn trả và phí thường niên | Quy định chỉ xem, đặt trong cấu hình máy chủ. Không tự hạ quyền hoặc tự khóa chính mình |
| **Thành viên** | **Tạm khóa / Mở khóa thành viên** (xác nhận; tạm khóa đăng xuất thành viên khỏi mọi thiết bị, không mượn, gia hạn, đặt trước được); **Sửa hồ sơ (họ tên, email, ngày sinh, CCCD, SĐT, loại); chọn thẻ rồi **Báo mất thẻ** (có xác nhận); **Phát hành lại thẻ** (xác nhận, rồi chuyển sang tab **Phát hành thẻ** với thẻ trắng; thẻ đang dùng cũ bị thu hồi khi thẻ mới được phát hành) | Sửa hồ sơ không ghi lên thẻ: dùng **Sửa hồ sơ trên thẻ** để ghi lại |

## 6. Bảo mật phiên: PIN gắn vào đăng nhập thẻ, đăng nhập lại, đổi mật khẩu, khóa nhàn rỗi, ghim chứng chỉ

Tham chiếu: `server/API.md`, `smart-card/card-spec.md` (lệnh AUTHENTICATE_PIN), `security/README.md`. Không có xác thực hai yếu tố cho nhân viên theo quyết định của người dùng; **nhập lại mật khẩu** ở dưới không phải 2FA.

| Việc | Cách làm trên desktop |
|---|---|
| **Kiosk: PIN gắn vào đăng nhập thẻ (S2)** | Sau khi `VERIFY PIN` đúng, thẻ ký lại một nonce mới của server bằng `AUTHENTICATE_PIN` (`80 64 00 00` gửi nonce 32 byte, nhận chữ ký byte 0–127; `80 64 01 00` nhận byte 128–255; thông điệp được ký là ASCII `PIN1` ‖ cardId ‖ nonce) rồi gọi `POST /api/cards/{cardId}/auth` với `mode = CARD_PIN`. Token có `amr = ["card","pin"]` thay cho token chỉ chứng minh sở hữu thẻ (bước C7 trước PIN vẫn giữ để báo thẻ bị khóa khi sai PIN 3 lần). Thẻ chạy applet cũ chưa có lệnh này trả `6D00`; kiosk hiện thông báo "Thẻ này chưa hỗ trợ xác thực gắn với PIN…" và không mở phiên. PIN không rời khỏi thẻ |
| **Nhập lại mật khẩu khi cần (S3)** | Máy chủ trả `403 STEP_UP_REQUIRED` cho thao tác nhạy cảm (tạo hoặc sửa nhân viên, đặt lại mật khẩu nhân viên, phát hành thẻ, đăng ký khóa công khai, nạp tiền mặt) khi lần nhập mật khẩu gần nhất quá 5 phút. Desktop hiện hộp thoại **Nhập lại mật khẩu**, gọi `POST /api/staff/reauth` (cùng phiên, token mới có `auth_time` mới) rồi lặp lại thao tác đúng một lần. Sai mật khẩu thì hỏi lại, tối đa 3 lần (máy chủ tính từng lần sai vào khóa tài khoản); hủy thì thao tác báo lỗi "Thao tác này cần đăng nhập bằng mật khẩu." |
| **Đổi mật khẩu bắt buộc** | Tài khoản vừa được tạo hoặc đặt lại có `mustChangePassword` (`GET /api/staff/me`). Sau khi đăng nhập, hộp thoại **Đổi mật khẩu** hiện trước cửa sổ chính; chỉ khi đổi xong (`POST /api/staff/me/password`) mới mở các tab. Đóng hộp thoại thì đăng xuất. Máy chủ chặn mọi lệnh khác bằng `403 PASSWORD_CHANGE_REQUIRED` |
| **Đổi mật khẩu của chính mình** | Nút **Đổi mật khẩu** ở thanh trên của cửa sổ chính (mật khẩu hiện tại, mật khẩu mới 8 đến 128 ký tự, nhập lại). Máy chủ kết thúc các phiên khác của tài khoản |
| **Khóa nhàn rỗi máy quầy (S13)** | Sau 15 phút (`SHELFTAP_DESK_IDLE_MINUTES`) không có thao tác, cửa sổ chính được thay bằng màn khóa và mọi hộp thoại đang mở bị đóng. Mở khóa bằng cách nhập lại mật khẩu (kiểm tra qua `POST /api/staff/reauth`), hoặc **Đăng xuất**. Màn khóa chỉ che màn hình, phiên trên máy chủ vẫn hết hạn theo quy định riêng |
| **Kiosk không có đăng nhập thủ thư (S13)** | Màn chờ kiosk không còn nút **Đăng nhập thủ thư**; máy quầy chạy `SHELFTAP_MODE=desk` |
| **Ghim chứng chỉ (S17)** | `SHELFTAP_API_PINS=sha256/AAAA…=,sha256/BBBB…=`: chuỗi chứng chỉ của máy chủ (hoặc CA đã ký nó) phải khớp một pin, kiểm tra thêm sau khi chuỗi đã hợp lệ. Cùng tập pin với app Android |

Kiểm thử tự động: `./gradlew :desktop:test` (thử lại bước nhập lại mật khẩu, cổng đổi mật khẩu bắt buộc, bộ đếm khóa nhàn rỗi, đọc pin, khung APDU của `AUTHENTICATE_PIN`). Ca kiểm thử trên applet jCardSim bị bỏ qua cho tới khi applet có lệnh `AUTHENTICATE_PIN`. Các test giao diện JavaFX (`FxmlLoadTest`, `KioskFlowTest`) tự bỏ qua khi Gradle chạy ở chế độ headless; muốn chạy chúng cần màn hình thật và `-Djava.awt.headless=false` cho JVM kiểm thử.
