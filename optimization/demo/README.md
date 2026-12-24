# Demo tối ưu Android

Mỗi demo ở đây trả lời ba câu hỏi cho một kỹ thuật trong slide: mã đã đổi ở đâu, chạy thật thì trước và sau khác nhau thế nào, và bên trong hệ thống làm gì để có khác biệt đó. Kết quả là chữ in trên cửa sổ lệnh. Các dòng bằng chứng có nhãn: `[T1]` là trước, `[S1]` là sau. Phần giải thích dẫn lại đúng các nhãn đó.

Demo không dùng ShelfTap. App Android trong `android/` và dữ liệu đều làm riêng cho phần này.

## Chuẩn bị

| Demo | Cần có |
|---|---|
| D3 | Python 3.10 trở lên |
| D1, E3 | thêm Docker đang chạy |
| Các demo còn lại | thêm Android SDK, JDK 21 và máy ảo "optdemo" (lệnh `setup` tự tạo) |

Máy ảo cần ảnh hệ thống Android 14 (API 34), loại Google APIs, x86_64. Cài trong Android Studio, mục SDK Manager.

Linux, đứng ở thư mục gốc của repo:

```bash
cd optimization/demo
python3 lab.py doctor     # máy còn thiếu gì
python3 lab.py setup      # bật máy ảo, build và cài app, tải ảnh PostgreSQL
python3 lab.py d1 --short
```

Windows, mở PowerShell ở thư mục gốc của repo:

```powershell
cd optimization\demo
py lab.py doctor
py lab.py setup
py lab.py d1 --short
```

Nhóm chưa chạy thử trên Windows. Hãy chạy `doctor` và từng demo trước buổi trình bày.

| Tùy chọn | Tác dụng |
|---|---|
| `--short` | bản trình bày: chỗ mã khác nhau, bằng chứng chính, các bước chính |
| `--step` | dừng chờ Enter giữa các mục, dùng kèm được với `--short` |
| `--save` | ghi bản đầy đủ vào `evidence/<id>.txt` |

`python3 lab.py all` chạy hết. `python3 lab.py setup --window` mở máy ảo có cửa sổ để khán giả nhìn thấy app.

## Mười hai demo

| Mã | Kỹ thuật | Slide | Đã đổi gì | Bằng chứng |
|---|---|---|---|---|
| A1 | Lazy list và key | 14 | `Column` thành `LazyColumn`, gắn `key` theo mã sản phẩm | Mở màn hình 1000 sản phẩm: 1000 hàng được tạo, sau còn 10. Chuỗi gọi hàm cho thấy hàng được tạo ngay trong bước đo. Chèn lên đầu: 10 hàng chạy lại, có key thì 0 |
| A2 | Đọc state ở bước vẽ | 15 | Đọc vị trí cuộn trong lambda `graphicsLayer` thay vì trong thân hàm | Trong 50 khung hình cuộn, hàm @Composable chạy lại 50 lần, sau còn 0 |
| A3 | Chia mức hiệu ứng theo máy | 16 | Một hàm chọn mức hiệu ứng từ các tín hiệu của máy, mức nhẹ bỏ làm mờ | Bật tiết kiệm pin thì mức đổi từ VUA sang NHE khi app đang mở. Chỉ bản làm mờ cần vùng ảnh tạm trên GPU (2.94 MB) |
| B1 | Decode ảnh theo cỡ hiển thị | 17, 31, 37 | Đọc kích thước ảnh trước, rồi đặt `inSampleSize` theo ô 512x384 | Cùng một tệp JPEG: mỗi ảnh từ 48.848.896 còn 3.053.056 byte, nhỏ đi 16 lần. Native heap tăng đúng chừng ấy, heap Java gần như không đổi |
| B2 | Giới hạn và vòng đời của cache | 18, 31, 35 | Map không giới hạn thành `LruCache` có giới hạn tính theo máy (7.372.800 byte trên máy ảo này), có thời hạn cho từng mục, xóa hết khi đăng xuất | Sau 300 lần thêm: 300 mục, sau còn 28. Người B tra khóa của người A: trước đọc được đơn hàng của A, sau nhận `null` |
| C1 | R8 và Baseline Profile | 19, 32 | Bật `isMinifyEnabled` và `isShrinkResources`, kèm danh sách hàm cần biên dịch sẵn | Mã .dex từ 23721916 còn 1721108 byte, từ 15940 còn 2040 lớp. Theo dõi được một lớp bị đổi tên và một lớp bị xóa. Trạng thái biên dịch đổi từ `verify` sang `speed-profile` |
| D1 | Chỉ mục full-text | 20, 33, 34 | `LIKE '%từ%'` thành `MATCH` trên bảng FTS4; trên server thêm chỉ mục trigram | Kế hoạch chạy đổi từ quét bảng sang dùng chỉ mục. Danh sách dòng của từng từ được đọc thẳng từ byte trong tệp database, giao bằng tay ra đúng kết quả của `MATCH` |
| D2 | Debounce và luồng nền | 21, 33 | Mỗi phím một truy vấn thành `debounce(300)`, `collectLatest` và `Dispatchers.IO` | Gõ "ao thun": 7 truy vấn và màn hình dừng ở kết quả của "ao"; sau còn 1 truy vấn và đúng kết quả. Có dòng log cho thấy truy vấn cũ bị hủy |
| D3 | ETag và gzip | 22, 33 | Server gắn nhãn phiên bản, trả 304 khi nhãn khớp, nén khi phải gửi đủ | Byte thật trên socket: 33475 khi gửi đủ, 4229 khi nén (đo ở bảng, sau khi giá đổi), 190 khi trả 304. Lúc trả 304 server chỉ đọc 1 dòng |
| E1 | Keystore và certificate pinning | 23, 35 | Mã hóa token bằng khóa AES trong Keystore; thêm `certificatePinner` cho kết nối | Đọc tệp bằng quyền root: trước thấy nguyên token, sau chỉ có 48 byte đã mã hóa. Server giả: trước nhận được access token, sau không nhận request nào |
| E2 | Xoay vòng token và gộp refresh | 24, 35 | Thêm `Mutex` và bước so lại token; server tra trạng thái phiên ở mỗi request | 4 request cùng gặp 401: trước refresh 4 lần, phiên bị thu hồi, 0/4 thành công; sau refresh 1 lần, 4/4 thành công |
| E3 | Khóa bản ghi và idempotency key | 25 | Thêm `FOR UPDATE` và một khóa chống trùng cho mỗi lần bấm mua | Trước: kho còn -1 và 2 đơn. Sau: kho 0 và 1 đơn, PostgreSQL tự báo người thứ hai đang chờ người thứ nhất |

