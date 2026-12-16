# Kịch bản: tối ưu ứng dụng Android ShelfTap

Lời nói cho từng slide của `out/ToiUu-ShelfTap.pptx`. File này là nguồn của tiêu đề, thời lượng và ghi chú người trình bày; sửa ở đây rồi chạy `python3 optimization/presentation/build.py`. Bố cục slide nằm trong `build.py`, bảng kỹ thuật nằm trong `ky-thuat.tsv`.

- **Lời nói** đọc thành lời, khoảng 120 từ mỗi phút. Nói theo cách của mình cũng được, miễn giữ đúng con số.
- **Thao tác** là việc làm trên máy, không đọc.
- **Nguồn** là nơi lấy con số, để trả lời khi được hỏi. Đường dẫn tính từ `optimization/` hoặc từ mã Android.

## Slide 1. ShelfTap: 34 việc để app nhẹ hơn · 0:25

**Lời nói.** Em chào thầy cô và các bạn. ShelfTap là app thư viện: tìm sách, rồi chạm điện thoại vào sách để mượn. Hôm nay nhóm em kể ba chuyện: đã làm gì cho app nhẹ hơn, việc nào đo được là có ích, và việc nào không.

**Thao tác.** Mở slide bìa.

**Nguồn.** Số 34 do build.py đếm từ ky-thuat.tsv.

## Slide 2. Bốn mục tiêu, ba cái đã có số · 0:55

**Lời nói.** Nhóm đặt bốn mục tiêu ngay từ đầu. Tìm sách không cần mạng, trong một trăm nghìn cuốn, dưới năm mươi mili giây: đo được năm mili giây. Cuộn danh mục mượt: chỉ hai phần vạn số khung hình bị trễ. Bộ nhớ dưới một trăm năm mươi megabyte: đo được từ bảy mươi tám đến một trăm linh bảy.

Mục tiêu thứ tư, chạm sách để mượn dưới một giây, nhóm chưa đo. Và phải nói luôn: ba con số này đo trên emulator và trên một máy Xiaomi mạnh, chưa phải máy giá rẻ. Thầy cô giữ giúp em điều đó trong đầu suốt bài.

**Thao tác.** Chỉ từng ô theo thứ tự. Dừng ở ô màu xám.

**Nguồn.** offline-search.md (p95 5,02 ms, emulator test34, bản debug, 1 lần chạy); ui-ux/measure/results-xiaomi-now (giật 0,02%, PSS 78,4 đến 106,9 MB, 5 lượt, 4 kịch bản).

## Slide 3. 34 kỹ thuật, xếp theo sáu chủ đề của môn · 0:45

**Lời nói.** Nhóm đi qua toàn bộ mã nguồn và đếm được ba mươi bốn kỹ thuật, xếp theo đúng sáu chủ đề của môn. Nhiều nhất là giao diện. Sau đó là lập lịch, bộ nhớ và tính toán.

Mỗi kỹ thuật có một nhãn: đo có lợi, đo mà không khác, đo chi phí, có kiểm thử, hoặc chưa đo. Bảng đầy đủ kèm tên file nằm ở ba slide cuối. Bây giờ em chỉ kể những cái đáng kể.

**Thao tác.** Không đọc từng ô.

**Nguồn.** ky-thuat.tsv; build.py đếm số kỹ thuật mỗi chủ đề và kiểm tra từng file có tồn tại.

## Slide 4. Đo thế nào để không tự lừa mình · 0:50

**Lời nói.** Trước khi nói con số, em nói cách đo. Bản debug chậm hơn bản thật rất nhiều. Cùng thao tác mở sách, bản debug mất tới một trăm hai mươi lăm mili giây mỗi khung ở phân vị chín mươi, bản đo chỉ mười hai đến mười sáu.

Nên nhóm làm riêng một kiểu build để đo, giống bản phát hành. Các phép so chính chạy năm lượt mỗi bản, xen kẽ nhau. Chỉ khi hai khoảng kết quả không chồng lên nhau, nhóm mới dám nói cái này nhanh hơn cái kia.

