# SCRIPT THUYẾT TRÌNH: TỐI ƯU GIAO DIỆN, BỘ NHỚ VÀ BẢO MẬT CHO ỨNG DỤNG ANDROID

Tổng thời lượng khoảng 25 phút: 18 phút nói, 7 phút demo, chưa tính hỏi đáp. Mỗi slide ghi thời lượng; chữ trong ngoặc vuông là thao tác, không đọc thành lời. Lời nói là gợi ý, nói theo cách của mình được, miễn giữ đúng con số. Bản cập nhật 15/12/2026: sửa số liệu theo dự án hiện tại (optimization/README.md, optimization/offline-search.md, optimization/ui-ux/measure/, security/EVIDENCE.md).

Cách kể: bài có một mạch duy nhất, "đo, đừng đoán". Mỗi kỹ thuật đi theo bốn nhịp: vấn đề người dùng thấy, cách làm, con số, và khi nào nó không có tác dụng. Số liệu đến từ hai nơi, nói rõ mỗi lần: ứng dụng thí nghiệm optlab (mỗi kỹ thuật tách riêng, đo A/B trên máy ảo cấu hình thấp) và ShelfTap thật (đo trên điện thoại Xiaomi và máy ảo). Slide 15 là điểm ngoặt của bài: hai nơi cho hai con số bộ nhớ rất khác nhau, và cả hai đều đúng.