## Thứ tự trình bày

Chạy bằng `--short --step`. Mỗi demo có một câu cần nói; phần còn lại là chỉ vào các dòng có nhãn.

Có 5 phút thì chạy D1 và E3:

1. `python3 lab.py d1 --short --step`: "LIKE phải đọc cả 100.000 dòng, còn chỉ mục đảo ghi sẵn mỗi từ nằm ở những dòng nào nên chỉ cần lấy phần chung của hai danh sách."
2. `python3 lab.py e3 --short --step`: "Hai người cùng đọc thấy còn 1 món nên cùng mua được; khóa bản ghi bắt người thứ hai chờ rồi đọc lại, và lúc đó đã hết hàng."

Có 10 phút thì thêm hai demo trên máy ảo:

3. `python3 lab.py a2 --short --step`: "Ảnh mờ dần y như nhau, nhưng đọc vị trí cuộn trong thân hàm thì hàm chạy lại ở mọi khung hình, còn đọc trong graphicsLayer thì không chạy lại lần nào."
4. `python3 lab.py b1 --short --step`: "RAM của ảnh tính theo số điểm ảnh chứ không theo dung lượng tệp, nên cùng một tệp JPEG mà decode theo ô hiển thị thì tốn ít hơn 16 lần."

Nếu người nghe hỏi sang các demo khác:

- A1: "Column tạo đủ mọi hàng trước khi biết màn hình cao bao nhiêu; LazyColumn vừa đo vừa tạo, đầy màn hình thì dừng."
- A3: "App đọc các tín hiệu của máy rồi tự chọn mức hiệu ứng, và đổi mức ngay khi người dùng bật tiết kiệm pin."
- B2: "Cache không giới hạn là rò rỉ bộ nhớ, còn cache không xóa khi đăng xuất là để người sau đọc dữ liệu của người trước."
- C1: "R8 bắt đầu từ những chỗ chắc chắn được dùng, đi theo các lời gọi, và xóa mọi thứ không ai gọi tới."
- D2: "Kết quả của từ khóa cũ về muộn sẽ đè lên từ khóa mới; debounce bớt truy vấn, còn collectLatest hủy truy vấn cũ."
- D3: "Dữ liệu chưa đổi thì server chỉ trả lời là chưa đổi, không gửi lại nội dung."
- E1: "App chỉ nhờ hệ thống mã hóa hộ chứ không cầm được khóa; và nếu server không đúng khóa đã ghim thì token không được gửi đi."
- E2: "Bốn request cùng tự refresh thì ba cái sau bị coi là dùng lại mã cũ, và app tự làm mất phiên của chính mình."

Demo trên máy ảo phải chờ app chạy xong mới in bằng chứng. Dùng lúc chờ để nói về phần mã đã đổi. Chạy thử mỗi demo một lần trước buổi trình bày, vì lần đầu còn phải build app.

## Khác với slide

Bốn chỗ demo cho kết quả khác với điều slide viết. Nên tự nói ra trước khi bị hỏi.