**Thao tác.** Chỉ lần lượt bốn bước.

**Nguồn.** log/opt-ui-ux.md mục 2026-11-25 02:30 (debug p90 125/85/61/53 ms ở bốn đoạn; measure 12–16 ms); ui-ux/measure/README.md. Câu "phân vị 90": 90% số khung nhanh hơn mức này.

## Slide 5. Cuộn bớt khựng nhờ hai việc nhỏ · 1:10

**Lời nói.** Chuyện đầu tiên: cuộn trang chủ bị khựng. Ai cũng đoán là do một trăm nghìn cuốn sách. Không phải. App chỉ tải hai mươi cuốn mỗi trang và chỉ dựng những hàng đang hiện.

Thủ phạm là ảnh bìa hỏng. Cứ mỗi thẻ sách cuộn vào màn hình, app lại xin một tấm ảnh không bao giờ tải được. Nhóm sửa hai chỗ. Một, địa chỉ nào đã lỗi thì nhớ lại, không xin nữa. Hai, dựng sẵn các hàng sắp tới, trước khi ngón tay cuộn đến.

Kết quả: khung giật từ khoảng bảy phần trăm xuống còn một phẩy rưỡi đến hai phẩy bảy. Thời gian khung giảm chừng bốn mươi phần trăm. Số này đo trên bản debug, và đo chung cả hai việc, nên em không nói được việc nào góp bao nhiêu.

**Thao tác.** Chỉ hai cặp số lớn.

**Nguồn.** log/opt-ui-ux.md mục 2026-11-24 21:35 (Xiaomi, Android 17, bản debug, 3 và 2 lượt xen kẽ). Giật 7,0–7,2% xuống 1,5–2,7%; p90 53–57 xuống 29–36 ms. Mã: PreparedList.kt, CatalogScreens.kt (failedCovers).

## Slide 6. Mở sách ngay, không chờ server · 1:00

**Lời nói.** Chuyện thứ hai: mở một cuốn sách. Trước đây chạm vào sách là thấy khung xương, chờ server trả lời, rồi app dựng cả trang đúng lúc trang đang trượt vào. Nên mới khựng.

Nhưng danh sách đã biết sẵn tên sách, tác giả, bìa và số bản còn. Vậy thì dựng trang luôn từ đó. Server trả lời sau, app chỉ điền nốt phần còn thiếu.

Cùng với vài sửa đổi khác của trang này, khung giật giảm từ một phẩy rưỡi phần trăm xuống dưới một phần trăm, thời gian khung từ mười hai đến mười sáu xuống tám đến chín mili giây.

**Thao tác.** Chỉ hàng trên, rồi hàng dưới của sơ đồ.

**Nguồn.** log/opt-ui-ux.md mục 2026-11-25 00:10, 02:30 và 08:00. 1,5–1,6% xuống 0,35–0,82%; p90 12–16 xuống 8–9 ms; p99 29–44 xuống 13–15 ms. Hai lần đo khác thời điểm và gộp nhiều thay đổi: không được nói toàn bộ là nhờ một việc. Mã: Repository.seenTitle, TitleViewModel.

## Slide 7. Hoạt ảnh chỉ chạy ở khâu vẽ · 1:05

**Lời nói.** Mỗi khung hình trong Jetpack Compose đi qua ba khâu: dựng, đo và vẽ. Khâu dựng thường là khâu đắt. Nếu một hoạt ảnh làm cả trang dựng lại sáu mươi lần mỗi giây, máy yếu sẽ chịu không nổi.

Nên quy tắc của nhóm là: hoạt ảnh chỉ được đụng tới khâu vẽ, tức là độ mờ, vị trí, tỉ lệ. Nút co lại khi nhấn, hàng sách trồi lên, icon biến hình, đều đi đường này.