Slide cần sửa trong tệp trình chiếu cho khớp bản này: 2 (đổi thành câu hỏi mở đầu và lộ trình), 6 (đổi tên "Phòng thí nghiệm và ngoài đời", nêu hai nguồn số liệu), 9 (thêm số cuộn của ShelfTap trên Xiaomi), 13 (thêm APK ShelfTap 3,2 MB), 15 (đổi tên, bảng RSS ẩn danh, RSS toàn phần và PSS), 16 (thêm tìm kiếm offline của ShelfTap), 17 (đổi tên "Chấm điểm", bảng bốn chỉ tiêu), 20 (ghim ba gốc Let's Encrypt), 21 (Luật 91/2025/QH15 và Nghị định 356/2025/NĐ-CP), 23 (ghi chú APK nay đã ký), 27 (đánh đổi thứ ba), 28 (kết luận mới). Các slide khác giữ nguyên.

## Slide 1. Tiêu đề
[Thời lượng: 20 giây]
Em chào thầy cô và các bạn. Em là [Tên sinh viên], lớp [Lớp]. Hôm nay em nói về ba thứ người dùng không bao giờ khen nhưng luôn nhận ra khi thiếu: ứng dụng mượt, nhẹ và an toàn.

## Slide 2. Một câu hỏi trước khi bắt đầu
[Thời lượng: 45 giây]
[Hỏi khán giả, giơ tay trước để làm mẫu.]
Ai ở đây từng xoá một ứng dụng chỉ vì nó giật, hay vì nó làm máy nóng và chậm? Em cũng vậy. Người dùng không viết báo cáo lỗi, họ chỉ bấm gỡ cài đặt.
Bài hôm nay đi theo đúng câu hỏi đó, trên ShelfTap, ứng dụng thư viện dùng NFC mà nhóm em xây. Đầu tiên là cách đo. Sau đó ba nhóm kỹ thuật: giao diện, bộ nhớ và tìm kiếm, rồi bảo mật. Cuối cùng là demo và những gì em chưa làm được.

## Slide 3. Bối cảnh
[Thời lượng: 40 giây]
Người đến thư viện không phải ai cũng có điện thoại đắt tiền. Để mượt, mỗi khung hình chỉ có khoảng 16 mili giây, và thiếu bộ nhớ thì hệ thống đóng ứng dụng.
Giật hình là lỗi hiệu năng hay gặp nhất: một nghiên cứu trên 70 lỗi hiệu năng của tám ứng dụng Android thấy 53 lỗi là giao diện bị giật. Còn bảo mật: một phân tích 15.000 ứng dụng thấy 5.511 ứng dụng mới phát hành vẫn kiểm tra chứng chỉ TLS sai. Ứng dụng thư viện giữ lịch sử đọc, nên không được nằm trong nhóm đó.

## Slide 4. Bốn mục tiêu đo được
[Thời lượng: 40 giây]
Dự án đặt bốn chỉ tiêu, đặt trước khi tối ưu, để không tự khen mình sau đó:
- Tìm trong 100.000 đầu sách, mỗi truy vấn dưới 50 ms.
- Cuộn danh mục có ảnh bìa ở 60 khung hình mỗi giây.
- Bộ nhớ khi duyệt dưới 150 MB.
- Chạm tag sách để mượn, có kết quả dưới 1 giây.
Hết bài, em sẽ quay lại bảng này và chấm từng dòng, kể cả dòng chưa đạt.

## Slide 5. ShelfTap là gì?
[Thời lượng: 35 giây]
ShelfTap có bốn phần: thẻ thư viện Java Card, tag NFC trên mỗi cuốn sách, ứng dụng thành viên viết bằng Kotlin và Jetpack Compose, và server Spring Boot với PostgreSQL. Từ ngày 15/12, server này chạy thật trên Internet.
Một câu cần nhớ: ứng dụng không quyết định gì cả. Nó chỉ yêu cầu, server quyết định. Câu này sẽ quay lại ở phần bảo mật.

## Slide 6. Phòng thí nghiệm và ngoài đời
[Thời lượng: 40 giây]
Số liệu trong bài đến từ hai nơi, và em sẽ luôn nói rõ số nào từ đâu.
Phòng thí nghiệm là ứng dụng optlab: mỗi màn hình cài một kỹ thuật theo hai cách, bản chưa tối ưu và bản đã sửa, rồi đo cạnh nhau. Nó trả lời câu hỏi "kỹ thuật này có tác dụng không".
Ngoài đời là ShelfTap thật, đo trên điện thoại Xiaomi và máy ảo. Nó trả lời câu hỏi khó hơn: "ứng dụng thật có đạt chỉ tiêu không". Hai câu trả lời không phải lúc nào cũng giống nhau.

## Slide 7. Cách đo
[Thời lượng: 45 giây]
Phòng thí nghiệm đo bằng Macrobenchmark: mỗi lần là một lần khởi động lạnh, có trace Perfetto, mỗi màn hình ít nhất 12 lần đo hợp lệ. Máy đo là máy ảo lowend34: Android 14, 2 nhân, 2 GB RAM, GPU giả lập bằng phần mềm, nên thời gian khung hình chỉ dùng để so sánh A với B, không phải con số tuyệt đối.
ShelfTap thật được đo bằng script đo khung hình chạy nhiều lượt xen kẽ trên điện thoại. Báo cáo là trung vị và khoảng dao động, không phải một lần chạy may mắn.

## Slide 8. Phần giao diện: ba pha của khung hình
[Thời lượng: 35 giây]
[Chuyển sang phần giao diện.]
Mỗi khung hình trong Compose đi qua ba pha: Composition chạy các hàm composable, Layout đo và xếp chỗ, Drawing vẽ ra màn hình. Mỗi kỹ thuật sau đây giảm tải cho một pha. Điều quan trọng: chi phí ở pha vẽ không làm tăng số lần recompose, nên công cụ đếm recompose sẽ không thấy nó. Phải nhìn thời gian khung hình.

## Slide 9. Danh sách dài
[Thời lượng: 55 giây]
Thí nghiệm thứ nhất: một danh sách 2.000 khoản vay. Bản chưa tối ưu dựng cả 2.000 dòng. Bản đã sửa dùng LazyColumn, chỉ dựng dòng nhìn thấy, mỗi dòng có key ổn định.
Kết quả trên optlab: mở màn hình và vuốt sáu lần, chỉ 31 dòng được dựng trên tổng 2.000. Màn hình hiện sau 573,1 ms. CPU mỗi khung ở phân vị 90 là 5,912 ms, khoảng một phần ba ngân sách, và chỉ 1,255% khung bị chậm.
Ngoài đời, ShelfTap cuộn danh sách 100.000 sách trên Xiaomi: 0,02% khung giật, phân vị 90 là 13 ms. Cột màu cam là điểm còn yếu: phân vị 99 của optlab là 18,21 ms, hơi vượt ngân sách.

## Slide 10. Key và contentType
[Thời lượng: 35 giây]
Key giúp Compose giữ đúng trạng thái từng dòng khi danh sách thay đổi; contentType cho phép tái sử dụng giữa các dòng cùng loại. Nói thẳng: kịch bản đo chỉ cuộn, nên chưa thấy tác dụng chính của key. Trong ShelfTap, key cần nhất ở danh sách đặt trước, nơi thành viên huỷ từng mục.

## Slide 11. Hiệu ứng trên lưới catalogue
[Thời lượng: 35 giây]
Một bóng đổ đẹp trên mỗi thẻ sách thì rẻ khi có một thẻ, nhưng đắt khi có 200 thẻ. Quy tắc của lưới: thẻ phẳng, bóng không quá 2 dp, không gradient. Hiệu ứng lớn chỉ dùng ở màn chi tiết, nơi chỉ có một cuốn sách. Trên optlab, thẻ phẳng giảm thời gian CPU mỗi khung khoảng một phần năm ở phân vị 90.

## Slide 12. Ổn định kiểu
[Thời lượng: 45 giây]
Thí nghiệm này hơi lừa: màn hình cha cập nhật 10 lần mỗi giây, bên trong có 300 khoản vay. Nếu Compose không biết dữ liệu dòng có đổi hay không, nó chạy lại cả 300 dòng mỗi lần cha đổi.
Cách sửa như đoạn mã bên phải: bọc danh sách trong lớp @Immutable, đưa formatter và phép lọc vào remember. Kết quả: cha cập nhật 74 lần, nhưng thân dòng chỉ chạy 300 lần, tức mỗi dòng đúng một lần. CPU mỗi khung ở phân vị 90 là 9,802 ms.

## Slide 13. Khởi động: R8 và Baseline Profile
[Thời lượng: 40 giây]
R8 thu gọn và làm rối mã, xoá tài nguyên thừa: APK của optlab còn 2,384 MB. Baseline Profile là 18.151 dòng luật báo cho Android biết phương thức nào nên biên dịch trước. Với cả hai, optlab khởi động lạnh tới khung đầu trong 434,8 ms.
ShelfTap thật dùng cùng hai kỹ thuật; bản phát hành đang tải được từ server demo nặng 3,2 MB. Mẹo thực tế: R8 làm hỏng một thư viện thì thêm keep rule cho đúng lớp đó, đừng tắt R8.

## Slide 14. Ảnh bìa
[Thời lượng: 50 giây]
[Chuyển sang phần bộ nhớ.]
Ảnh bìa là thứ ngốn bộ nhớ nhất. Bitmap tốn 4 byte cho mỗi điểm ảnh, không quan tâm tệp JPEG nhỏ cỡ nào. Ảnh thử nghiệm là 1500 nhân 2250, trong khi ô hiển thị chỉ 150 nhân 210 dp.
Bản chưa tối ưu giải mã nguyên ảnh: 15 ảnh bìa ngốn 203 MB. Bản đã sửa dùng Coil, giải mã đúng kích thước ô, ngoài luồng chính: còn 6,2 MB. Giảm 97%. Bộ nhớ ẩn danh cực đại giảm từ 180 xuống 60 MB.

## Slide 15. Bộ nhớ: con số nào mới đúng?
[Thời lượng: 70 giây]
Đến đây có vẻ đẹp: ba màn hình thí nghiệm đều dưới 150 MB, cao nhất 60,2 MB. Nhưng khi đo ShelfTap thật trên Xiaomi, cuộn danh sách 100.000 sách, 45 lượt đo, con số là 228 đến 244 MB. Vượt chỉ tiêu. Vậy cái nào sai?
Không cái nào sai, chúng đo hai thứ khác nhau. Số thí nghiệm là RSS ẩn danh: chỉ phần bộ nhớ riêng của ứng dụng, chưa tính khoảng 80 MB thư viện hệ thống được nạp từ tệp. Số trên Xiaomi là RSS toàn phần: tính cả thư viện dùng chung với các ứng dụng khác. Nếu chia đều phần dùng chung, gọi là PSS, ShelfTap dùng 89 đến 107 MB.
Bài học em rút ra: chỉ tiêu "dưới 150 MB" chưa nói đo bằng gì, nên hiện chưa thể nói đạt. Dự án đang ghi là chưa đạt, cho tới khi nhóm chốt cách đo.

## Slide 16. Tìm kiếm 100.000 sách
[Thời lượng: 60 giây]
Tìm kiếm dùng chỉ mục toàn văn FTS4 của SQLite, chỉ mục tiền tố 2 và 3 ký tự, khớp theo đầu từ.
Trong phòng thí nghiệm: debounce 200 ms và mapLatest huỷ truy vấn cũ. Gõ "silent river", 12 phím chỉ tạo 8 truy vấn, chậm nhất 37 ms.
Ngoài đời, tuần này ShelfTap có tìm kiếm offline thật: ứng dụng tải bản sao danh mục về máy, bỏ dấu tiếng Việt khi lập chỉ mục, nên gõ "nguyen" vẫn ra "Nguyễn". 300 truy vấn trên 100.000 sách: phân vị 95 là 5,02 ms. Nhưng đó là máy ảo trên máy tính, nhanh hơn điện thoại giá rẻ, nên chưa phải số cuối.
Cột màu cam vẫn là điểm yếu của optlab: khi đang gõ, CPU mỗi khung ở phân vị 90 là 34,22 ms. Truy vấn đã nhanh, chậm là ở việc vẽ lại danh sách kết quả.

## Slide 17. Chấm điểm
[Thời lượng: 40 giây]
Quay lại bốn chỉ tiêu, chấm thật.
- Cuộn danh sách: đạt. ShelfTap trên Xiaomi giật 0,02%, phân vị 90 là 13 ms.
- Tìm kiếm: đạt trên máy ảo, 5,02 ms so với 50 ms; chưa đo trên điện thoại giá rẻ.
- Bộ nhớ: chưa kết luận được, như slide 15.
- Chạm tag dưới 1 giây: chưa đo.
Hai đạt, một chưa rõ, một chưa đo. Em giữ nguyên bảng này vì nó là danh sách việc tiếp theo.

## Slide 18. Mô hình đe dọa
[Thời lượng: 45 giây]
[Chuyển sang phần bảo mật.]
Trước khi chọn kỹ thuật bảo mật, phải hỏi: ứng dụng chống lại ai? Với ShelfTap có năm người: người nhặt được điện thoại, kẻ ngồi cùng Wi-Fi công cộng, ứng dụng khác trên máy, người dịch ngược APK, và chính thành viên muốn sửa app để tự cho mình mượn sách.
Người cuối cùng là lý do của câu ở slide 5: app chỉ yêu cầu, server quyết định trong một giao dịch, cổng an ninh hỏi server chứ không hỏi điện thoại. Sửa app thì có một app khác, nhưng không có thêm quyền nào.

## Slide 19. Lưu token
[Thời lượng: 45 giây]
ShelfTap có hai loại token. Access token sống 15 phút và chỉ nằm trong RAM. Refresh token phải lưu lâu, nên được mã hoá AES-256-GCM bằng khoá sinh trong Android Keystore, không xuất ra được, dùng StrongBox nếu máy có. Bật khoá sinh trắc thì mỗi lần dùng khoá phải quét vân tay.
Ở server, refresh token đổi mới mỗi lần dùng và chỉ lưu bản băm SHA-256. Ai dùng lại token cũ, server biết có hai người cầm cùng một token, và thu hồi cả chuỗi.

## Slide 20. Giao tiếp mạng
[Thời lượng: 40 giây]
Ba lớp. Một: chỉ TLS, cấm cleartext ở cả manifest, network security config và OkHttp. Hai: chứng chỉ của server phát triển chỉ được tin ở bản debug, qua debug-overrides. Ba: bản phát hành ghim ba gốc chứng chỉ của Let's Encrypt, và thiếu pin thì bản phát hành không build được.
Vì sao ghim gốc mà không ghim khoá của server? Vì chứng chỉ Let's Encrypt chỉ sống 90 ngày; ghim khoá server thì lần đổi khoá tiếp theo, mọi app đã cài sẽ mất kết nối.

## Slide 21. Nền tảng và quyền riêng tư
[Thời lượng: 40 giây]
Nền tảng: chỉ activity khởi động được export, tắt sao lưu, NFC chỉ đọc khi màn hình đọc tag đang mở. FLAG_SECURE chặn chụp màn hình: ba ảnh bên dưới là màn hình thật, ảnh chụp màn hình chỉ ra khung đen, và ảnh thu nhỏ trong danh sách ứng dụng gần đây để trống.
Quyền riêng tư: lịch sử đọc được bảo vệ ở mức dữ liệu nhạy cảm, theo Luật 91/2025/QH15 và Nghị định 356/2025/NĐ-CP. Thành viên tắt được lịch sử, sau 365 ngày tên bị gỡ khỏi khoản mượn đã trả, và đăng nhập bằng thẻ không xem được lịch sử.

## Slide 22. Bảo mật bằng con số
[Thời lượng: 30 giây]
Gom lại thành con số: access token 15 phút; nonce đăng nhập bằng thẻ 32 byte, dùng một lần, hết hạn sau 60 giây; khoá RSA-2048 không rời chip. Ở server: sai 5 lần thì khoá 15 phút, mỗi IP tối đa 20 lần đăng nhập mỗi phút, mật khẩu băm Argon2id, sai mật khẩu và email không tồn tại trả cùng một lỗi.

## Slide 23. MobSF
[Thời lượng: 45 giây]
Để có góc nhìn độc lập, em chạy MobSF 4.6.9 và JADX trên APK release, rồi kiểm tra tay từng cảnh báo. MobSF đưa ra 6 cảnh báo. Đoán xem mấy cái đúng? Chỉ một: minSdk 26, và đó là lựa chọn có chủ ý để hỗ trợ máy cũ.
Năm cái còn lại sai: tin CA hệ thống là cấu hình được khuyến nghị; ba cảnh báo nằm trong mã thư viện; còn "APK chưa ký" thì nay CI đã ký bản phát hành bằng khoá thật.
Bài học: số cảnh báo không phải điểm bảo mật. Lỗi logic như ai quyết định cho mượn, công cụ quét tĩnh không thấy.

## Slide 24. Demo 1: giao diện
[Thời lượng: 2 phút 30 giây]
[Chuyển sang phần demo. Mở máy ảo hoặc video P09c-B-scroll.mp4.]
Bây giờ em demo trên ứng dụng thí nghiệm optlab, trên cùng máy ảo cấu hình thấp.
[Chạy lệnh: adb shell am start -W -n shelftap.optlab/.MainActivity --es factor P09c]
Mọi người nhìn dòng TotalTime: màn hình 2.000 khoản vay hiện sau khoảng nửa giây.
[Bật "Profile HWUI rendering" trong tuỳ chọn nhà phát triển, vuốt nhanh nhiều lần.]
Các cột nằm dưới vạch ngang 16 ms. Thỉnh thoảng có một cột vượt vạch: đó là phân vị 99 em nói ở slide 9. Em không giấu nó.
[Chạy lệnh với --es factor P08c, vuốt lưới catalogue.]
Đây là lưới catalogue với thẻ phẳng.
[Nếu máy ảo không ổn định: chiếu hai video quay sẵn, mỗi video 14 giây.]

## Slide 25. Demo 2: bộ nhớ và tìm kiếm
[Thời lượng: 2 phút 30 giây]
[Mở Android Studio, gắn Memory Profiler vào tiến trình shelftap.optlab. Không có Android Studio thì chiếu biểu đồ bên trái.]
[Chạy với --es factor P06c, vuốt 6 lần.]
Nhìn đường bộ nhớ: tăng ở vài ảnh đầu khi Coil giải mã và đưa vào bộ nhớ đệm, rồi gần như phẳng dù tiếp tục cuộn.
[Chạy với --es factor P13c, gõ "silent river".]
Đây là tìm kiếm trên 100.000 sách. Kết quả hiện ngay khi gõ, mỗi truy vấn khoảng 11 ms. Nhưng để ý sẽ thấy hơi khựng khi danh sách kết quả đổi: đó là cột màu cam ở slide 16, chi phí vẽ lại, không phải truy vấn.
[Tuỳ chọn, chỉ làm nếu đã tập trước trên điện thoại: mở ShelfTap, bật chế độ máy bay, bấm "Tìm sách khi không có mạng", gõ một tên sách không dấu.]
Và đây là ShelfTap thật, đang không có mạng, vẫn tìm được sách.

## Slide 26. Demo 3: bảo mật trong ứng dụng
[Thời lượng: 2 phút]
[Mở ứng dụng ShelfTap. Nhấn tổ hợp chụp màn hình.]
Thứ nhất, FLAG_SECURE: hệ thống báo không chụp được. Mở danh sách ứng dụng gần đây: ảnh thu nhỏ của ShelfTap trống.
[Nếu có thẻ thật: chạm thẻ vào điện thoại. Nếu không: chạy bài kiểm thử dùng jCardSim.]
Thứ hai, đăng nhập bằng thẻ: server gửi một nonce 32 byte, thẻ ký bằng khoá RSA không rời chip. Không có mật khẩu nào đi qua điện thoại.
[Trên bản debug: adb shell run-as shelftap.android cat files/datastore/shelftap.preferences_pb]
Thứ ba, tệp lưu refresh token chỉ chứa bản mã. Bản release không cho run-as, nên lệnh này còn không chạy được.

## Slide 27. Thảo luận
[Thời lượng: 55 giây]
[Chuyển sang phần cuối.]
Còn ba điểm yếu, đều có số: khung hình khi gõ tìm kiếm, phân vị 90 là 34,22 ms; phân vị 99 của danh sách dài, 18,21 ms; và chỉ tiêu bộ nhớ chưa có định nghĩa đo.
Ba đánh đổi em chấp nhận: tìm theo đầu từ thay vì chuỗi con, vì nhanh hơn và hợp cách tra tên sách; minSdk 26 để hỗ trợ máy cũ; ghim gốc Let's Encrypt thay vì khoá server, để đổi chứng chỉ không làm app mất kết nối.
Và một điều em thấy thú vị: hiệu năng và bảo mật hay đi cùng nhau. R8 vừa làm APK nhỏ vừa làm rối mã. NFC chỉ bật khi cần vừa nhẹ vừa an toàn. Server quyết định vừa làm luồng mượn chỉ còn một yêu cầu, vừa khiến sửa app trở nên vô ích.

## Slide 28. Kết luận
[Thời lượng: 40 giây]
Quay lại câu hỏi đầu bài: vì sao người dùng xoá một ứng dụng? Vì nó giật, nặng, hoặc làm họ mất dữ liệu. Với ShelfTap: cuộn mượt đã đo trên điện thoại thật, tìm kiếm nhanh hơn chỉ tiêu mười lần trên máy ảo, bộ nhớ còn phải chốt cách đo, và token, mạng, màn hình đều có lớp bảo vệ.
Nếu chỉ nhớ một câu: tối ưu bắt đầu bằng một chỉ tiêu đo được, và kết thúc bằng một con số, không phải bằng cảm giác.

## Slide 29. Cảm ơn
[Thời lượng: 10 giây, sau đó hỏi đáp]
Em cảm ơn thầy cô và các bạn đã lắng nghe. Em xin nhận câu hỏi.

## Câu hỏi dự kiến và gợi ý trả lời
**Vì sao số bộ nhớ ở phòng thí nghiệm và trên Xiaomi khác nhau nhiều vậy?** Hai thiết bị và hai cách đo. Phòng thí nghiệm đo RSS ẩn danh, chỉ phần bộ nhớ riêng của ứng dụng; Xiaomi đo RSS toàn phần, tính cả thư viện dùng chung. Chia đều phần dùng chung (PSS) thì ShelfTap dùng 89 đến 107 MB. Nhóm cần chốt chỉ tiêu 150 MB đo bằng PSS hay RSS.
**Vì sao đo trên máy ảo mà không đo trên điện thoại thật?** Máy ảo cho phép ai cũng dựng lại đúng cấu hình 2 nhân, 2 GB và chạy lại phép đo. Đổi lại, GPU của máy ảo là phần mềm, nên thời gian khung hình tuyệt đối không đáng tin. Vì vậy phần cuộn của ShelfTap được đo lại trên điện thoại Xiaomi; tìm kiếm thì chưa.
**Key có làm danh sách nhanh hơn không?** Với danh sách chỉ cuộn thì gần như không. Key có tác dụng khi danh sách thay đổi: chèn, xoá, đổi chỗ.
**Màn hình tìm kiếm sẽ sửa thế nào?** Truy vấn đã nhanh. Việc cần làm là giảm vẽ lại: giữ các dòng kết quả không đổi giữa hai lần truy vấn nhờ key, dùng Paging để chỉ tải trang đang xem, rồi đo lại.
**Vì sao không dùng thư viện security-crypto?** EncryptedSharedPreferences đã ngừng phát triển. ShelfTap dùng thẳng Android Keystore với AES-256-GCM, ít phụ thuộc hơn và tự kiểm soát việc yêu cầu sinh trắc học.
**Ghim chứng chỉ có rủi ro gì?** Ghim sai thì app mất kết nối. Vì vậy ShelfTap ghim ba gốc của Let's Encrypt chứ không ghim khoá server, và bản phát hành thiếu hai pin thì không build được. Đổi lại, app tin mọi chứng chỉ Let's Encrypt của tên miền.
**Nếu ai đó dịch ngược và sửa app thì sao?** Họ đọc được mã nhưng không có bí mật nào để lấy, vì app không giữ mật khẩu tag hay khoá dùng chung. Họ sửa được app nhưng không tự mượn được sách, vì server và cổng an ninh mới là nơi quyết định.