- **Slide 14, thiếu key.** Slide viết các hàng phía sau "bị coi là mới và phải tạo lại". Demo A1 cho thấy các hàng đang hiện chạy lại (`rerun=10`) nhưng phần tử giao diện cũ được dùng lại (`node=1 reuse row=0->-1`). Lỗi nặng hơn là state nằm nhầm sản phẩm: `position=0 product=-1 state_born_with=0`, tức sản phẩm mới nhận state của sản phẩm 0.
- **Slide 15, đọc alpha trong thân hàm.** Slide viết mỗi khung hình "phải chạy lại cả ba phase". Demo A2 cho thấy chỉ composition chạy lại: `page_body=50 header_body=50 measure=1 place=1 draw=1` trong 50 khung hình.
- **Slide 19, Baseline Profile.** Slide dẫn con số khoảng 30% của Android Developers. Demo C1 đo 12 lần mở mỗi trạng thái, và mức chênh trung vị "nằm trong độ dao động của phép đo". Slide 32 cũng kết luận như vậy với ShelfTap. Phần chắc chắn là trạng thái biên dịch đã đổi, không phải thời gian.
- **Slide 37, ảnh ở ô 512 × 384.** Slide ghi giảm 55 lần, demo B1 giảm 16 lần với cùng tấm ảnh. Mức 0,89 MB trên slide ứng với ảnh thu vừa khít ô. Demo chỉ thu theo lũy thừa của 2 nên ảnh ra lớn hơn ô (`size=1072x712`). Con số 16 lần trên slide 17 là của ảnh mẫu 2048 × 1536, cũng với `inSampleSize = 4`.

Có một chỗ demo khác với tài liệu Android chứ không khác slide. Tài liệu viết `inSampleSize` được làm tròn xuống lũy thừa của 2, nhưng B1 cho thấy trên Android 14 `inSampleSize = 3` ra ảnh 1429x949, tức chia đúng cho 3. Slide 17 chỉ dùng `inSampleSize = 4` nên không bị ảnh hưởng.

## Giới hạn của lần thử này

- Chưa thử trên Windows và chưa thử trên điện thoại thật. Mọi thời gian đo được là của máy ảo hoặc máy tính.
- E1 chạy trên máy ảo, nơi khóa Keystore chỉ được bảo vệ bằng phần mềm (`security_level=0(SOFTWARE)`). Đừng nói demo chứng minh khóa nằm trong phần cứng.
- E1 không trình diễn `FLAG_SECURE` và việc loại token khỏi bản sao lưu, dù slide 23 có nhắc. E2 không trình diễn bước xác thực lại (step-up) của slide 24.
- D2 và E2 dùng độ trễ giả, có in trong bằng chứng, để lỗi xảy ra ở mọi lần chạy.
- Ở D2, kho giả chỉ treo coroutine chứ không chặn luồng, nên cả hai bản đều không có nguy cơ ANR. Demo chứng minh phần debounce và hủy truy vấn; `Dispatchers.IO` chỉ tạo ra khác biệt khi truy vấn thật chặn luồng.

## Khi được hỏi "sao số không giống slide?"

"Slide 33 ghi 43 lần là số đo trên dữ liệu của ShelfTap. Demo này dùng 100.000 tên sản phẩm sinh ngẫu nhiên, trên máy khác, nên đo một thứ khác."

Hỏi về kích thước APK ở C1 thì dẫn số byte của .dex và số lớp. Cả hai bản APK đều chứa tấm ảnh của demo B1, R8 không thu nhỏ ảnh, nên tỉ lệ của cả tệp APK không cho thấy đúng phần R8 đã làm.

Riêng D1 có hai mức chênh, và cả hai đều đúng. Từ khóa "áo đen" gồm hai từ có ở rất nhiều sản phẩm nên FTS chỉ nhanh hơn LIKE vài lần. Từ khóa hiếm thì nhanh hơn rất nhiều, vì danh sách của nó chỉ có 6 dòng. Bước 6 trong phần BÊN TRONG của D1 giải thích và in số của chính lần chạy đó.

Thời gian đổi theo từng lần chạy. Thứ không đổi là cấu trúc: kế hoạch chạy, số dòng phải đọc, số byte, số đơn hàng. Phần KIỂM TRA chỉ dựa vào những thứ đó.

## Khi được hỏi "sao giới hạn cache lại là con số này?"

"Con số này do máy tính ra theo công thức của Android: đủ chứa hai cửa sổ ảnh, tức phần đang hiện và phần sắp cuộn tới, nhưng không quá 20% heap của app."

Trên máy ảo này, hai cửa sổ ảnh là 2 x 720 x 1280 x 4 = 7.372.800 byte, còn 20% heap là 192 x 1.048.576 x 20% = 40.265.318 byte. Demo lấy số nhỏ hơn. Máy có màn hình khác thì ra số khác; máy ít RAM (`isLowRamDevice`) thì dùng 12% thay cho 20%. Nguồn: [Android Developers](https://developer.android.com/topic/performance/memory/bitmaps), mục "Size memory caches to the active window and RAM tier".

Số 30 MB ở slide 18 chỉ là ví dụ (slide ghi "ví dụ 30 MB"), còn demo tính giới hạn cho đúng máy đang chạy.

## Khi không chạy được tại chỗ

Mở `evidence/<id>.txt`. Mỗi tệp là bản ghi đầy đủ của một lần chạy thật, có ngày giờ và tên máy ở đầu, chưa sửa tay.

D1 và E3 dùng container tên `optdemo-pg` và tự xóa khi xong, kể cả khi bấm Ctrl+C.