Riêng icon, phần tính toán lò xo phức tạp được làm từ lúc build. Lúc chạy, app chỉ pha trộn những khung có sẵn vào một mảng dùng lại, không tạo rác. Và khi xoay hay gập máy, màn hình không bị hủy rồi tạo lại. Những việc này nhóm làm theo nguyên tắc, chưa tách ra đo riêng.

**Thao tác.** Chỉ mũi tên vòng ở khâu vẽ.

**Nguồn.** ui/theme/Motion.kt (quy tắc), MotionModifiers.kt, icons/MorphIcon.kt, app/tools/icon-morph/generate.mjs, AndroidManifest.xml (configChanges). Ngoại lệ: nút nổi đổi kích thước ở khâu đo.

## Slide 8. Máy yếu thì bớt hiệu ứng · 0:55

**Lời nói.** Không phải máy nào cũng nên vẽ giống nhau. App chia ba tầng. Android mười bảy trở lên có kính mờ ở hai đầu trang. Android mười hai đến mười sáu chỉ mờ phía sau menu. Máy cũ hơn, máy ít RAM, hoặc bất kỳ máy nào đang bật tiết kiệm pin, thì không mờ, và gần như không chuyển động.

Điểm hay là app theo dõi liên tục. Người dùng vừa bật tiết kiệm pin là app tự hạ xuống tầng nhẹ ngay, không cần mở lại.

**Thao tác.** Nếu có điện thoại: bật tiết kiệm pin, mở menu để thấy khác biệt. Tập trước một lần.

**Nguồn.** ui/theme/EffectTier.kt; EffectTierTest có 6 test. Chưa đo trên máy yếu thật.

## Slide 9. Kính đẹp, nhưng có giá · 1:05

**Lời nói.** Đây là cái giá của kính. Cùng một thao tác cuộn, không có kính là năm mili giây, có kính ở đỉnh trang là tám đến chín. Hai khoảng không chồng nhau, nên chênh lệch này là thật: ba đến bốn mili giây mỗi khung.

Thêm kính ở chân trang thì tốn chừng hai mili giây nữa. Ngân sách của một khung ở sáu mươi hình mỗi giây là mười sáu phẩy bảy. Phần lớn khung vẫn nằm trong, nhưng một phần trăm chậm nhất ở trang chủ đã chạm mười bảy, mười tám.

Nhóm biết cái giá đó và chọn giữ, nhưng khoanh lại: chỉ máy tầng đầy đủ, không dùng khi xoay ngang, và không bao giờ làm mờ từng hàng trong danh sách.

**Thao tác.** Chỉ hai cặp cột.

**Nguồn.** ui-ux/measure/results-xiaomi-haze và results-xiaomi-foot (bản measure, 5 lượt xen kẽ). p90 trang chủ 5 so với 8, danh sách 5 so với 9. Dải dưới: 9 so với 11 và 12 so với 14 (khoảng chồng hoặc chạm nhau). p99 trang chủ khi có cả hai dải: 17–18 ms.

## Slide 10. Chỉ giữ trong máy thứ đang cần · 0:55

**Lời nói.** Sang bộ nhớ. Nguyên tắc chỉ có một: không giữ thứ chưa cần.

Server có hơn một trăm nghìn đầu sách, app tải từng trang hai mươi cuốn. Sách vừa xem được nhớ lại để mở cho nhanh, nhưng tối đa hai trăm cuốn, cuốn cũ tự bị đẩy ra. Khi tải bản cập nhật, app đọc từng mẩu mười sáu kilobyte, ghi thẳng ra đĩa, không nạp cả file vào RAM.

Kho sách và bộ gợi ý chỉ được tạo khi có người dùng tới. Mọi kết nối mạng dùng chung một client gốc, nên chung luôn bể kết nối.

**Nguồn.** Repository.kt (PAGE_SIZE 20, SEEN_MAX 200), ApkDownloader.kt (BUFFER_BYTES 16 KB), AppContainer.kt (by lazy, baseClient.newBuilder). 100.013 là số đầu sách của server dev lúc đo.

## Slide 11. Ảnh: tải ít, vẽ nhiều bằng mã · 0:45

**Lời nói.** Ảnh thường là thứ ngốn bộ nhớ nhất. Bìa thật được tải qua thư viện Coil, có bộ đệm, và chỉ giải mã đúng cỡ khung hiển thị.

Sách chưa có ảnh thì app tự vẽ bìa: một màu nền và tên sách. Icon cũng vẽ từ nét. Trong gói cài đặt không có một tấm ảnh bitmap nào. Phông chữ chỉ một file cho mọi độ đậm.

Nói thật: dữ liệu lúc đo chưa có ảnh bìa, nên chi phí giải mã ảnh nhóm chưa có số.

**Thao tác.** Chỉ ảnh chụp: các bìa này đều vẽ bằng mã.

**Nguồn.** ShelfTapApp.newImageLoader, Glass.kt (TextCover), MorphIcon.kt (LucideIcon), res/font/nunito.ttf 276.932 byte. Đệm và giải mã theo cỡ là mặc định của Coil 3, nhóm không tự viết.

## Slide 12. Bộ nhớ: dưới 150 MB, nếu đọc đúng số · 0:50

**Lời nói.** Bộ nhớ đo được cao nhất là một trăm linh bảy megabyte, khi cuộn danh sách dài. Dưới mức một trăm năm mươi.

Nhưng trong tài liệu của nhóm có một con số khác: hơn hai trăm. Cả hai đều đúng. Số lớn là RSS, tính trọn cả thư viện mà mọi app trên máy cùng dùng. Số nhỏ là PSS, phần dùng chung được chia đều cho các app. Muốn biết app của mình tốn bao nhiêu, nên đọc PSS.

**Thao tác.** Chỉ vạch 150 MB.

**Nguồn.** results-xiaomi-now/results.tsv, trung vị 5 lượt: trang chủ 79, menu 88, mở sách 91, danh sách 105 MB; lớn nhất 106,9. RSS trung vị 215 đến 242 MB.

## Slide 13. Tìm sách khi mất mạng · 1:10

**Lời nói.** Đây là phần nhóm thích nhất. Một trăm nghìn cuốn sách nằm ngay trong máy, tìm được khi không có mạng.

Giả sử em gõ "Đường Kách", gõ dở. Bước một: bỏ dấu, chữ đ thành d, viết thường. Sách cũng đã được bỏ dấu y như vậy từ lúc nạp, nên lúc tìm không phải làm lại. Bước hai: hỏi chỉ mục toàn văn của SQLite, từ nào bắt đầu bằng "duong" và "kach". Chỉ mục này giống mục lục cuối sách: tra thẳng tới trang, không đọc từ đầu.

Bước ba: đủ năm mươi cuốn thì dừng. Bước bốn: sách khớp ngay ở tên đứng trước.

Chỉ mục còn làm sẵn cho hai và ba chữ cái đầu, vì người ta hay gõ dở.

**Thao tác.** Nếu đã tập trước: bật chế độ máy bay, mở Danh mục, gõ "dế mèn". Nếu chưa tập thì bỏ qua.

**Nguồn.** catalog/Fold.kt, OfflineCatalog.kt (fts4, content="", prefix="2,3", LIMIT 50), offline-search.md. Android có FTS4, không có FTS5.

## Slide 14. Vì sao phải có chỉ mục · 1:00

**Lời nói.** Có cần chỉ mục không, hay cứ quét hết một trăm nghìn dòng? Nhóm thử cả hai trên laptop, cùng dữ liệu, cùng câu hỏi. Quét hết: ba mươi hai mili giây. Có chỉ mục: chưa tới một. Nhanh hơn khoảng bốn mươi lần.

Laptop đã mất ba mươi hai mili giây thì điện thoại rẻ tiền khó giữ được mức năm mươi. Đó là lý do phải có chỉ mục.

Còn con số của chính app, chạy trên emulator: một nửa số lần tìm dưới bốn mili giây, chín mươi lăm phần trăm dưới năm phẩy một, chậm nhất tám phẩy hai.

**Thao tác.** Chỉ biểu đồ trước, ô số sau.

**Nguồn.** optimization/presentation/fts_vs_scan.py, 3 lần chạy lúc máy rảnh: p95 LIKE 32,07/32,34/34,40 ms; FTS4 0,75/0,77/0,76 ms. Chỉ so hai cách với nhau, không phải số của điện thoại. Emulator: p50 3,88, p95 5,02, max 8,24 ms, 300 truy vấn.

## Slide 15. Nạp danh mục mới, bản cũ vẫn dùng được · 0:45

**Lời nói.** Danh mục thay đổi thì app phải nạp lại. Nạp một trăm nghìn cuốn mất khoảng ba mươi tư giây trên bản debug, nên không thể bắt người dùng chờ.

App nạp từng khối năm nghìn cuốn vào bảng tạm. Nạp xong hết mới đổi tên bảng, trong một giao dịch. Trong lúc đó người dùng vẫn tìm trên bản cũ. Mất mạng giữa chừng thì bản cũ còn nguyên.

**Nguồn.** OfflineCatalog.kt (stage, commit, setWriteAheadLoggingEnabled), CatalogSync.kt; offline-search.md (33,9 s, 26,0 MB). Test: OfflineCatalogTest, CatalogSyncTest.

## Slide 16. Luồng chính chỉ để vẽ · 0:50

**Lời nói.** Luồng chính là luồng vẽ màn hình. Bắt nó làm việc khác là giật. Nên đọc cơ sở dữ liệu và kho khóa sang luồng IO. Vẽ mã QR và kiểm tra thiết bị sang luồng tính toán.

Có một cái bẫy nữa: nhiều yêu cầu cùng hết hạn đăng nhập một lúc. Nếu cái nào cũng tự xin phiên mới thì server nhận cả loạt. App dùng một ổ khóa: cái đầu tiên đi xin, những cái sau dùng chung kết quả.

**Nguồn.** OfflineCatalog.find (Dispatchers.IO), WalletScreen.kt (encodeQrBitmap ở Default), Common.kt (IntegrityBanner), SessionManager.refreshLock; AuthRefreshTest: anotherCallsFreshTokenIsReusedWithoutASecondRefresh.

## Slide 17. Việc nền: đúng lúc, đúng điều kiện · 1:00

**Lời nói.** Việc chạy nền là nơi app dễ ăn pin nhất. Bảng này là những việc nền và việc lặp của ShelfTap.

Đồng bộ danh mục mỗi ngày một lần, chỉ khi có mạng không tính phí và pin không yếu. Báo sách đặt trước đã về thì mười lăm phút hỏi một lần, và chỉ khi người dùng bật. Nhắc hạn trả thì tính ngay trên máy rồi đặt báo thức, không cần server đánh thức điện thoại.

Những việc chỉ có ích khi đang nhìn màn hình, như hỏi trạng thái mã QR hay bật đầu đọc NFC, thì rời màn là dừng. Lượng pin tiết kiệm được nhóm chưa đo.

**Thao tác.** Không đọc cả bảng.

**Nguồn.** CatalogSyncWorker.schedule, ReservationReadyMonitor.kt (15 phút), DueNotification.kt (setAndAllowWhileIdle), UpdateManager.CHECK_INTERVAL_MS (6 giờ), WalletScreen.kt (3 giây; WalletViewModelTest), NfcReaderEffect.

## Slide 18. Hỏi server ít hơn · 1:10

**Lời nói.** Yêu cầu mạng rẻ nhất là yêu cầu không gửi.

Khi gõ tìm, app chờ ba trăm mili giây sau phím cuối rồi mới hỏi, và hủy câu hỏi cũ. Mở lại cùng cuốn sách trong mười lăm giây thì dùng câu trả lời cũ. Danh mục thì sáu mươi giây. Chuyện này quan trọng vì cả thư viện dùng chung một mạng Wi-Fi, mà server chỉ cho một trăm hai mươi yêu cầu mỗi phút cho mỗi địa chỉ.

Khi bắt buộc phải hỏi thì gửi cho gọn. Em đo trên server đang chạy thật, bảy mươi ba đầu sách: hai mươi nghìn byte, nén lại còn năm nghìn sáu. Và nếu danh mục không đổi, server chỉ đáp "không đổi", phần thân là không byte.

**Thao tác.** Chỉ ba cột, từ trái sang phải.

**Nguồn.** Đo bằng curl ngày 2026-12-16 trên /api/catalog của server demo: 20.205, 5.599 và 0 byte thân (304, 370 byte header). CatalogScreens.kt (SEARCH_DEBOUNCE_MS, FRESH_MS, STALE_MS); CatalogRefreshTest. 120 yêu cầu/phút áp cho các route danh mục.

## Slide 19. Gợi ý sách, tính ngay trên điện thoại · 1:00

**Lời nói.** Phần AI của ShelfTap nhỏ và chạy trên máy. App nhìn sách bạn đang mượn, đã mượn, đã đặt. Tác giả hay chủ đề nào càng hiếm thì càng nói lên sở thích. Sách mượn lâu rồi thì nhẹ dần, cứ chín mươi ngày giảm một nửa. Rồi chấm điểm các cuốn khác xem giống gu bạn đến đâu.

Đây là thuật toán so độ giống, không phải mô hình học sâu. Đổi lại nó nhẹ, chạy ngay trên điện thoại, hồ sơ sở thích không lưu lại và bị xoá khi đăng xuất.

Một lần gợi ý tốn nhiều nhất mười lăm yêu cầu, và sách nào vừa thấy trong danh sách thì không hỏi lại. Gợi ý có đúng ý người đọc không thì nhóm chưa đánh giá.

**Nguồn.** Recommender.kt (HALF_LIFE_DAYS 90, ln(N/df), cosine), RecommendationService.kt: 4 lần đọc dữ liệu thành viên + 6 sách + 1 + 4 tìm kiếm = 15; server giới hạn 20/phút; RecommenderTest, RecommendationServiceTest.

## Slide 20. Gói cài đặt nhỏ đi gần bốn lần · 0:55

**Lời nói.** Cùng một mã nguồn, tắt R8 thì gói cài đặt là mười ba megabyte. Bật lên còn ba phẩy bốn. R8 bỏ mã không dùng, rút gọn tên, và xóa luôn các lệnh ghi log. Vừa nhẹ, vừa khó đọc ngược hơn, nên việc này được cả hiệu năng lẫn bảo mật.

Baseline Profile thì khác. Nó báo trước cho Android biên dịch sẵn phần mã hay chạy. Nhóm tự viết thêm phần cho mã của mình, đo lại, và không thấy khác. Các thư viện đã mang sẵn hồ sơ của chúng rồi.

**Nguồn.** Build ngày 2026-12-16 tại 09987db: 13.165.244 so với 3.391.014 byte, cùng lệnh, chỉ khác isMinifyEnabled và isShrinkResources. Hồ sơ: log mục 2026-11-25 02:30 (3 lượt có, 2 lượt không; chưa đo khởi động nguội).

## Slide 21. Không phải việc nào cũng có ích · 1:05

**Lời nói.** Có những việc nhóm làm xong mới biết là không ích gì. Viết lại hiệu ứng nhấn cho nhẹ hơn: cuộn không nhanh hơn. Thêm hồ sơ biên dịch: không khác. Cả hai vẫn nằm trong app, nhưng nhóm không tính đó là thành tích.

Và đây là con số khó nói nhất. So với phiên bản đầu tiên, giao diện mới nặng hơn. Mở sách từ năm lên mười bốn mili giây. Cuộn danh sách từ năm lên mười một. Vì giao diện mới vẽ nhiều hơn: kính, bìa màu, chuyển trang. Chín mươi phần trăm số khung vẫn dưới mười sáu phẩy bảy, nên vẫn mượt trên máy này. Các kỹ thuật vừa kể giúp giữ cái giá đó trong ngân sách, chứ không làm app nhanh hơn bản đầu.

**Thao tác.** Dừng một nhịp sau câu "giao diện mới nặng hơn".

**Nguồn.** ui-ux/baseline-compare/README.md mục 8 (Xiaomi, bản measure, 5 lượt, khoảng không chồng nhau). Mở sách 5 (5–9) so với 14; danh sách 5 so với 11.

## Slide 22. Còn thiếu gì · 0:55

**Lời nói.** Còn bốn việc chưa xong. Quan trọng nhất: chưa đo trên máy giá rẻ, mà đó mới là đối tượng của mục tiêu. Thứ hai, chưa đo cuộn với ảnh bìa thật. Thứ ba, chưa đo thời gian chạm sách để mượn và pin. Thứ tư, thời gian khởi động mới đo trên emulator, và màn chào đang cố ý giữ ít nhất bảy phần mười giây để thấy hiệu ứng.

Script đo và bài đo đã có sẵn. Có máy là chạy được ngay, nên việc tiếp theo là mượn một chiếc điện thoại rẻ tiền.

**Nguồn.** optimization/README.md (Targets), offline-search.md (Giới hạn), Motion.kt SPLASH_MIN_MS = 700 (không áp dụng ở tầng nhẹ).

## Slide 23. Ba điều nhóm mang về · 0:30

**Lời nói.** Nếu chỉ nhớ ba điều thì là thế này. Việc thừa thì đừng làm. Việc nặng thì đừng làm ở luồng vẽ. Và chưa đo thì chưa được nói là nhanh hơn. Em cảm ơn thầy cô và các bạn. Em xin nghe câu hỏi.

**Thao tác.** Để slide này trong lúc hỏi đáp.

## Hỏi đáp

**Sao không đo trên máy giá rẻ?**

Nhóm chưa có máy. Số hiện tại từ emulator và một Xiaomi mạnh. Bài đo tìm kiếm và script đo khung hình chạy lại được trên máy khác mà không phải sửa mã.

**Sao dùng FTS4 mà không dùng FTS5?**

SQLite có sẵn trong Android có FTS4 nhưng không có FTS5. Muốn FTS5 phải kèm SQLite riêng, làm gói cài đặt to lên.

**Sao tự viết SQLite mà không dùng Room?**

Kho này chỉ có hai bảng và một kiểu câu hỏi, lại cần bảng FTS contentless và đổi bảng bằng đổi tên. Viết thẳng thì ngắn và kiểm soát được, không thêm thư viện.

**Bộ nhớ ghi trong tài liệu là 228 đến 239 MB, sao slide nói 107?**

Số kia là RSS, tính trọn cả thư viện dùng chung. 107 là PSS lớn nhất, phần dùng chung được chia đều. Cả hai nằm trong cùng file results.tsv.

**Giao diện mới nặng hơn thì tối ưu ở chỗ nào?**

So với bản đầu, mỗi khung đúng là tốn hơn vì vẽ nhiều hơn. Các kỹ thuật giữ phần tốn thêm đó dưới 16,7 ms ở phân vị 90, và bỏ hẳn hiệu ứng trên máy yếu.

**Có chứng minh được từng kỹ thuật có lợi không?**

Không. Chỉ những dòng ghi "Đo, có lợi" trong bảng cuối là có số. Dòng "Có kiểm thử" chỉ chứng minh chạy đúng như thiết kế, không chứng minh nhanh hơn.

**Gợi ý như vậy có gọi là AI không?**

Đây là gợi ý theo nội dung, dùng TF-IDF và cosine, không có mô hình huấn luyện. Nhóm xếp vào chủ đề AI của môn vì nó suy ra sở thích trên máy, và không nói quá hơn thế.

**So LIKE với FTS trên laptop thì có công bằng không?**

Công bằng giữa hai cách: cùng dữ liệu, cùng câu hỏi, cùng dừng ở 50. Nhưng không dùng để nói về điện thoại. Số của app là số đo trên emulator.
